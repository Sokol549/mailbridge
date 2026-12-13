"""IMAP access via imapclient: IDLE wait, fetch unseen E2E messages, archive them."""

import email as email_lib
import logging
import re
import time
from email.header import decode_header
from email.utils import parseaddr

from imapclient import IMAPClient

log = logging.getLogger(__name__)

E2E_SUBJECT_RE = re.compile(r"^\s*(RE:\s*)*E2E", re.IGNORECASE)


class IncomingMessage:
    __slots__ = ("uid", "message_id", "sender", "subject", "body")

    def __init__(self, uid, message_id, sender, subject, body):
        self.uid = uid
        self.message_id = message_id
        self.sender = sender
        self.subject = subject
        self.body = body


def _decode_subject(raw):
    if raw is None:
        return ""
    try:
        return str(make_header_safe(decode_header(raw)))
    except Exception:
        return str(raw)


def make_header_safe(decoded):
    from email.header import make_header
    return make_header(decoded)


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
    def __init__(self, host, port, email, password, use_ssl=True, archive_folder="E2E"):
        self.host = host
        self.port = port
        self.email = email
        self.password = password
        self.use_ssl = use_ssl
        self.archive_folder = archive_folder
        self._conn = None
        self._idle_supported = True

    def connect(self):
        self._conn = IMAPClient(self.host, port=self.port, ssl=self.use_ssl)
        self._conn.login(self.email, self.password)
        self._ensure_archive_folder()
        self._conn.select_folder("INBOX")
        log.info("connected to IMAP %s:%s (archive: %s)", self.host, self.port,
                 self.archive_folder)

    def _ensure_archive_folder(self):
        """Create the archive folder if it does not exist yet."""
        if not self.archive_folder:
            return
        try:
            names = [f[2] for f in self._conn.list_folders()]
            if self.archive_folder not in names:
                self._conn.create_folder(self.archive_folder)
                log.info("created archive folder %s", self.archive_folder)
        except Exception:
            log.exception("could not ensure archive folder %s", self.archive_folder)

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
        """Fetch unseen E2E* messages from INBOX without marking them seen.

        Uses BODY.PEEK so messages the bridge leaves for the phone client
        (its own replies) stay unseen. Callers must add_flags(\\Seen) for
        messages they consume. Non-E2E mail is left untouched.
        Returns [(uid, IncomingMessage)].
        """
        self._ensure_connected()
        uids = self._conn.search(["UNSEEN"])
        if not uids:
            return []
        results = []
        for uid, data in self._conn.fetch(uids, ["BODY.PEEK[]"]).items():
            raw = data.get(b"BODY[]") or data.get(b"RFC822")
            if not raw:
                continue
            try:
                msg = email_lib.message_from_bytes(raw)
                subject = _decode_subject(msg.get("Subject"))
                if not E2E_SUBJECT_RE.match(subject):
                    continue  # ordinary mail: leave unseen and untouched
                message_id = (msg.get("Message-ID") or f"uid-{uid}").strip()
                sender = parseaddr(msg.get("From"))[1].lower()
                body = _extract_text_part(msg)
            except Exception:
                log.exception("failed to parse message uid=%s", uid)
                continue
            results.append(IncomingMessage(uid, message_id, sender, subject, body))
        return results

    def move_to_archive(self, uids):
        """Copy messages to the archive folder and remove them from INBOX."""
        if not uids or not self.archive_folder:
            return
        try:
            self._ensure_archive_folder()
            self._conn.copy(uids, self.archive_folder)
            self._conn.add_flags(uids, [b"\\Seen", b"\\Deleted"])
            self._conn.expunge()
            log.debug("archived %d message(s) to %s", len(uids), self.archive_folder)
        except Exception:
            log.exception("archive move failed for uids=%s", uids)

    def mark_unread(self, uids):
        """Clear \\Seen (message stays in INBOX for the phone client)."""
        if not uids:
            return
        try:
            self._conn.remove_flags(uids, [b"\\Seen"])
        except Exception:
            log.exception("mark_unread failed for uids=%s", uids)

    def close(self):
        if self._conn:
            try:
                self._conn.logout()
            except Exception:
                pass
            self._conn = None
