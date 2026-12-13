"""OpenPGP handling via python-gnupg: own keypair, decrypt/encrypt, contact keys."""

import logging
import os
import re

import gnupg

log = logging.getLogger(__name__)

PUBKEY_BLOCK_RE = re.compile(
    r"-----BEGIN PGP PUBLIC KEY BLOCK-----.+?-----END PGP PUBLIC KEY BLOCK-----",
    re.DOTALL,
)


class CryptoError(Exception):
    pass


class Crypto:
    def __init__(self, gnupg_home: str, email: str, display_name: str = "LibreChat Mail Bridge"):
        os.makedirs(gnupg_home, mode=0o700, exist_ok=True)
        self.gpg = gnupg.GPG(gnupghome=gnupg_home, encoding="utf-8")
        self.email = email.lower()
        self.display_name = display_name
        self.fingerprint = self._ensure_own_key()

    @staticmethod
    def _uid_matches(uids, email: str):
        return any(email.lower() in uid.lower() for uid in uids)

    @staticmethod
    def _email_from_uids(uids):
        for uid in uids:
            m = re.search(r"<([^>]+)>", uid)
            if m:
                return m.group(1).lower()
        return None

    def _ensure_own_key(self) -> str:
        for key in self.gpg.list_keys(secret=True):
            if self._uid_matches(key.get("uids", []), self.email):
                return key["fingerprint"]
        log.info("generating new OpenPGP key for %s", self.email)
        params = self.gpg.gen_key_input(
            key_type="eddsa",
            key_curve="ed25519",
            subkey_type="ecdh",
            subkey_curve="cv25519",
            name_real=self.display_name,
            name_email=self.email,
            expire_date="0",
            no_protection=True,
        )
        key = self.gpg.gen_key(params)
        fp = getattr(key, "fingerprint", None)
        if not fp:
            log.warning("ECC key generation failed, falling back to RSA-3072")
            params = self.gpg.gen_key_input(
                key_type="rsa",
                key_length=3072,
                name_real=self.display_name,
                name_email=self.email,
                expire_date="0",
                no_protection=True,
            )
            key = self.gpg.gen_key(params)
            fp = getattr(key, "fingerprint", None)
        if not fp:
            raise CryptoError("failed to generate OpenPGP key")
        return fp

    def export_own_public_key(self) -> str:
        return self.gpg.export_keys(self.fingerprint)

    def decrypt(self, armored_text: str):
        """Decrypt an armored PGP message. Returns plaintext or None on failure."""
        result = self.gpg.decrypt(armored_text)
        if not result.ok:
            log.warning("decrypt failed: %s", result.status)
            return None
        return result.data.decode("utf-8", "replace")

    def encrypt_for(self, fingerprint: str, text: str) -> str:
        result = self.gpg.encrypt(text, fingerprint, armor=True, always_trust=True)
        if not result.ok:
            raise CryptoError(f"encryption failed: {result.status}")
        return str(result)

    def import_public_key(self, armored: str):
        """Import a contact's public key. Returns (email, fingerprint) or None."""
        result = self.gpg.import_keys(armored)
        fingerprints = [
            r["fingerprint"] for r in getattr(result, "results", []) if r.get("fingerprint")
        ]
        if not fingerprints:
            log.warning("key import produced no fingerprints: %s", result.summary())
            return None
        fp = fingerprints[0]
        for key in self.gpg.list_keys():
            if key["fingerprint"] == fp:
                email = self._email_from_uids(key.get("uids", []))
                if email:
                    return email, fp
                log.warning("imported key %s has no email in uid", fp)
                return None
        return None

    @staticmethod
    def extract_public_key_block(text: str):
        """Pull the first ASCII-armored public key block out of a message body."""
        m = PUBKEY_BLOCK_RE.search(text)
        return m.group(0) if m else None
