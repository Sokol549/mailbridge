"""IMAP access via imapclient: IDLE wait, fetch unseen messages."""

import email as email_lib
import logging
import time
from email.header import decode_header, make_header
from email.utils import parseaddr

from imapclient import IMAPClient

log = logging.getLogger(__name__)


class IncomingMessage:
    __slots__ = ("message_id", "sender", "subject", "body")

    def __init__(self, message_id, sender, subject, body):
        self.message_id = message_id
        self.sender = sender
        self.subject = subject
        self.body = body


def _decode_subject(raw):
    if raw is None:
        return ""
    try:
        return str(make_header(decode_header(raw)))
    except Exception:
        return str(raw)


def _extract_text_part(msg):
    """Prefer text/plain non-attachment parts; fall back to the first text part."""
    plain = None
    other = None
    for part in msg.walk():
        ctype = part.get_content_type()
        disposition = str(part.get("Content-Disposition") or "")
        if "attachment" in disposition:
            continue
        payload = part.get_payload(decode=True)
        if payload is None:
            continue
        charset = part.get_content_charset() or "utf-8"
        text = payload.decode(charset, "replace")
        if ctype == "text/plain" and plain is None:
            plain = text
        elif ctype.startswith("text/") and other is None:
            other = text
    if plain is not None:
        return plain
    return other if other is not None else ""


class MailClient:
    def __init__(self, host, port, email, password, use_ssl=True):
        self.host = host
        self.port = port
        self.email = email
        self.password = password
        self.use_ssl = use_ssl
        self._conn = None
        self._idle_supported = True

    def connect(self):
        self._conn = IMAPClient(self.host, port=self.port, ssl=self.use_ssl)
        self._conn.login(self.email, self.password)
        self._conn.select_folder("INBOX")
        log.info("connected to IMAP %s:%s", self.host, self.port)

    def _ensure_connected(self):
        if self._conn is None:
            self.connect()

    def idle(self, timeout):
        """Wait for new mail. Falls back to plain sleeping if IDLE is unsupported."""
        self._ensure_connected()
        if not self._idle_supported:
            time.sleep(timeout)
            return
        try:
            self._conn.idle()
            responses = self._conn.idle_check(timeout=timeout)
            self._conn.idle_done()
            if responses:
                log.debug("idle woke: %s", responses)
        except Exception as exc:
            log.warning("IDLE failed (%s), falling back to polling", exc)
            self._idle_supported = False
            try:
                self._conn.logout()
            except Exception:
                pass
            self._conn = None

    def fetch_unseen(self):
        """Fetch all unseen messages (marks them seen). Returns [IncomingMessage]."""
        self._ensure_connected()
        uids = self._conn.search(["UNSEEN"])
        if not uids:
            return []
        results = []
        for uid, data in self._conn.fetch(uids, ["RFC822"]).items():
            raw = data.get(b"RFC822")
            if not raw:
                continue
            try:
                msg = email_lib.message_from_bytes(raw)
                message_id = (msg.get("Message-ID") or f"uid-{uid}").strip()
                sender = parseaddr(msg.get("From"))[1].lower()
                subject = _decode_subject(msg.get("Subject"))
                body = _extract_text_part(msg)
            except Exception:
                log.exception("failed to parse message uid=%s", uid)
                continue
            results.append(IncomingMessage(message_id, sender, subject, body))
        return results

    def close(self):
        if self._conn:
            try:
                self._conn.logout()
            except Exception:
                pass
            self._conn = None
