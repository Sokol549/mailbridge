"""Test client simulating the Android app.

Uses its own PGP keypair + own mailbox (client@bridge.test against GreenMail,
or any real mailbox) to: handshake with the bridge, then send encrypted
messages and print decrypted replies.

Usage:
  python scripts/test_client.py --config scripts/test_client.yaml --handshake
  python scripts/test_client.py --config scripts/test_client.yaml --message "Привет!"
  python scripts/test_client.py --config scripts/test_client.yaml --listen 60
"""

import argparse
import json
import os
import sys
import time

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

import yaml

from bridge.crypto import Crypto
from bridge.imap_client import MailClient
from bridge.smtp_sender import SmtpSender

HANDSHAKE_SUBJECT = "E2E-KEY-EXCHANGE"


def load(path):
    with open(path, "r", encoding="utf-8") as fh:
        return yaml.safe_load(fh)


class KeyStore:
    """Tiny email->fingerprint store so the client mimics the app's State."""

    def __init__(self, data_dir):
        self.path = os.path.join(data_dir, "keys.json")
        self.data = {}
        if os.path.exists(self.path):
            with open(self.path, "r", encoding="utf-8") as fh:
                self.data = json.load(fh)

    def get(self, email):
        return self.data.get(email.lower())

    def put(self, email, fingerprint):
        self.data[email.lower()] = fingerprint
        with open(self.path, "w", encoding="utf-8") as fh:
            json.dump(self.data, fh, indent=2)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--config", required=True)
    parser.add_argument("--handshake", action="store_true")
    parser.add_argument("--message", help="encrypted text to send to the bridge")
    parser.add_argument("--listen", type=int, default=45, help="seconds to wait for replies")
    args = parser.parse_args()

    cfg = load(args.config)
    mail = cfg["mail"]
    data_dir = os.path.join(os.path.dirname(os.path.abspath(args.config)), "client-data")
    os.makedirs(data_dir, exist_ok=True)

    crypto = Crypto(os.path.join(data_dir, "gnupg"), mail["email"], "Test Client")
    keys = KeyStore(data_dir)
    print(f"client fingerprint: {crypto.fingerprint}")

    smtp = SmtpSender(
        mail["smtp_host"], mail["smtp_port"], mail["email"], mail["password"],
        "Test Client", use_ssl=mail.get("smtp_ssl", True),
    )
    imap = MailClient(
        mail["imap_host"], mail["imap_port"], mail["email"], mail["password"],
        use_ssl=mail.get("imap_ssl", True),
    )
    imap.connect()

    bridge_addr = cfg["bridge"]["address"]

    if args.handshake:
        body = "handshake\n\n" + crypto.export_own_public_key() + "\n"
        smtp.send(bridge_addr, HANDSHAKE_SUBJECT, body)
        print("handshake sent to", bridge_addr)

    if args.message:
        fp = keys.get(bridge_addr)
        if fp is None:
            print("no stored key for bridge - run --handshake first and wait for reply")
            return
        armored = crypto.encrypt_for(fp, args.message)
        smtp.send(bridge_addr, "E2E main", armored)
        print("sent:", args.message)

    # Listen for replies
    deadline = time.time() + args.listen
    seen_ids = set()
    while time.time() < deadline:
        for msg in imap.fetch_unseen():
            if msg.message_id in seen_ids:
                continue
            seen_ids.add(msg.message_id)
            print(f"\n--- mail from {msg.sender} subject '{msg.subject}'")
            if HANDSHAKE_SUBJECT in msg.subject.upper():
                block = crypto.extract_public_key_block(msg.body)
                if block:
                    imported = crypto.import_public_key(block)
                    if imported:
                        keys.put(imported[0], imported[1])
                        print(f"stored bridge key for {imported[0]}: {imported[1][:16]}…")
            else:
                plain = crypto.decrypt(msg.body)
                print("decrypted:", plain if plain is not None else "<DECRYPT FAILED>")
        time.sleep(2)


if __name__ == "__main__":
    main()
