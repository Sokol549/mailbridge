# E2E Mail — зашифрованный чат поверх обычной почты

Мессенджер для Android, который доставляет сообщения через обычную почту
(Яндекс или Mail.ru), шифруя всё содержимое PGP. Для провайдера это просто
парочка писем — прочитать их может только получатель с ключом.

В пару к приложению идёт **мост** — Python-сервис, который принимает письма,
расшифровывает, отправляет текст в LibreChat (ваш аккаунт) и отвечает
зашифрованным письмом. Переписки с ботом появляются в обычном интерфейсе
LibreChat.

```
[Приложение] --IMAP/SMTP--> Почта <--IMAP/SMTP-- [Мост (сервер)] --HTTPS--> LibreChat
      |                                                              |
  PGP-ключи собеседников                                        модель отвечает
```

## Возможности

- **Чат, а не почта**: список чатов, пузыри, статусы доставки, уведомления —
  интерфейс мессенджера. Почта используется только как зашифрованный транспорт.
- **Провайдеры**: Яндекс (`imap.yandex.ru:993`) и Mail.ru (`imap.mail.ru:993`) —
  выбор на экране входа; работает с паролем приложения.
- **Сквозное шифрование**: Ed25519/X25519 (PGPainless на Android, GnuPG на мосту).
  Обмен ключами — автоматический handshake-письмом; отпечаток виден в шапке чата.
- **Мгновенная доставка**: foreground-сервис держит IMAP IDLE — сервер сам
  сообщает о новом письме; уведомления приходят через секунду.
- **Чистый ящик**: обработанные письма автоматически переносятся в папку `E2E`,
  обычная почта не трогается.
- **Чат с LibreChat**: отдельный чат с ботом-мостом, команды `/new`, `/model`,
  `/model <имя>`, `/help`; креды LibreChat вводятся в приложении и передаются
  мосту зашифрованным сообщением (`LC-CONFIG`).
- **Переписка с людьми**: собеседник ставит то же приложение — между вами E2E
  без какого-либо сервера.

## Структура

- `app/` — Android-приложение (Kotlin, Jetpack Compose, PGPainless, Jakarta Mail)
- `bridge/` — Python-мост (imapclient, python-gnupg, httpx)
- `scripts/` — тестовый клиент (имитация приложения) и smoke-тест LibreChat
- `deploy/` — systemd-юнит для моста
- `docker-compose.test.yml` — GreenMail для локального E2E-тестирования

## Настройка приложения

1. Установите APK (см. Releases), разрешите установку и уведомления.
2. Выберите провайдера (Яндекс / Mail.ru), введите адрес почты и
   **пароль приложения** (создаётся в настройках безопасности провайдера;
   обычный пароль не подойдёт).
3. Адрес бота-моста — если хотите чат с ИИ; LibreChat-креды — опционально,
   проверяются кнопкой до подключения.
4. Первое сообщение автоматически отправляет handshake — ключи обменяются.

## Настройка моста (сервер/VM)

```bash
cd /srv/projects/mailbridge
python3 -m venv venv && venv/bin/pip install -r requirements.txt
cp config.example.yaml config.yaml && nano config.yaml   # imap_host/smtp_host провайдера
chmod 600 config.yaml
sudo cp deploy/lc-mail-bridge.service /etc/systemd/system/
sudo systemctl daemon-reload && sudo systemctl enable --now lc-mail-bridge
journalctl -u lc-mail-bridge -f
```

Креды LibreChat не обязательно прописывать в конфиге — их можно отправить
мосту из приложения (команда `LC-CONFIG` зашифрованным письмом), мост
проверит вход и сохранит их сам.

## Тесты

```bash
docker compose -f docker-compose.test.yml up -d          # GreenMail: bot@/client@bridge.test
venv/bin/python -m bridge.main config.test.yaml &
venv/bin/python scripts/test_client.py --config scripts/test_client.yaml --handshake
venv/bin/python scripts/test_client.py --config scripts/test_client.yaml --message "Привет!"
venv/bin/python scripts/smoke_test_librechat.py config.yaml   # проверка API LibreChat
```

## Безопасность

- Приватные ключи PGP хранятся только на устройстве (приложение) или в
  `data/gnupg` на сервере моста.
- Пароли почты: в приложении — в DataStore устройства; на мосту — в
  `config.yaml` (chmod 600, вне репозитория; `config.yaml` в `.gitignore`).
- Тела писем всегда PGP-зашифрованы; тема содержит только служебный тег
  (`E2E <tag>`), без содержимого.
