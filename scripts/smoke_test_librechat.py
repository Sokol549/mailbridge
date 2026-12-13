"""Smoke test for the LibreChat leg of the bridge (needs real credentials in config.yaml).

Usage: python scripts/smoke_test_librechat.py [path/to/config.yaml]
"""

import os
import sys

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

from bridge.config import load_config
from bridge.librechat import LibreChatClient


def main():
    path = sys.argv[1] if len(sys.argv) > 1 else os.path.join(
        os.path.dirname(__file__), "..", "config.yaml"
    )
    librechat_cfg, _, bridge_cfg = load_config(path)
    client = LibreChatClient(
        librechat_cfg.base_url,
        librechat_cfg.email,
        librechat_cfg.password,
        timezone=librechat_cfg.timezone,
        timeout=120,
    )
    client.login()
    print("login OK")

    specs = client.get_specs()
    print("specs:", ", ".join(sorted(specs)))

    spec = librechat_cfg.default_spec
    print(f"sending test message with spec '{spec}' …")
    reply, convo_id, resp_id = client.send_message(
        "Ответь ровно одним словом: PONG", spec
    )
    print(f"reply: {reply[:300]}")
    print(f"conversationId: {convo_id}, responseMessageId: {resp_id}")

    reply2, _, _ = client.send_message(
        "Что я попросил тебя написать одним словом? Только то слово.",
        spec,
        conversation_id=convo_id,
        parent_message_id=resp_id,
    )
    print(f"threaded reply: {reply2[:300]}")
    print("SMOKE OK" if reply.strip() and reply2.strip() else "SMOKE FAILED")


if __name__ == "__main__":
    main()
