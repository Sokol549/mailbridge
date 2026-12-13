"""Configuration loading for the LibreChat mail bridge."""

import os
from dataclasses import dataclass, field

import yaml


@dataclass
class LibreChatConfig:
    base_url: str
    email: str
    password: str
    default_spec: str = "gpt-6.2-sol"
    timezone: str = "Europe/Moscow"


@dataclass
class MailConfig:
    email: str
    password: str
    imap_host: str = "imap.yandex.ru"
    imap_port: int = 993
    imap_ssl: bool = True
    smtp_host: str = "smtp.yandex.ru"
    smtp_port: int = 465
    smtp_ssl: bool = True
    idle_timeout: int = 25
    archive_folder: str = "E2E"
    allowed_senders: list = field(default_factory=list)


@dataclass
class BridgeConfig:
    data_dir: str = "./data"
    bot_display_name: str = "LibreChat Bot"
    request_timeout: int = 300


def load_config(path: str):
    with open(path, "r", encoding="utf-8") as fh:
        raw = yaml.safe_load(fh)

    # Resolve relative data_dir against the config file location so systemd
    # and manual runs behave the same.
    data_dir = raw.get("bridge", {}).get("data_dir", "./data")
    if not os.path.isabs(data_dir):
        data_dir = os.path.join(os.path.dirname(os.path.abspath(path)), data_dir)

    lc = raw["librechat"]
    mail = raw["mail"]
    bridge = raw.get("bridge", {})

    librechat = LibreChatConfig(
        base_url=lc["base_url"],
        email=lc["email"],
        password=lc["password"],
        default_spec=lc.get("default_spec", "gpt-6.2-sol"),
        timezone=lc.get("timezone", "Europe/Moscow"),
    )
    mail_cfg = MailConfig(
        email=mail["email"],
        password=mail["password"],
        imap_host=mail.get("imap_host", "imap.yandex.ru"),
        imap_port=int(mail.get("imap_port", 993)),
        imap_ssl=bool(mail.get("imap_ssl", True)),
        smtp_host=mail.get("smtp_host", "smtp.yandex.ru"),
        smtp_port=int(mail.get("smtp_port", 465)),
        smtp_ssl=bool(mail.get("smtp_ssl", True)),
        idle_timeout=int(mail.get("idle_timeout", 25)),
        archive_folder=mail.get("archive_folder", "E2E"),
        allowed_senders=[a.lower() for a in mail.get("allowed_senders", [])],
    )
    bridge_cfg = BridgeConfig(
        data_dir=data_dir,
        bot_display_name=bridge.get("bot_display_name", "LibreChat Bot"),
        request_timeout=int(bridge.get("request_timeout", 300)),
    )
    return librechat, mail_cfg, bridge_cfg
