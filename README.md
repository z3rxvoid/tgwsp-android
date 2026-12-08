# TGWSP для Android

Локальный прокси для Telegram с управлением прямо с телефона. Запусти прокси в TGWSP, нажми **«Добавить в Telegram»** и подтверди подключение в Telegram.

[Скачать v18.1](https://github.com/z3rxvoid/tgwsp-android/releases/tag/v18.1) · [Все релизы](https://github.com/z3rxvoid/tgwsp-android/releases) · [Сообщить об ошибке](https://github.com/z3rxvoid/tgwsp-android/issues) · [Поддержать проект](#поддержка)

## Возможности

- Включение и выключение из быстрых настроек Android.
- Автоотключение по таймеру и переподключение при смене сети.
- Системная, светлая, тёмная и AMOLED темы, выбор палитры и размера текста.
- Раздельная проверка обновлений Android-приложения и ядра Flowseal.

## Что нового в v18.1

- Цвета щита в приложении и иконки Android следуют выбранной теме и палитре.
- Долгое нажатие на плитку быстрых настроек открывает TGWSP.
- В уведомлениях прокси отображается щит с мечом. В разделе поддержки обновлён значок Ethereum.

## Скриншоты

<p>
  <img src="docs/screenshots/home-graphite.png" width="220" alt="Главная в графитовой палитре">
  <img src="docs/screenshots/settings.png" width="220" alt="Настройки маршрутизации">
  <img src="docs/screenshots/journal.png" width="220" alt="Журнал подключений">
</p>

*Тестовая сборка TGWSP v18.2 на Android-эмуляторе, тема AMOLED и графитовая палитра.*

**Проверка исходного APK v18 (сборка 1800)** — [VirusTotal, 0/66 срабатываний](https://www.virustotal.com/gui/file/99278546053e60dc7ae9a9153cf397d12d840baca4948cbefae7bd29ea52d19a/detection).

## Обновления

Пока репозиторий закрыт, тестировщики получают обновления через **Supabase**. Чтобы вручную проверить наличие v18.1, открой **«Ещё → Обновления → Проверить APK»**. После открытия репозитория основным каналом станет **GitHub Releases**, а Supabase останется резервным. Проверка обновлений ядра Flowseal доступна отдельно.

## Авторы и платформы

- **Flowseal** — автор [оригинального TG WS Proxy](https://github.com/Flowseal/tg-ws-proxy).
- **[Z3RXVØID](https://github.com/z3rxvoid)** (aka Z3RXVV) — автор порта под Android.
- Спасибо **5 тестировщикам** за проверку приложения и отчёты об ошибках.

iOS-порт запланирован на 2027 год. Точной даты выхода пока нет.

## Поддержка

Если хочешь поддержать Android-порт, скопируй адрес для нужной валюты и сети.

**USDT · TRON (TRC20)**

```text
TLG86fJSYsdNqKRXTFQ3vfgEehiJ7jySkD
```

**BTC · Bitcoin**

```text
1BQrK6iZaCYjTSbKsW9Y218G3efvVDc22L
```

**ETH · Ethereum (ERC20)**

```text
0x2fdc5bb2584bf7f32ebfbe460f48910f77e5f5d1
```

## Сборка

Для отладочной сборки нужны JDK 17+, Android SDK 35 и Python 3.11. Открой проект в Android Studio или запусти `gradlew.bat assembleDebug`. Если Chaquopy не находит Python, укажи путь в `TGWSP_BUILD_PYTHON`.

Лицензия — [MIT](LICENSE).
