"""Mail bridge entry point: IMAP IDLE loop -> Bot."""

import logging
import os
import sys
import time

from .bot import Bot
from .config import load_config
from .crypto import Crypto
from .imap_client import MailClient
from .librechat import LibreChatClient
from .smtp_sender import SmtpSender
from .state import State

RECONNECT_DELAY = 10

log = logging.getLogger(__name__)


def main():
    config_path = sys.argv[1] if len(sys.argv) > 1 else os.environ.get(
        "MAILBRIDGE_CONFIG", "config.yaml"
    )
    logging.basicConfig(
        level=logging.INFO,
        format="%(asctime)s %(levelname)s %(name)s: %(message)s",
    )

    librechat_cfg, mail_cfg, bridge_cfg = load_config(config_path)
    os.makedirs(bridge_cfg.data_dir, exist_ok=True)

    crypto = Crypto(
        os.path.join(bridge_cfg.data_dir, "gnupg"),
        mail_cfg.email,
        bridge_cfg.bot_display_name,
    )
    state = State(os.path.join(bridge_cfg.data_dir, "state.db"))
    lc = LibreChatClient(
        librechat_cfg.base_url,
        librechat_cfg.email,
        librechat_cfg.password,
        timezone=librechat_cfg.timezone,
        timeout=bridge_cfg.request_timeout,
    )
    imap = MailClient(
        mail_cfg.imap_host,
        mail_cfg.imap_port,
        mail_cfg.email,
        mail_cfg.password,
        use_ssl=mail_cfg.imap_ssl,
    )
    smtp = SmtpSender(
        mail_cfg.smtp_host,
        mail_cfg.smtp_port,
        mail_cfg.email,
        mail_cfg.password,
        bridge_cfg.bot_display_name,
        use_ssl=mail_cfg.smtp_ssl,
    )
    bot = Bot(crypto, state, lc, smtp, librechat_cfg, mail_cfg, config_path=os.path.abspath(config_path))

    log.info(
        "bridge starting: mailbox=%s, librechat=%s, fingerprint=%s",
        mail_cfg.email,
        librechat_cfg.base_url,
        crypto.fingerprint,
    )

    while True:
        try:
            imap.idle(mail_cfg.idle_timeout)
            for message in imap.fetch_unseen():
                consumed = bot.handle_incoming(message)
                if consumed:
                    imap.move_to_archive([message.uid])
                else:
                    imap.mark_unread([message.uid])
        except KeyboardInterrupt:
            log.info("shutting down")
            imap.close()
            return
        except Exception as exc:
            log.exception("mail loop error: %s; reconnecting in %ss", exc, RECONNECT_DELAY)
            imap.close()
            time.sleep(RECONNECT_DELAY)


if __name__ == "__main__":
    main()
