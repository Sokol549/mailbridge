# mailbridge — почтовый мост LibreChat с E2E-шифрованием

Мост принимает PGP-письма на выделенный Яндекс-аккаунт, расшифровывает их,
ходит в LibreChat под твоим аккаунтом и отвечает зашифрованным письмом.
Переписки появляются в обычном интерфейсе LibreChat.

Пара к мосту — Android-приложение (каталог `app/`), которое тоже общается
по почте и шифрует всё содержимое PGP (PGPainless). Собеседники ставят то
же приложение — между вами тоже сквозное шифрование.

## Как это работает

```
[Android-приложение] --IMAP/SMTP--> Яндекс.Почта <--IMAP/SMTP-- [Мост (VM)] --HTTPS--> LibreChat
```

- Тело письма — ASCII-armored PGP-блок. Тема — только служебный тег (`E2E <tag>`), без содержания.
- Ключи Ed25519+X25519 (или RSA-3072), генерируются автоматически.
- Обмен ключами: письмо с темой `E2E-KEY-EXCHANGE`, в теле — armored public key.
  Получив его, сторона сохраняет ключ и отвечает своим.
- Ящик моста: один чат на тег треда; команда `/new` сбрасывает контекст LibreChat.

## Команды бота (в расшифрованном тексте)

- `/new` — новый диалог (сброс контекста)
- `/model` — список моделей; `/model <имя>` — переключить
- `/help` — справка

## Установка на VM (devserver, /srv/projects/mailbridge)

```bash
cd /srv/projects/mailbridge
python3 -m venv venv && venv/bin/pip install -r requirements.txt
cp config.example.yaml config.yaml && nano config.yaml   # credы + chmod 600 config.yaml
sudo cp deploy/lc-mail-bridge.service /etc/systemd/system/
sudo systemctl daemon-reload && sudo systemctl enable --now lc-mail-bridge
journalctl -u lc-mail-bridge -f
```

## Подготовка Яндекс-аккаунта бота

1. Создай отдельный аккаунт (например `lc.bot.<x>@yandex.ru`).
2. Настройки → «Почтовые программы» → включить IMAP.
3. Безопасность → «Пароли приложений» → создать пароль для почты, вписать в config.yaml.

## Тестовый стенд (без реальных аккаунтов)

```bash
docker compose -f docker-compose.test.yml up -d        # GreenMail: bot@/client@bridge.test
venv/bin/python -m bridge.main config.test.yaml &      # мост против GreenMail
venv/bin/python scripts/test_client.py --config scripts/test_client.yaml --handshake
venv/bin/python scripts/test_client.py --config scripts/test_client.yaml --message "Привет!"
```

## Smoke-тест LibreChat

```bash
venv/bin/python scripts/smoke_test_librechat.py config.yaml
```

## Каталоги

- `bridge/` — код моста (config, crypto, state, imap_client, smtp_sender, librechat, bot, main)
- `scripts/` — test_client.py (имитация приложения), smoke_test_librechat.py
- `deploy/` — systemd-юнит
- `app/` — Android-приложение
