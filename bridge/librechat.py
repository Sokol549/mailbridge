"""LibreChat REST client: login, model specs, chat via the resumable protocol.

Protocol (verified against this LibreChat build):
  POST /api/auth/login {email, password} -> {token, user}
  GET  /api/config (JWT) -> post-login payload incl. modelSpecs.list[{name, preset}]
  POST /api/agents/chat/<endpoint> (JWT) -> {status:"started", streamId, conversationId,
      generationCreatedAt, responseMessageId}
  GET  /api/agents/chat/stream/<streamId>?generationCreatedAt=<n> (JWT, SSE)
      -> `event: message` frames; the frame with {"final": true} carries the reply.
"""

import json
import logging
import time
import uuid
from urllib.parse import quote

import httpx

NO_PARENT = "00000000-0000-0000-0000-000000000000"

log = logging.getLogger(__name__)


class LibreChatError(Exception):
    pass


class LibreChatClient:
    def __init__(self, base_url, email, password, timezone="Europe/Moscow", timeout=300):
        self.base_url = base_url.rstrip("/")
        self.email = email
        self.password = password
        self.timezone = timezone
        self._token = None
        self._specs = None
        self._specs_at = 0.0
        # Generous read timeout: SSE keepalive frames prevent idle reads.
        self._http = httpx.Client(timeout=httpx.Timeout(timeout, read=timeout))

    # -- auth ------------------------------------------------------------
    def login(self):
        r = self._http.post(
            f"{self.base_url}/api/auth/login",
            json={"email": self.email, "password": self.password},
        )
        if r.status_code != 200:
            raise LibreChatError(f"login failed: HTTP {r.status_code}: {r.text[:200]}")
        data = r.json()
        if data.get("twoFAPending"):
            raise LibreChatError("account has 2FA enabled - cannot log in non-interactively")
        self._token = data.get("token")
        if not self._token:
            raise LibreChatError("login response contained no token")
        log.info("logged in to LibreChat as %s", self.email)

    def _headers(self):
        if self._token is None:
            self.login()
        return {"Authorization": f"Bearer {self._token}"}

    def _request(self, method, path, **kwargs):
        r = None
        for _ in range(2):
            r = self._http.request(
                method, f"{self.base_url}{path}", headers=self._headers(), **kwargs
            )
            if r.status_code != 401:
                return r
            log.info("got 401, re-logging in")
            self._token = None
        return r

    # -- model specs -------------------------------------------------------
    def get_specs(self, max_age=600):
        if self._specs and time.time() - self._specs_at < max_age:
            return self._specs
        r = self._request("GET", "/api/config")
        if r.status_code != 200:
            raise LibreChatError(f"config fetch failed: HTTP {r.status_code}")
        payload = r.json() or {}
        specs = {}
        for spec in (payload.get("modelSpecs") or {}).get("list") or []:
            name = spec.get("name")
            preset = spec.get("preset") or {}
            if name:
                specs[name] = {
                    "endpoint": preset.get("endpoint") or "agents",
                    "model": preset.get("model"),
                }
        if not specs:
            raise LibreChatError("no model specs returned by /api/config")
        self._specs, self._specs_at = specs, time.time()
        log.info("resolved %d model specs", len(specs))
        return specs

    def resolve_spec(self, name):
        specs = self.get_specs()
        if name not in specs:
            raise LibreChatError(
                f"unknown model spec '{name}'. Available: {', '.join(sorted(specs))}"
            )
        return specs[name]

    # -- chat --------------------------------------------------------------
    def send_message(self, text, spec, conversation_id=None, parent_message_id=None):
        """Send a chat turn; returns (reply_text, conversation_id, response_message_id)."""
        info = self.resolve_spec(spec)
        endpoint = info["endpoint"]
        body = {
            "endpoint": endpoint,
            "text": text,
            "conversationId": conversation_id or "new",
            "parentMessageId": parent_message_id or NO_PARENT,
            "spec": spec,
            "isTemporary": False,
            "timezone": self.timezone,
            "clientRequestId": str(uuid.uuid4()),
        }
        if info.get("model"):
            body["model"] = info["model"]

        r = self._request("POST", f"/api/agents/chat/{quote(endpoint)}", json=body)
        if r.status_code != 200:
            raise LibreChatError(f"chat request failed: HTTP {r.status_code}: {r.text[:300]}")
        data = r.json()
        if data.get("status") != "started" or not data.get("streamId"):
            raise LibreChatError(f"unexpected chat response: {json.dumps(data)[:300]}")

        stream_id = data["streamId"]
        conversation_id = data.get("conversationId") or conversation_id
        response_message_id = data.get("responseMessageId")
        generation_created_at = data.get("generationCreatedAt")

        reply = self._read_stream(
            stream_id, generation_created_at, conversation_id, response_message_id
        )
        return reply, conversation_id, response_message_id

    def _read_stream(self, stream_id, generation_created_at, conversation_id, response_message_id):
        url = f"{self.base_url}/api/agents/chat/stream/{stream_id}"
        params = {"generationCreatedAt": generation_created_at}
        for _ in range(2):
            try:
                return self._read_stream_once(url, params, conversation_id, response_message_id)
            except httpx.HTTPStatusError as exc:
                if exc.response.status_code == 401:
                    self._token = None
                    continue
                raise LibreChatError(f"stream failed: HTTP {exc.response.status_code}")
            except (httpx.TransportError, httpx.ReadError) as exc:
                log.warning("stream interrupted (%s), resuming", exc)
                params = {"generationCreatedAt": generation_created_at, "resume": "true"}
        raise LibreChatError("stream failed after resume attempt")

    def _read_stream_once(self, url, params, conversation_id, response_message_id):
        headers = {**self._headers(), "Accept": "text/event-stream"}
        final_text = None
        with self._http.stream("GET", url, params=params, headers=headers) as r:
            r.raise_for_status()
            event_name = "message"
            data_lines = []

            def dispatch():
                nonlocal final_text, event_name, data_lines
                if not data_lines:
                    return
                payload = self._parse_event(event_name, "\n".join(data_lines))
                if payload == "RECONCILE":
                    final_text = self._fetch_message_text(conversation_id, response_message_id)
                elif payload is not None:
                    final_text = payload
                event_name = "message"
                data_lines = []

            for raw in r.iter_lines():
                line = raw.decode("utf-8") if isinstance(raw, bytes) else raw
                if line == "" or line.startswith(":"):
                    dispatch()
                    continue
                if line.startswith("event:"):
                    event_name = line[6:].strip()
                elif line.startswith("data:"):
                    data_lines.append(line[5:].strip())
            dispatch()

        if final_text is None:
            raise LibreChatError("stream ended without a final message")
        return final_text

    def _parse_event(self, event_name, data):
        try:
            payload = json.loads(data)
        except json.JSONDecodeError:
            log.warning("non-JSON SSE data: %.120s", data)
            return None
        if event_name == "error":
            raise LibreChatError(f"chat stream error: {json.dumps(payload)[:300]}")
        if isinstance(payload, dict) and payload.get("final"):
            if payload.get("reconcile"):
                return "RECONCILE"
            msg = payload.get("responseMessage") or {}
            if msg.get("error"):
                raise LibreChatError(f"assistant error: {msg.get('text') or msg}")
            return self._message_text(msg)
        return None

    @staticmethod
    def _message_text(msg):
        text = msg.get("text")
        if not text and msg.get("content"):
            parts = []
            for part in msg["content"]:
                if isinstance(part, dict) and part.get("type") == "text":
                    parts.append(part.get("text", ""))
            text = "\n".join(parts)
        return text or ""

    def _fetch_message_text(self, conversation_id, message_id):
        if not conversation_id or not message_id:
            raise LibreChatError("cannot reconcile: missing conversation/message id")
        r = self._request(
            "GET",
            "/api/messages",
            params={"conversationId": conversation_id, "messageId": message_id},
        )
        if r.status_code != 200:
            raise LibreChatError(f"message fetch failed: HTTP {r.status_code}")
        messages = (r.json() or {}).get("messages") or []
        if not messages:
            raise LibreChatError("reconcile fetch returned no message")
        return self._message_text(messages[0])
