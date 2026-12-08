# TGWSP для Android

Локальный прокси для Telegram с управлением прямо с телефона. Запусти прокси в TGWSP, нажми **«Добавить в Telegram»** и подтверди подключение в Telegram.

[Скачать APK](https://github.com/z3rxvoid/tgwsp-android/releases/latest) · [Все релизы](https://github.com/z3rxvoid/tgwsp-android/releases) · [Сообщить об ошибке](https://github.com/z3rxvoid/tgwsp-android/issues)

## Возможности

- Плитка быстрых настроек включает и выключает прокси. Долгое нажатие открывает TGWSP.
- Автоотключение по таймеру и переподключение при смене сети.
- Системная, светлая, тёмная и AMOLED темы, выбор палитры и размера текста.
- Иконка приложения следует выбранной теме и палитре.
- Журнал подключений можно скопировать, отправить файлом или приложить фрагмент к отчёту на GitHub.
- Раздельная проверка обновлений Android-приложения и ядра Flowseal.

## Скриншоты

<p>
  <img src="docs/screenshots/home-graphite.png" width="220" alt="Главная в графитовой палитре">
  <img src="docs/screenshots/settings.png" width="220" alt="Настройки маршрутизации">
  <img src="docs/screenshots/journal.png" width="220" alt="Журнал подключений">
</p>

*Тестовая сборка TGWSP v18.2 на Android-эмуляторе, тема AMOLED и графитовая палитра.*

**Проверка исходного APK v18 (сборка 1800)** — [VirusTotal, 0/66 срабатываний](https://www.virustotal.com/gui/file/99278546053e60dc7ae9a9153cf397d12d840baca4948cbefae7bd29ea52d19a/detection).

## Обновления

В приложении открой **«Ещё → Обновления → Проверить APK»**. GitHub Releases используется как основной источник, Supabase — как резервный. Во время закрытого тестирования обновления доступны через Supabase.

## Авторы и платформы

- **Flowseal** — автор [оригинального TG WS Proxy](https://github.com/Flowseal/tg-ws-proxy).
- **[Z3RXVØID](https://github.com/z3rxvoid)** (aka Z3RXVV) — автор порта под Android.
- Спасибо **5 тестировщикам** за проверку приложения и отчёты об ошибках.

iOS-порт запланирован на 2027 год. Точной даты выхода пока нет.

## Сборка

Для отладочной сборки нужны JDK 17+, Android SDK 35 и Python 3.11. Открой проект в Android Studio или запусти `gradlew.bat assembleDebug`. Если Chaquopy не находит Python, укажи путь в `TGWSP_BUILD_PYTHON`.

Лицензия — [MIT](LICENSE).
