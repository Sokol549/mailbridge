"""SMTP sending of (encrypted) replies."""

import logging
import smtplib
import uuid
from email.message import EmailMessage
from email.utils import formatdate

log = logging.getLogger(__name__)


class SmtpSender:
    def __init__(self, host, port, email, password, display_name="LibreChat Bot", use_ssl=True):
        self.host = host
        self.port = port
        self.email = email
        self.password = password
        self.display_name = display_name
        self.use_ssl = use_ssl

    def send(self, to_email, subject, body, in_reply_to=None, references=None):
        msg = EmailMessage()
        msg["From"] = f"{self.display_name} <{self.email}>"
        msg["To"] = to_email
        msg["Subject"] = subject
        msg["Date"] = formatdate(localtime=False)
        msg["Message-ID"] = f"<{uuid.uuid4()}@{self.email.split('@')[-1]}>"
        if in_reply_to:
            msg["In-Reply-To"] = in_reply_to
            msg["References"] = references or in_reply_to
        msg.set_content(body)

        if self.use_ssl:
            smtp = smtplib.SMTP_SSL(self.host, self.port, timeout=60)
        else:
            smtp = smtplib.SMTP(self.host, self.port, timeout=60)
        try:
            smtp.login(self.email, self.password)
            smtp.send_message(msg)
        finally:
            try:
                smtp.quit()
            except Exception:
                pass
        log.info("sent mail to %s (subject: %s)", to_email, subject)
        return msg["Message-ID"]
