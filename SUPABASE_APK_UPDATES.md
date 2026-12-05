# APK updates from Supabase Storage

TGWSP checks the Android APK manifest separately from the Flowseal Python-core updater. No database table, Supabase SDK, service-role key, or secret is needed. The APK reads two public objects over HTTPS; uploads are done by the owner from the Supabase Dashboard.

## One-time setup

1. Create a Supabase project on the Free plan and create a **public** Storage bucket named `tgwsp-apk-releases-z3rxvv`.
2. Copy the project URL from **Project Settings → API**. It looks like `https://PROJECT_REF.supabase.co`.
3. In TGWSP's **Updates** section, paste the public URL ending in `/storage/v1/object/public/tgwsp-apk-releases-z3rxvv/latest.json`, then tap **Check APK** once. The URL is saved on that device; automatic checks on launch are enabled by default.
4. If Android asks for permission to install apps from TGWSP, enable it for this app. Android will still show a confirmation for every APK installation.

Public bucket means anyone with an object URL can download that APK. Dashboard uploads still require signing in to the Supabase owner account. Do not add a Supabase service-role key or the Android signing keystore to the app or bucket.

## Publish each release

After building a signed release APK with the existing local release keystore, run this in PowerShell from the project directory:

```powershell
.\prepare-supabase-upload.ps1 -ProjectUrl 'https://PROJECT_REF.supabase.co' -Notes 'Short release notes'
```

The script creates `supabase-upload/TGWSProxy-Android-<versionCode>.apk` and `supabase-upload/latest.json`. In the Supabase Dashboard, upload the APK to `tgwsp-apk-releases-z3rxvv` first, then upload `latest.json` and replace the old manifest. Keep a few older APK files if you want a rollback; delete older objects when Storage usage approaches the quota.

The manifest has this shape:

```json
{
  "packageName": "org.flowseal.tgwsproxy",
  "versionCode": 14,
  "versionName": "1.11.7-android14",
  "apkUrl": "https://PROJECT_REF.supabase.co/storage/v1/object/public/tgwsp-apk-releases-z3rxvv/TGWSProxy-Android-14.apk",
  "sha256": "64 lowercase hex characters",
  "notes": "Short release notes"
}
```

The app checks the package name, version, bucket URL, SHA-256 and APK signing certificate before showing Android's installer. A release must use the same local signing key as the installed app. Never upload `signing/TGWSP-release.p12`, its password file, or any Supabase secret.

## Free-plan notes

Supabase currently lists 1 GB Storage, a 50 MB maximum per uploaded file, and 5 GB each of cached and uncached egress on Free. The current combined APK is about 40 MB, so it fits, but only with limited headroom. Free projects may pause after a week without activity. Check the current [Supabase pricing](https://supabase.com/pricing) before broad distribution.
## Основной канал GitHub Releases с v18

В приложении задан адрес `z3rxvoid/tgwsp-android`. Для автоматической проверки репозиторий и релизы должны быть публичными. Если фактический адрес отличается, поменяйте `GITHUB_REPOSITORY` в `ApkUpdater.kt` до сборки переходного APK.

1. Выпустите обычный релиз с тегом `v18` (далее `v18.1`, `v18.2` и т. д.). Сборку приложения подпишите прежним ключом и приложите к релизу под именем `TGWSProxy-Android.apk`.
2. Для GitHub-канала внутренний номер равен `основная версия × 100 + номер после точки`: `v18` → `1800`, `v18.1` → `1801`. Указывайте соответствующий `versionCode` в Gradle до сборки. Хеш APK приложение берёт из GitHub API.
3. Зеркалируйте тот же подписанный APK в Supabase и обновляйте `latest.json` как раньше. Если GitHub недоступен или там нет версии новее установленной, приложение проверит Supabase.

