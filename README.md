# TGWSP для Android

Локальный прокси для Telegram с управлением прямо с телефона. Запусти прокси в TGWSP, нажми **«Добавить в Telegram»** и подтверди подключение в Telegram.

[Релизы](https://github.com/z3rxvoid/tgwsp-android/releases) · [Сообщить об ошибке](https://github.com/z3rxvoid/tgwsp-android/issues) · [Поддержать проект](#поддержка)

## Возможности

- Включение и выключение из быстрых настроек Android.
- Автоотключение по таймеру и переподключение при смене сети.
- Системная, светлая, тёмная и AMOLED темы, выбор палитры и размера текста.
- Раздельная проверка обновлений Android-приложения и ядра Flowseal.

## Скриншоты

<p>
  <img src="docs/screenshots/home-light.png" width="220" alt="Главная в светлой теме">
  <img src="docs/screenshots/home-dark.png" width="220" alt="Главная в тёмной теме">
  <img src="docs/screenshots/home-amoled.png" width="220" alt="Главная в теме AMOLED">
</p>

*Скриншоты сделаны на Android-эмуляторе. На них показаны предыдущие сборки интерфейса.*

## Обновления

Основной канал для будущих публичных релизов — **GitHub Releases**. Автоматическая проверка этого канала рассчитана на версии с **v18** и требует публичного репозитория. Пока проект закрыт, тестовые обновления идут через **Supabase**. После перехода Supabase останется резервным каналом на случай недоступности GitHub. Ядро обновляется отдельно из проекта Flowseal.

## Авторы и платформы

- **Flowseal** — автор [оригинального TG WS Proxy](https://github.com/Flowseal/tg-ws-proxy).
- **Z3RXVV** — автор порта под Android.
- Спасибо **@fbc_26** за тестирование и отчёты об ошибках.

iOS-порт пока вне плана Android-проекта. Им займётся другой разработчик.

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
