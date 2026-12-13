"""Message handling: handshake, commands, LibreChat round-trip.

Single-account mode: the phone app and the bridge may share one mailbox.
Rules that keep that working without loops:
- handshake from self whose key IS the bridge's own key -> it's our own reply,
  leave it in INBOX for the phone to read (not consumed);
- handshake from self with a DIFFERENT key -> the phone re-paired (reinstall),
  update the contact and answer with our key;
- any other mail from self that cannot be decrypted with the bridge key ->
  it's a bridge reply aimed at the phone, leave it (not consumed);
- everything else decryptable -> process (chat/commands), archive after.
"""

import json
import logging
import re

import yaml

from .crypto import Crypto, CryptoError
from .imap_client import IncomingMessage
from .librechat import LibreChatClient, LibreChatError

HANDSHAKE_SUBJECT = "E2E-KEY-EXCHANGE"
TAG_RE = re.compile(r"^E2E(?:\s+(\S+))?", re.IGNORECASE)
DEFAULT_TAG = "main"

HELP_TEXT = (
    "Команды бота:\n"
    "/new — начать новый диалог (сбросить контекст)\n"
    "/model — список доступных моделей\n"
    "/model <имя> — переключить модель для этого чата\n"
    "/help — эта справка\n\n"
    "Любой другой текст отправляется модели, ответ придёт в чат."
)

log = logging.getLogger(__name__)


class Bot:
    def __init__(self, crypto: Crypto, state, lc_client, smtp, librechat_cfg, mail_cfg,
                 config_path=None):
        self.crypto = crypto
        self.state = state
        self.lc = lc_client
        self.smtp = smtp
        self.librechat_cfg = librechat_cfg
        self.config_path = config_path
        self.default_spec = librechat_cfg.default_spec
        self.mail_cfg = mail_cfg
        self.own_email = mail_cfg.email.lower()

    # -- entry point -------------------------------------------------------
    def handle_incoming(self, message: IncomingMessage) -> bool:
        """Process one message. Returns True if consumed (archive it)."""
        if self.state.is_seen(message.message_id):
            log.debug("duplicate message %s, skipping", message.message_id)
            return True
        try:
            return self._process(message)
        except Exception:
            log.exception("failed to process message %s from %s",
                          message.message_id, message.sender)
            return False
        finally:
            self.state.mark_seen(message.message_id)

    def _is_self(self, sender: str) -> bool:
        return sender.lower() == self.own_email

    def _process(self, message: IncomingMessage) -> bool:
        subject = message.subject.strip()
        sender = message.sender
        is_self = self._is_self(sender)

        if subject.upper().replace("RE: ", "").startswith(HANDSHAKE_SUBJECT):
            return self._handle_handshake(message, is_self)

        if self.mail_cfg.allowed_senders and sender not in self.mail_cfg.allowed_senders:
            log.warning("sender %s is not in allowlist, ignoring", sender)
            return True

        m = TAG_RE.match(subject)
        if not m:
            log.info("ignoring non-E2E mail from %s (subject: %.40s)", sender, subject)
            return True
        tag = (m.group(1) if m and m.group(1) else DEFAULT_TAG).lower()

        plaintext = self.crypto.decrypt(message.body)
        if plaintext is None:
            if is_self:
                # our own reply, encrypted for the phone client — leave it
                log.debug("self mail not decryptable, leaving for client")
                return False
            self._reply_plaintext(
                sender,
                "Не удалось расшифровать твоё письмо. Отправь handshake-письмо "
                f"с темой {HANDSHAKE_SUBJECT} и своим открытым PGP-ключом в тексте.",
                in_reply_to=message.message_id,
            )
            return True

        fingerprint = self.state.get_contact_fingerprint(sender)
        if fingerprint is None:
            self._reply_plaintext(
                sender,
                "Твой ключ ещё не сохранён. Отправь handshake-письмо с темой "
                f"{HANDSHAKE_SUBJECT} и своим открытым PGP-ключом в тексте.",
                in_reply_to=message.message_id,
            )
            return True

        text = plaintext.strip()
        if text.startswith("LC-CONFIG "):
            self._cmd_lc_config(sender, tag, text, in_reply_to=message.message_id)
            return True
        if text.startswith("/new"):
            self._cmd_new(sender, tag)
        elif text.startswith("/model"):
            self._cmd_model(sender, tag, text)
        elif text.startswith("/help"):
            self._reply_encrypted(sender, tag, HELP_TEXT, in_reply_to=message.message_id)
        else:
            self._cmd_chat(sender, tag, text, in_reply_to=message.message_id)
        return True

    # -- handshake -----------------------------------------------------------
    def _handle_handshake(self, message: IncomingMessage, is_self: bool) -> bool:
        key_block = self.crypto.extract_public_key_block(message.body)
        if not key_block:
            log.warning("handshake from %s without a public key block", message.sender)
            return not is_self
        imported = self.crypto.import_public_key(key_block)
        if not imported:
            log.warning("could not import key from %s", message.sender)
            return not is_self
        email, fp = imported

        if is_self and fp == self.crypto.fingerprint:
            # This is our own handshake reply sitting in INBOX: the phone
            # client needs to read it — leave it alone.
            log.debug("own handshake reply detected, leaving for client")
            return False

        # Trust the address the handshake mail actually came from.
        old_fp = self.state.get_contact_fingerprint(message.sender)
        self.state.upsert_contact(message.sender, fp)
        if old_fp and old_fp != fp:
            log.info("handshake: key for %s rotated (%s… -> %s…)",
                     message.sender, old_fp[:16], fp[:16])
        else:
            log.info("handshake: stored key for %s (%s…)", message.sender, fp[:16])

        self._send_own_key(message.sender, in_reply_to=message.message_id)
        return True

    def _send_own_key(self, to: str, in_reply_to=None):
        own_key = self.crypto.export_own_public_key()
        body = f"OK\nFingerprint: {self.crypto.fingerprint}\n\n{own_key}\n"
        self.smtp.send(to, HANDSHAKE_SUBJECT, body, in_reply_to=in_reply_to)

    # -- commands ------------------------------------------------------------
    def _cmd_lc_config(self, sender, tag, text, in_reply_to=None):
        """App sends new LibreChat credentials: verify, apply, persist."""
        payload = text[len("LC-CONFIG "):].strip()
        try:
            data = json.loads(payload)
            base = str(data["baseUrl"]).rstrip("/")
            email = str(data["email"]).strip()
            password = str(data["password"])
        except Exception as exc:
            self._reply_encrypted(sender, tag, f"⚠️ Неверный LC-CONFIG: {exc}", in_reply_to)
            return
        try:
            probe = LibreChatClient(
                base, email, password,
                timezone=getattr(self.librechat_cfg, "timezone", "Europe/Moscow"),
            )
            probe.login()
            specs = probe.get_specs()
        except Exception as exc:
            log.warning("LC-CONFIG rejected: %s", exc)
            self._reply_encrypted(
                sender, tag, f"⚠️ LibreChat не принял вход: {exc}", in_reply_to
            )
            return

        cfg = self.librechat_cfg
        cfg.base_url = base
        cfg.email = email
        cfg.password = password
        self.lc = probe
        if self.config_path:
            try:
                with open(self.config_path, "r", encoding="utf-8") as fh:
                    raw = yaml.safe_load(fh) or {}
                raw.setdefault("librechat", {})
                raw["librechat"]["base_url"] = base
                raw["librechat"]["email"] = email
                raw["librechat"]["password"] = password
                with open(self.config_path, "w", encoding="utf-8") as fh:
                    yaml.safe_dump(raw, fh, allow_unicode=True, sort_keys=False)
                log.info("config.yaml updated with new LibreChat credentials")
            except Exception:
                log.exception("failed to persist config.yaml")
        self._reply_encrypted(
            sender, tag,
            f"✅ LibreChat подключен ({email}). Доступные модели: "
            f"{', '.join(sorted(specs))}. Обычные сообщения теперь уходят модели.",
            in_reply_to,
        )

    def _cmd_new(self, sender, tag):
        self.state.set_thread(sender, tag, None, None, None)
        log.info("thread reset for %s tag=%s", sender, tag)
        self._reply_encrypted(
            sender, tag,
            "✅ Новый диалог создан. Следующее сообщение начнёт свежую беседу.",
        )

    def _cmd_model(self, sender, tag, text):
        arg = text[len("/model"):].strip()
        try:
            specs = self.lc.get_specs()
        except LibreChatError as exc:
            self._reply_encrypted(sender, tag, f"⚠️ Не получил список моделей: {exc}")
            return
        if not arg:
            names = sorted(specs)
            current = (self.state.get_thread(sender, tag) or {}).get("spec") or self.default_spec
            body = "Доступные модели:\n" + "\n".join(
                f"{'→' if n == current else '•'} {n}" for n in names
            )
            body += f"\n\nТекущая: {current}. Переключение: /model <имя>"
            self._reply_encrypted(sender, tag, body)
            return
        if arg not in specs:
            self._reply_encrypted(
                sender, tag,
                f"⚠️ Неизвестная модель '{arg}'. Доступно: {', '.join(sorted(specs))}",
            )
            return
        self.state.set_thread(sender, tag, None, None, arg)
        self._reply_encrypted(sender, tag, f"✅ Модель переключена на {arg}. Новый диалог начнётся с ней.")

    def _cmd_chat(self, sender, tag, text, in_reply_to=None):
        thread = self.state.get_thread(sender, tag) or {}
        spec = thread.get("spec") or self.default_spec
        conversation_id = thread.get("conversation_id")
        parent_message_id = thread.get("parent_message_id")
        try:
            reply, conversation_id, response_id = self.lc.send_message(
                text, spec, conversation_id, parent_message_id
            )
        except LibreChatError as exc:
            log.error("librechat error for %s: %s", sender, exc)
            self._reply_encrypted(sender, tag, f"⚠️ Ошибка LibreChat: {exc}", in_reply_to)
            return
        self.state.set_thread(sender, tag, conversation_id, response_id, spec)
        self._reply_encrypted(sender, tag, reply, in_reply_to)

    # -- replies ---------------------------------------------------------------
    def _reply_encrypted(self, sender, tag, text, in_reply_to=None):
        fingerprint = self.state.get_contact_fingerprint(sender)
        if fingerprint is None:
            self._reply_plaintext(sender, "Нет ключа для шифрования ответа. Отправь handshake.", in_reply_to)
            return
        try:
            armored = self.crypto.encrypt_for(fingerprint, text)
        except CryptoError as exc:
            log.error("cannot encrypt reply for %s: %s", sender, exc)
            self._reply_plaintext(
                sender, "Ошибка шифрования ответа. Перепроверь ключи (handshake).", in_reply_to
            )
            return
        self.smtp.send(sender, f"E2E {tag}", armored, in_reply_to=in_reply_to)

    def _reply_plaintext(self, sender, text, in_reply_to=None):
        self.smtp.send(sender, "E2E", text, in_reply_to=in_reply_to)
