"""SQLite state: contacts (PGP fingerprints), thread mappings, seen messages."""

import sqlite3
import threading
import time

SCHEMA = """
CREATE TABLE IF NOT EXISTS contacts (
    email        TEXT PRIMARY KEY,
    fingerprint  TEXT NOT NULL,
    added_at     INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS threads (
    email              TEXT NOT NULL,
    tag                TEXT NOT NULL,
    conversation_id    TEXT,
    parent_message_id  TEXT,
    spec               TEXT,
    updated_at         INTEGER NOT NULL,
    PRIMARY KEY (email, tag)
);
CREATE TABLE IF NOT EXISTS seen_messages (
    message_id   TEXT PRIMARY KEY,
    processed_at INTEGER NOT NULL
);
"""


class State:
    def __init__(self, db_path: str):
        self._conn = sqlite3.connect(db_path, check_same_thread=False)
        self._conn.row_factory = sqlite3.Row
        self._lock = threading.Lock()
        with self._lock, self._conn:
            self._conn.executescript(SCHEMA)

    # -- contacts ------------------------------------------------------------
    def get_contact_fingerprint(self, email: str):
        with self._lock:
            row = self._conn.execute(
                "SELECT fingerprint FROM contacts WHERE email = ?", (email.lower(),)
            ).fetchone()
        return row["fingerprint"] if row else None

    def upsert_contact(self, email: str, fingerprint: str):
        with self._lock, self._conn:
            self._conn.execute(
                """INSERT INTO contacts (email, fingerprint, added_at)
                   VALUES (?, ?, ?)
                   ON CONFLICT(email) DO UPDATE SET fingerprint = excluded.fingerprint""",
                (email.lower(), fingerprint, int(time.time())),
            )

    def list_contacts(self):
        with self._lock:
            return [dict(r) for r in self._conn.execute("SELECT * FROM contacts")]

    # -- threads ---------------------------------------------------------------
    def get_thread(self, email: str, tag: str):
        with self._lock:
            row = self._conn.execute(
                "SELECT * FROM threads WHERE email = ? AND tag = ?",
                (email.lower(), tag),
            ).fetchone()
        return dict(row) if row else None

    def set_thread(
        self,
        email: str,
        tag: str,
        conversation_id,
        parent_message_id,
        spec=None,
    ):
        with self._lock, self._conn:
            self._conn.execute(
                """INSERT INTO threads (email, tag, conversation_id, parent_message_id, spec, updated_at)
                   VALUES (?, ?, ?, ?, ?, ?)
                   ON CONFLICT(email, tag) DO UPDATE SET
                     conversation_id = excluded.conversation_id,
                     parent_message_id = excluded.parent_message_id,
                     spec = COALESCE(excluded.spec, threads.spec),
                     updated_at = excluded.updated_at""",
                (email.lower(), tag, conversation_id, parent_message_id, spec, int(time.time())),
            )

    # -- seen messages -------------------------------------------------------
    def is_seen(self, message_id: str) -> bool:
        with self._lock:
            row = self._conn.execute(
                "SELECT 1 FROM seen_messages WHERE message_id = ?", (message_id,)
            ).fetchone()
        return row is not None

    def mark_seen(self, message_id: str):
        with self._lock, self._conn:
            self._conn.execute(
                "INSERT OR IGNORE INTO seen_messages (message_id, processed_at) VALUES (?, ?)",
                (message_id, int(time.time())),
            )
