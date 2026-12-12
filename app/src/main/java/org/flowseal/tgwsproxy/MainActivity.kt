package org.flowseal.tgwsproxy

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.ContextCompat.startForegroundService

class MainActivity : Activity() {
    private enum class Appearance(val label: String, val nightMode: Int?) {
        SYSTEM("Как в системе", null),
        LIGHT("Светлая", android.content.res.Configuration.UI_MODE_NIGHT_NO),
        DARK("Тёмная", android.content.res.Configuration.UI_MODE_NIGHT_YES),
        AMOLED("AMOLED", android.content.res.Configuration.UI_MODE_NIGHT_YES)
    }

    private var appearance = Appearance.SYSTEM
    private var recreatingAppearance = false
    private val textSizes = listOf("Системный", "Крупный", "Очень крупный")
    private val palettes = listOf(
        "Синий" to null, "Зелёный" to 0xff237354.toInt(),
        "Фиолетовый" to 0xff7250a5.toInt(), "Бирюзовый" to 0xff15696d.toInt(),
        "Розовый" to 0xffa53e6b.toInt(), "Янтарный" to 0xff8a570c.toInt(),
        "Красный" to 0xffa33e42.toInt(), "Графитовый" to 0xff505966.toInt()
    )
    private var textSizeChoice = 0
    private var accentChoice = 0
    private fun uiColor(role: Int): Int {
        val seed = palettes[accentChoice].second ?: return getColor(role)
        val dark = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val canvas = if (dark) 0xff131318.toInt() else 0xfffbfafc.toInt()
        val ink = if (dark) 0xfff1edf4.toInt() else 0xff201e24.toInt()
        fun blend(base: Int, strength: Float) = androidx.core.graphics.ColorUtils.blendARGB(base, seed, strength)
        return when (role) {
            R.color.ui_primary -> seed
            R.color.ui_canvas -> blend(canvas, if (dark) .10f else .02f)
            R.color.ui_navigation -> blend(canvas, if (dark) .20f else .06f)
            R.color.ui_field, R.color.ui_status -> blend(canvas, if (dark) .26f else .08f)
            R.color.ui_chip, R.color.ui_secondary, R.color.ui_starting, R.color.ui_selected ->
                blend(canvas, if (dark) .42f else .13f)
            R.color.ui_outline, R.color.ui_status_outline, R.color.ui_navigation_outline ->
                blend(canvas, if (dark) .54f else .18f)
            R.color.ui_ink, R.color.ui_control_ink, R.color.ui_status_ink -> blend(ink, .08f)
            R.color.ui_accent_ink, R.color.ui_heading -> blend(ink, if (dark) .25f else .56f)
            R.color.ui_muted, R.color.ui_subtitle, R.color.ui_placeholder ->
                androidx.core.graphics.ColorUtils.blendARGB(ink, canvas, .32f)
            else -> getColor(role)
        }
    }
    private val canvasColor: Int
        get() = if (appearance == Appearance.AMOLED) android.graphics.Color.BLACK
        else uiColor(R.color.ui_canvas)

    override fun attachBaseContext(base: android.content.Context) {
        val saved = Prefs.string(base, "appearance", Appearance.SYSTEM.name)
        appearance = Appearance.entries.firstOrNull { it.name == saved } ?: Appearance.SYSTEM
        textSizeChoice = Prefs.int(base, "appearance_text_size", 0).coerceIn(textSizes.indices)
        accentChoice = Prefs.int(base, "appearance_accent", 0).coerceIn(palettes.indices)
        val nightMode = appearance.nightMode
        if (nightMode == null && textSizeChoice == 0) {
            super.attachBaseContext(base)
        } else {
            val config = android.content.res.Configuration(base.resources.configuration)
            if (nightMode != null) {
                config.uiMode = (config.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or nightMode
            }
            config.fontScale *= listOf(1f, 1.15f, 1.30f)[textSizeChoice]
            super.attachBaseContext(base.createConfigurationContext(config))
        }
    }
    private val prefs by lazy { Prefs.defaults(this) }
    private lateinit var status: TextView
    private lateinit var statusPanel: LinearLayout
    private lateinit var timerLabel: TextView
    private lateinit var logs: TextView
    private lateinit var port: EditText
    private lateinit var secret: EditText
    private lateinit var dc: EditText
    private lateinit var pool: EditText
    private lateinit var cfDomains: EditText
    private lateinit var workerDomains: EditText
    private lateinit var fakeTls: EditText
    private lateinit var bufferKb: EditText
    private lateinit var logMaxMb: EditText
    private lateinit var autoStopHours: EditText
    private lateinit var autoStopEnabled: CheckBox
    private lateinit var autoRestartEnabled: CheckBox
    private val apkManifestKey = "supabase_manifest_url"
    private val defaultApkManifest = "https://wzdaeeqrbecgfwdhvmzg.supabase.co/storage/v1/object/public/tgwsp-apk-releases-z3rxvv/latest.json"
    private lateinit var updateInfo: TextView
    private lateinit var apkUpdateInfo: TextView
    private lateinit var updateButton: Button
    private lateinit var apkUpdateButton: Button
    private lateinit var checkUpdateButton: Button
    private lateinit var copyLogsButton: Button
    private lateinit var connectButton: Button
    private lateinit var telegramButton: Button
    private lateinit var cfTestButton: Button
    private lateinit var workerTestButton: Button
    private lateinit var checkUpdatesOnStart: CheckBox
    private lateinit var checkApkUpdatesOnStart: CheckBox
    private lateinit var cf: CheckBox
    private lateinit var h2: CheckBox
    private lateinit var disableSecure: CheckBox
    private lateinit var customCfEnabled: CheckBox
    private lateinit var workerEnabled: CheckBox
    private lateinit var testDc: CheckBox
    private lateinit var proxyProtocol: CheckBox
    private lateinit var verbose: CheckBox
    private var pendingRelease: UpstreamRelease? = null
    private var pendingApkRelease: ApkRelease? = null
    private var updateDownloaded = false
    private var appliedUpdateOnLaunch = false
    private var lastProxyUiState: Int? = null
    private var selectedPage = "Главная"
    private val refresh = object : Runnable {
        override fun run() {
            if (!::status.isInitialized) return
            val running = Prefs.boolean(this@MainActivity, Prefs.RUNNING, false)
            val starting = Prefs.boolean(this@MainActivity, Prefs.STARTING, false)
            val uiState = when { running -> 2; starting -> 1; else -> 0 }
            val statusText = when (uiState) {
                2 -> "Прокси включён"
                1 -> "Подключаем прокси…"
                else -> "Прокси выключен"
            }
            if (status.text.toString() != statusText) status.text = statusText
            val timer = if (running) autoStopCountdown() else ""
            if (timerLabel.text.toString() != timer) timerLabel.text = timer
            val timerVisibility = if (timer.isBlank()) View.GONE else View.VISIBLE
            if (timerLabel.visibility != timerVisibility) timerLabel.visibility = timerVisibility
            val stateChanged = lastProxyUiState != uiState
            if (stateChanged) {
                val (textColor, surfaceColor) = when (uiState) {
                    2 -> uiColor(R.color.ui_success_ink) to uiColor(R.color.ui_success_surface)
                    1 -> uiColor(R.color.ui_accent_ink) to uiColor(R.color.ui_starting)
                    else -> uiColor(R.color.ui_status_ink) to uiColor(R.color.ui_status)
                }
                status.setTextColor(textColor)
                statusPanel.background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(surfaceColor)
                    setStroke(dp(1), if (uiState == 2) uiColor(R.color.ui_success_outline) else uiColor(R.color.ui_status_outline))
                    cornerRadius = dp(20).toFloat()
                }
                lastProxyUiState = uiState
            }
            if (::connectButton.isInitialized) {
                val label = when (uiState) { 2 -> "Остановить прокси"; 1 -> "Запускаю…"; else -> "Запустить прокси" }
                if (connectButton.text.toString() != label) connectButton.text = label
                if (connectButton.isEnabled != !starting) connectButton.isEnabled = !starting
                if (stateChanged) {
                    connectButton.background = homeButtonBackground(
                        if (uiState == 2) R.color.ui_stop else R.color.ui_primary
                    )
                }
            }
            status.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selectedPage = savedInstanceState?.getString("selected_page") ?: "Главная"
        Prefs.ensureSecret(this)
        Prefs.ensureMobileDefaults(this)
        tuneMobilePoolDefault()
        appliedUpdateOnLaunch = Prefs.boolean(this, "upstream_restart_pending", false)
        if (appliedUpdateOnLaunch) prefs.edit().putBoolean("upstream_restart_pending", false).apply()
        requestNotificationPermissionIfNeeded()
        setContentView(buildScreen())
        loadSettings()
        showPreviousCrashIfAny()
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        if (prefs.getString("release_notice_seen", null) != version) showReleaseNotice(version.orEmpty())
        if (Prefs.boolean(this, "check_updates_on_start", true)) checkUpstreamUpdate()
        if (Prefs.boolean(this, "check_apk_updates_on_start", true)) checkApkUpdate()
    }

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        val field = currentFocus as? EditText
        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN && field != null) {
            val bounds = android.graphics.Rect()
            if (!field.getGlobalVisibleRect(bounds) || !bounds.contains(event.rawX.toInt(), event.rawY.toInt())) {
                dismissEditor(field)
            }
        }
        return super.dispatchTouchEvent(event)
    }

    private fun dismissEditor(field: EditText) {
        getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .hideSoftInputFromWindow(field.windowToken, 0)
        field.clearFocus()
    }

    override fun onStart() {
        super.onStart()
        refresh.run()
    }

    override fun onStop() {
        status.removeCallbacks(refresh)
        if (!isChangingConfigurations && !recreatingAppearance) {
            runCatching { updateLauncherIcon() }.onFailure {
                android.util.Log.w("TGWSP", "Launcher icon update failed", it)
            }
        }
        super.onStop()
    }

    private fun updateLauncherIcon() {
        val savedTheme = prefs.getString("appearance", Appearance.SYSTEM.name)
        val systemNight = applicationContext.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val mode = when (savedTheme) {
            Appearance.LIGHT.name -> "Light"
            Appearance.DARK.name -> "Dark"
            Appearance.AMOLED.name -> "Amoled"
            else -> if (systemNight) "Dark" else "Light"
        }
        val palette = prefs.getInt("appearance_accent", 0).coerceIn(palettes.indices)
        val desired = android.content.ComponentName(packageName, "$packageName.Launcher$mode$palette")
        val launcherIntent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setPackage(packageName)
        val obsolete = packageManager.queryIntentActivities(launcherIntent, 0)
            .map { android.content.ComponentName(packageName, it.activityInfo.name) }
            .filter { it != desired }
        if (obsolete.isEmpty() && packageManager.resolveActivity(launcherIntent, 0)?.activityInfo?.name == desired.className) return

        val enable = android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        val disable = android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        val keepRunning = android.content.pm.PackageManager.DONT_KILL_APP
        if (Build.VERSION.SDK_INT >= 33) {
            val changes = listOf(android.content.pm.PackageManager.ComponentEnabledSetting(desired, enable, keepRunning)) +
                obsolete.map { android.content.pm.PackageManager.ComponentEnabledSetting(it, disable, keepRunning) }
            packageManager.setComponentEnabledSettings(changes)
        } else {
            packageManager.setComponentEnabledSetting(desired, enable, keepRunning)
            obsolete.forEach { packageManager.setComponentEnabledSetting(it, disable, keepRunning) }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("selected_page", selectedPage)
    }

    private fun buildScreen(): View {
        window.statusBarColor = canvasColor
        window.navigationBarColor = canvasColor
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        val dark = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(10))
            setBackgroundColor(canvasColor)
        }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                    androidx.core.view.WindowInsetsCompat.Type.displayCutout()
            )
            val keyboard = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime())
            view.setPadding(safe.left + dp(14), safe.top + dp(8),
                safe.right + dp(14), maxOf(safe.bottom, keyboard.bottom) + dp(6))
            insets
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_brand_shield)
            imageTintList = android.content.res.ColorStateList.valueOf(uiColor(R.color.ui_accent_ink))
            background = android.graphics.drawable.GradientDrawable().apply {
                val chip = uiColor(R.color.ui_chip)
                val iconBackground = if (appearance == Appearance.AMOLED) {
                    androidx.core.graphics.ColorUtils.blendARGB(android.graphics.Color.BLACK, chip, .45f)
                } else chip
                setColor(iconBackground)
                cornerRadius = dp(15).toFloat()
            }
            setPadding(dp(6), dp(6), dp(6), dp(6))
            contentDescription = "TGWSP"
        }, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(8) })
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brand.addView(TextView(this).apply {
            text = "TGWSP"
            textSize = 25f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(uiColor(R.color.ui_ink))
        })
        brand.addView(TextView(this).apply {
            text = "Прокси для Telegram"
            textSize = 12f
            letterSpacing = 0f
            setTextColor(uiColor(R.color.ui_subtitle))
        })
        titleRow.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        titleRow.addView(TextView(this).apply {
            text = "v${packageManager.getPackageInfo(packageName, 0).versionName}"
            textSize = 11f
            setTextColor(uiColor(R.color.ui_accent_ink))
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(uiColor(R.color.ui_chip))
                cornerRadius = dp(14).toFloat()
            }
        })
        statusPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        status = TextView(this).apply {
            textSize = 19f
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(uiColor(R.color.ui_status_ink))
        }
        timerLabel = TextView(this).apply {
            textSize = 13f
            setTextColor(uiColor(R.color.ui_muted))
            visibility = View.GONE
        }
        statusPanel.addView(status, matchWrap())
        statusPanel.addView(timerLabel, matchWrap())
        val navigation = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(uiColor(R.color.ui_navigation))
                setStroke(dp(1), uiColor(R.color.ui_navigation_outline))
                cornerRadius = dp(22).toFloat()
            }
        }
        val pageHost = FrameLayout(this)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(pageHost, LinearLayout.LayoutParams(-1, 0, 1f))

        heading(content, "Оформление")
        val appearanceCard = card(content)
        appearanceCard.addView(button("Тема: ${appearance.label}") { chooseAppearance() },
            matchWrap().apply { bottomMargin = dp(8) })
        appearanceCard.addView(button("Размер текста: ${textSizes[textSizeChoice]}") {
            chooseAppearanceOption("Размер текста", "appearance_text_size", textSizes, textSizeChoice)
        }, matchWrap().apply { bottomMargin = dp(8) })
        appearanceCard.addView(button("Палитра: ${palettes[accentChoice].first}") {
            chooseAppearanceOption("Палитра", "appearance_accent", palettes.map { it.first }, accentChoice)
        }, matchWrap())
        heading(content, "Локальное подключение")
        val connectionCard = card(content)
        text(connectionCard, "IP-адрес: 127.0.0.1")
        port = field(connectionCard, "Локальный порт", "1443", "port")
        secret = field(connectionCard, "Ключ", "", "secret")
        row(connectionCard,
            button("Новый ключ") { secret.setText(newSecret()); saveOnly() },
            button("Копировать") { copySecret() })
        heading(content, "Маршрутизация")
        val routeCard = card(content)
        cf = check(routeCard, "Включить CF-прокси", true, "cf")
        h2 = check(routeCard, "Мультиплексирование медиа (HTTP/2)", true, "h2")
        cfTestButton = button("Тест") { runConnectivityTest(false) }
        row(routeCard, cfTestButton)
        customCfEnabled = check(routeCard, "Свой домен", !Prefs.string(this, "cf_domains", "").isBlank(), "cf_custom_enabled")
        cfDomains = field(routeCard, "Свой домен Cloudflare (необязательно)", "", "cf_domains")
        customCfEnabled.setOnCheckedChangeListener { _, checked -> cfDomains.isEnabled = checked }
        cfDomains.isEnabled = customCfEnabled.isChecked
        heading(content, "Дополнительные настройки")
        val advancedCard = card(content)
        dc = field(advancedCard, "Датацентры Telegram (DC:IP)", Prefs.DEFAULT_DC, "dc")
        pool = field(advancedCard, "Пул WebSocket-сессий (0–64)", "0", "pool")
        fakeTls = field(advancedCard, "Fake TLS домен (необязательно)", "", "fake_tls")
        testDc = check(advancedCard, "Тестовые DC", false, "test_dc")
        proxyProtocol = check(advancedCard, "HAProxy PROXY protocol v1", false, "proxy_protocol")
        heading(content, "Автоотключение")
        val autoStopCard = card(content)
        autoStopEnabled = check(autoStopCard, "Отключать прокси автоматически", true, "auto_stop_enabled")
        autoStopHours = field(autoStopCard, "Через сколько часов после запуска (1–24)", "3", "auto_stop_hours")
        autoRestartEnabled = check(autoStopCard, "Перезапускать прокси по таймеру", false, "auto_restart_enabled")
        autoStopEnabled.setOnCheckedChangeListener { _, enabled ->
            autoStopHours.isEnabled = enabled
            autoRestartEnabled.isEnabled = enabled
        }
        autoStopHours.isEnabled = autoStopEnabled.isChecked
        autoRestartEnabled.isEnabled = autoStopEnabled.isChecked
        text(autoStopCard, "По умолчанию прокси отключается через 3 часа после запуска. Сохранённое время применяется при следующем запуске прокси.")

        heading(content, "Производительность")
        val performanceCard = card(content)
        verbose = check(performanceCard, "Подробное логирование (verbose)", false, "verbose")
        disableSecure = check(performanceCard, "Выключить TLS для CF-прокси и CF-worker", false, "disable_secure")
        val syncH2State = {
            h2.isEnabled = cf.isChecked && !disableSecure.isChecked && !testDc.isChecked
        }
        cf.setOnCheckedChangeListener { _, _ -> syncH2State() }
        disableSecure.setOnCheckedChangeListener { _, _ -> syncH2State() }
        testDc.setOnCheckedChangeListener { _, _ -> syncH2State() }
        syncH2State()
        bufferKb = field(performanceCard, "Буфер, КБ (по умолчанию 256)", "256", "buffer_kb")
        logMaxMb = field(performanceCard, "Макс. размер лога, МБ (по умолчанию 5)", "5", "log_max_mb")
        heading(content, "Cloudflare Worker")
        val workerCard = card(content)
        workerEnabled = check(workerCard, "Использовать Cloudflare Worker", !Prefs.string(this, "worker_domains", "").isBlank(), "worker_enabled")
        workerDomains = field(workerCard, "Cloudflare Worker домены (через запятую)", "", "worker_domains")
        workerTestButton = button("Тест Worker") { runConnectivityTest(true) }
        row(workerCard, workerTestButton)
        workerEnabled.setOnCheckedChangeListener { _, checked ->
            workerDomains.isEnabled = checked
            workerTestButton.isEnabled = checked
        }
        workerDomains.isEnabled = workerEnabled.isChecked
        workerTestButton.isEnabled = workerEnabled.isChecked
        heading(content, "Журнал подключений")
        val logCard = card(content)
        logs = TextView(this).apply {
            textSize = 12f
            setTextColor(uiColor(R.color.ui_ink))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            minHeight = dp(100)
            setTextIsSelectable(true)
            visibility = View.GONE
        }
        logCard.addView(logs, matchWrap())
        text(logCard, "Для диагностики можно скопировать последние строки или отправить журнал файлом.")
        copyLogsButton = button("Копировать") { copyLogs() }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(5)
        }
        logCard.addView(button("Поделиться журналом") { openLogsFile() }, matchWrap().apply {
            marginStart = dp(3)
            marginEnd = dp(3)
            bottomMargin = dp(6)
        })
        row(logCard, button("Создать Issue с журналом") { openLogIssue() })
        row(logCard, copyLogsButton,
            button("Очистить") {
                prefs.edit().remove(Prefs.LOGS).apply()
                java.io.File(filesDir, "tg-ws-proxy.log").delete()
                logs.text = ""
                toast("Журнал очищен")
            })

        heading(content, "Обновления")
        val updatesCard = card(content)
        heading(updatesCard, "Ядро Flowseal")
        checkUpdatesOnStart = check(updatesCard, "Проверять обновления ядра при запуске", true, "check_updates_on_start")
        checkUpdatesOnStart.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("check_updates_on_start", checked).apply()
        }
        updateInfo = TextView(this).apply {
            text = "Текущая версия ядра: ${sourceVersion()}\nПроверяю GitHub…"
            textSize = 13f
            setTextColor(uiColor(R.color.ui_muted))
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        updatesCard.addView(updateInfo, matchWrap())
        checkUpdateButton = button("Проверить GitHub") { checkUpstreamUpdate() }
        row(updatesCard,
            checkUpdateButton,
            button("Релизы") { openUrl("https://github.com/Flowseal/tg-ws-proxy/releases") })
        updateButton = button("Скачать обновление") { handleUpdateAction() }
        updateButton.visibility = View.GONE
        updatesCard.addView(updateButton, matchWrap())
        val appUpdatesCard = card(content)
        heading(appUpdatesCard, "Приложение TGWSP")
        text(appUpdatesCard, "Установлена версия ${packageManager.getPackageInfo(packageName, 0).versionName}")
        text(appUpdatesCard, "GitHub Releases · резервный канал Supabase")
        checkApkUpdatesOnStart = check(appUpdatesCard, "Проверять новую APK-версию при запуске", true, "check_apk_updates_on_start")
        checkApkUpdatesOnStart.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("check_apk_updates_on_start", checked).apply()
        }
        row(appUpdatesCard, button("Адрес резервного канала") { editApkManifest() })
        row(appUpdatesCard, button("Предыдущие версии") { showPreviousVersions() })
        apkUpdateInfo = TextView(this).apply {
            text = "APK-обновление пока не проверено."
            textSize = 13f
            setTextColor(uiColor(R.color.ui_muted))
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        appUpdatesCard.addView(apkUpdateInfo, matchWrap())
        row(appUpdatesCard, button("Проверить APK") { checkApkUpdate() })
        apkUpdateButton = button("Скачать и установить APK") { installApkUpdate() }
        apkUpdateButton.visibility = View.GONE
        appUpdatesCard.addView(apkUpdateButton, matchWrap())

        heading(content, "О приложении")
        val aboutCard = card(content)
        text(aboutCard, "TGWSP — Telegram WebSocket Proxy для Android\n" +
            "Оригинальный проект и автор ядра: Flowseal\n" +
            "Автор Android-порта: Z3RXVØID (aka Z3RXVV)\n" +
            "Версия ядра: ${sourceVersion()} · лицензия MIT\n" +
            "Прокси работает локально на этом телефоне: 127.0.0.1.")
        row(aboutCard, button("Проект Flowseal на GitHub") {
            openUrl("https://github.com/Flowseal/tg-ws-proxy")
        })
        text(aboutCard, "Журнал можно сохранить или отправить файлом. MTProto-секрет и ссылка подключения скрываются в копии.")

        val actions = object : LinearLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val first = getChildAt(0)
                val second = getChildAt(1)
                first.layoutParams.height = LayoutParams.WRAP_CONTENT
                second.layoutParams.height = LayoutParams.WRAP_CONTENT
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                if (first.measuredHeight != second.measuredHeight) {
                    val height = maxOf(first.measuredHeight, second.measuredHeight)
                    first.layoutParams.height = height
                    second.layoutParams.height = height
                    super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                }
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(2), dp(8), dp(2), dp(4))
        }
        connectButton = homeButton("Запустить прокси", R.color.ui_primary) {
            if (Prefs.boolean(this, Prefs.RUNNING, false)) stopProxy()
            else if (!Prefs.boolean(this, Prefs.STARTING, false) && saveSettings()) startProxy()
        }.apply {
            setTextColor(0xffffffff.toInt())
        }
        actions.addView(connectButton, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
        telegramButton = homeButton("Добавить в Telegram", R.color.ui_secondary) {
            if (saveSettings()) openTelegram()
        }
        actions.addView(telegramButton, matchWrap())

        val allViews = (0 until content.childCount).map { content.getChildAt(it) }
        content.removeAllViews()
        val pages = linkedMapOf(
            "Главная" to LinearLayout(this).apply { orientation = LinearLayout.VERTICAL },
            "Настройки" to LinearLayout(this).apply { orientation = LinearLayout.VERTICAL },
            "Журнал" to LinearLayout(this).apply { orientation = LinearLayout.VERTICAL },
            "О приложении" to LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        )
        val homePage = pages["Главная"]!!
        homePage.addView(titleRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        val horizontal = resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val connection = LinearLayout(this).apply {
            orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        homePage.addView(connection, matchWrap())
        if (horizontal) {
            connection.addView(statusPanel, LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginEnd = dp(12)
            })
            connection.addView(actions, LinearLayout.LayoutParams(0, -2, 1f))
        } else {
            connection.addView(statusPanel, matchWrap())
            connection.addView(actions, matchWrap())
        }
        pageTitle(pages.getValue("Настройки"), "Настройки")
        pageTitle(pages.getValue("Журнал"), "Журнал")
        pageTitle(pages.getValue("О приложении"), "Ещё")
        var sectionPage = "Настройки"
        allViews.forEach { child ->
            if (child is TextView && child.tag is String && (child.tag as String).startsWith("section:")) {
                val section = (child.tag as String).removePrefix("section:")
                sectionPage = when (section) {
                    "Журнал подключений" -> "Журнал"
                "Обновления", "О приложении" -> "О приложении"
                    else -> "Настройки"
                }
            }
            pages[sectionPage]!!.addView(child)
        }
        val saveSettingsButton = button("Сохранить настройки") {
            if (saveSettings()) toast("Настройки сохранены")
        }
        root.addView(saveSettingsButton, matchWrap().apply {
            topMargin = dp(6)
            bottomMargin = dp(6)
        })
        val morePage = pages.getValue("О приложении")
        morePage.addView(button("Что нового") { showReleaseNotes() }, 1, matchWrap())
        val supportToggle = button("Поддержка проекта  ▾") { }
        morePage.addView(supportToggle, matchWrap())
        val support = card(morePage).apply { visibility = View.GONE }
        supportToggle.setOnClickListener {
            val expanded = support.visibility != View.VISIBLE
            support.visibility = if (expanded) View.VISIBLE else View.GONE
            supportToggle.text = if (expanded) "Поддержка проекта  ▴" else "Поддержка проекта  ▾"
        }
        val wallets = mapOf(
            "USDT · TRON (TRC20)" to "TLG86fJSYsdNqKRXTFQ3vfgEehiJ7jySkD",
            "BTC · Bitcoin" to "1BQrK6iZaCYjTSbKsW9Y218G3efvVDc22L",
            "ETH · Ethereum (ERC20)" to "0x2fdc5bb2584bf7f32ebfbe460f48910f77e5f5d1"
        )
        val walletIcons = mapOf("USDT" to ("₮" to 0xff16765d.toInt()),
            "BTC" to ("₿" to 0xff985400.toInt()))
        wallets.forEach { (currency, address) ->
            val ticker = currency.substringBefore(' ')
            val label = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, dp(6))
            }
            val badge = if (ticker == "ETH") ImageView(this).apply {
                setImageResource(R.drawable.ic_ethereum)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            } else TextView(this).apply {
                val (symbol, color) = walletIcons.getValue(ticker)
                text = symbol
                textSize = 19f
                gravity = Gravity.CENTER
                setTextColor(android.graphics.Color.WHITE)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(color)
                }
            }
            label.addView(badge, LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(8) })
            label.addView(TextView(this).apply {
                text = currency
                textSize = 15f
                setTextColor(uiColor(R.color.ui_ink))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            support.addView(label, matchWrap())
            text(support, address)
            support.addView(button("Копировать адрес") {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText(currency, address))
                toast("Адрес скопирован")
            }, matchWrap())
        }
        val pageScrolls = linkedMapOf<String, ScrollView>()
        pages.forEach { (name, page) ->
            val pageScroll = ScrollView(this).apply {
                isFillViewport = true
                overScrollMode = View.OVER_SCROLL_NEVER
                visibility = View.GONE
                if (name == "Главная") {
                    val layeredHome = FrameLayout(this@MainActivity)
                    layeredHome.addView(ImageView(this@MainActivity).apply {
                        setImageResource(R.drawable.ic_brand_shield)
                        setColorFilter(uiColor(R.color.ui_ink))
                        alpha = 0.055f
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, FrameLayout.LayoutParams(dp(176), dp(176), Gravity.CENTER))
                    layeredHome.addView(page, FrameLayout.LayoutParams(-1, -2))
                    addView(layeredHome, FrameLayout.LayoutParams(-1, -2))
                } else addView(page)
            }
            pageScrolls[name] = pageScroll
            pageHost.addView(pageScroll, FrameLayout.LayoutParams(-1, -1))
        }
        fun showPage(name: String) {
            selectedPage = name
            saveSettingsButton.visibility = if (name == "Настройки") View.VISIBLE else View.GONE
            pageScrolls.forEach { (pageName, pageScroll) ->
                pageScroll.visibility = if (pageName == name) View.VISIBLE else View.GONE
            }
            for (index in 0 until navigation.childCount) {
                val view = navigation.getChildAt(index)
                if (view is Button) {
                    val selected = view.tag == name
                    view.isSelected = selected
                    view.backgroundTintList = android.content.res.ColorStateList.valueOf(
                        if (selected) uiColor(R.color.ui_primary) else uiColor(R.color.ui_navigation))
                    val foreground = if (selected) android.graphics.Color.WHITE else uiColor(R.color.ui_muted)
                    view.setTextColor(foreground)
                    view.compoundDrawables.getOrNull(1)?.setTint(foreground)
                }
            }
        }
        val navigationLabels = mapOf("Главная" to "Главная", "Настройки" to "Настройки", "Журнал" to "Журнал", "О приложении" to "Ещё")
        pages.keys.forEach { name ->
            navigation.addView(button(navigationLabels[name] ?: name) { showPage(name) }.apply {
                tag = name
                textSize = 11f
                minWidth = 0
                minimumWidth = 0
                minHeight = dp(48)
                minimumHeight = dp(48)
                elevation = 0f
                stateListAnimator = null
                setPadding(dp(2), dp(4), dp(2), dp(4))
                val iconId = when (name) {
                    "Главная" -> R.drawable.ic_nav_home
                    "Настройки" -> R.drawable.ic_nav_settings
                    "Журнал" -> R.drawable.ic_nav_log
                    else -> R.drawable.ic_nav_more
                }
                val icon = ContextCompat.getDrawable(this@MainActivity, iconId)?.mutate()
                icon?.setTint(if (name == "Настройки") uiColor(R.color.ui_primary) else uiColor(R.color.ui_muted))
                icon?.setBounds(0, 0, dp(18), dp(18))
                setCompoundDrawables(null, icon, null, null)
                compoundDrawablePadding = dp(1)
            },
                LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(2), 0, dp(2), 0) })
        }
        showPage(selectedPage.takeIf(pages::containsKey) ?: "Главная")
        root.addView(navigation, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(6)
            bottomMargin = dp(8)
        })
        return root
    }

    private fun chooseAppearanceOption(title: String, key: String, options: List<String>, selected: Int) {
        showAppearanceChoices(title, options, selected) { index ->
            if (index != selected) {
                prefs.edit().putInt(key, index).apply()
                recreatingAppearance = true
                recreate()
            }
        }
    }

    private fun chooseAppearance() {
        val options = Appearance.entries
        showAppearanceChoices("Тема приложения", options.map { it.label }, appearance.ordinal) { index ->
            val next = options[index]
            if (next != appearance) {
                prefs.edit().putString("appearance", next.name).apply()
                recreatingAppearance = true
                recreate()
            }
        }
    }

    private fun showAppearanceChoices(title: String, options: List<String>, selected: Int, select: (Int) -> Unit) {
        val scroll = ScrollView(this)
        val group = android.widget.RadioGroup(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(5), dp(18), dp(6))
        }
        scroll.addView(group)
        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(scroll)
            .setNegativeButton("Отмена", null)
            .create()
        options.forEachIndexed { index, label ->
            group.addView(android.widget.RadioButton(this).apply {
                id = View.generateViewId()
                text = label
                textSize = 16f
                minHeight = dp(48)
                setTextColor(uiColor(R.color.ui_ink))
                buttonTintList = android.content.res.ColorStateList.valueOf(uiColor(R.color.ui_accent_ink))
                if (index == selected) isChecked = true
                setOnClickListener { dialog.dismiss(); select(index) }
            }, LinearLayout.LayoutParams(-1, -2))
        }
        showStyledDialog(dialog)
    }

    private fun showReleaseNotice(version: String) {
        val dialog = AlertDialog.Builder(this)
            .setTitle("Приложение обновилось")
            .setMessage("В TGWSP v$version появились изменения.")
            .setNegativeButton("Пропустить", null)
            .setPositiveButton("Посмотреть") { _, _ -> showReleaseNotes() }
            .create()
        dialog.setOnDismissListener { prefs.edit().putString("release_notice_seen", version).apply() }
        showStyledDialog(dialog)
    }

    private fun showStyledDialog(dialog: AlertDialog) {
        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.GradientDrawable().apply {
            setColor(uiColor(R.color.ui_status))
            cornerRadius = dp(22).toFloat()
        })
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(uiColor(R.color.ui_accent_ink))
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(uiColor(R.color.ui_accent_ink))
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(uiColor(R.color.ui_accent_ink))
        dialog.findViewById<TextView>(android.R.id.message)?.setTextColor(uiColor(R.color.ui_ink))
    }

    private fun showReleaseNotes() {
        val history = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), 0, dp(20), dp(12))
        }
        heading(content, "v18.3")
        text(content, "Исправлено отключение по таймеру. Добавлен автоматический перезапуск по таймеру.")
        heading(content, "v18.2")
        text(content, "Новый редактор адреса обновлений, список прошлых релизов и создание GitHub Issue с фрагментом журнала.")
        heading(content, "v18.1")
        text(content, "Щит в приложении и иконка на главном экране меняют цвета вместе с темой и палитрой.")
        heading(content, "v18")
        text(content, "Долгое нажатие на плитку открывает TGWSP. В уведомлениях и на плитке теперь щит с мечом.")
        text(content, "Новая иконка: щит с мечом. Компактное окно обновления и оформление выбора темы, палитры и размера текста.")
        heading(content, "v17.9")
        text(content, "Уведомление об обновлении показывает название версии приложения.")
        heading(content, "v17.8")
        text(content, "Добавлен прогресс скачивания APK и отдельный статус проверки файла.")
        heading(content, "v17.7")
        text(content, "Восемь палитр для всего интерфейса и отступы между кнопками оформления.")
        heading(content, "v17.6")
        text(content, "Новые значки вкладок, выбор акцента и размера текста. Убрана частая проверка готовности уже запущенного прокси.")
        heading(content, "v17.5")
        text(content, "Добавлен выбор темы, включая AMOLED, и полупрозрачная эмблема на главной.")
        heading(content, "v17.4")
        text(content, "Журнал отправляется файлом без настройки почты. Добавлены значки валют и резервный канал обновлений.")
        heading(content, "v17.3")
        text(content, "Добавлены отступы между действиями в журнале.")
        heading(content, "v17.2")
        text(content, "Меньше фоновых обновлений интерфейса, журнала и уведомления прокси.")
        heading(content, "v17.1")
        text(content, "Обновлены главная, настройки, журнал и раздел «Ещё». Версии приложения и ядра показаны отдельно.")
        heading(content, "v17")
        text(content, "Таймер по умолчанию — 3 часа. Добавлены уведомления о доступных обновлениях, история версий и адреса поддержки.")
        heading(content, "v16")
        text(content, "Исправлены отступы экрана. Добавлены плитка TGWSP и окно изменений.")
        heading(content, "v15")
        text(content, "Обновлён интерфейс и ускорено переключение вкладок.")
        history.addView(content)
        val dialog = AlertDialog.Builder(this)
            .setTitle("Что нового")
            .setView(history)
            .setPositiveButton("Закрыть", null)
            .create()
        showStyledDialog(dialog)
    }

    private fun notifyUpdate(id: Int, version: String, title: String, versionKey: String = version) {
        val key = "notified_update_$id"
        if (prefs.getString(key, null) == versionKey) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val manager = getSystemService(android.app.NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return
        val channel = "tgwsp_updates"
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(android.app.NotificationChannel(
                channel, "Обновления TGWSP", android.app.NotificationManager.IMPORTANCE_DEFAULT
            ))
            if (manager.getNotificationChannel(channel)?.importance == android.app.NotificationManager.IMPORTANCE_NONE) return
        }
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val open = PendingIntent.getActivity(this, id, intent, PendingIntent.FLAG_IMMUTABLE)
        manager.notify(id, androidx.core.app.NotificationCompat.Builder(this, channel)
            .setSmallIcon(R.drawable.ic_proxy_tile)
            .setContentTitle(title)
            .setContentText("Версия $version · откройте TGWSP для проверки")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build())
        prefs.edit().putString(key, versionKey).apply()
    }

    private fun sourceVersion() = UpstreamUpdater.currentVersion(this)

    private fun pageTitle(parent: LinearLayout, label: String) {
        parent.addView(TextView(this).apply {
            text = label
            textSize = 28f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(uiColor(R.color.ui_ink))
            setPadding(dp(4), dp(12), dp(4), dp(10))
            androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
        }, matchWrap())
    }

    private fun heading(parent: LinearLayout, text: String) {
        parent.addView(TextView(this).apply {
            this.text = text
            tag = "section:$text"
            textSize = 15f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(uiColor(R.color.ui_heading))
            setPadding(dp(2), dp(20), 0, dp(8))
        })
    }

    private fun card(parent: LinearLayout): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(2), dp(2), dp(2), dp(12))
        parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    }

    private fun text(parent: LinearLayout, value: String) {
        parent.addView(TextView(this).apply {
            text = value
            textSize = 14f
            setTextColor(uiColor(R.color.ui_muted))
            setPadding(dp(7), dp(6), dp(7), dp(7))
        }, matchWrap())
    }

    private fun field(parent: LinearLayout, label: String, initial: String, key: String): EditText {
        parent.addView(TextView(this).apply {
            text = label
            textSize = 13f
            setTextColor(uiColor(R.color.ui_muted))
            setPadding(dp(2), dp(3), dp(2), dp(2))
        })
        val edit = EditText(this).apply {
            minHeight = dp(48)
            setSingleLine(true)
            hint = initial
            setText(Prefs.string(this@MainActivity, key, initial))
            textSize = 15f
            setTextColor(uiColor(R.color.ui_ink))
            setHintTextColor(uiColor(R.color.ui_placeholder))
            setPadding(dp(10), dp(6), dp(10), dp(6))
            inputType = when (key) {
                "port", "pool", "buffer_kb", "auto_stop_hours" -> android.text.InputType.TYPE_CLASS_NUMBER
                "log_max_mb" -> android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                else -> android.text.InputType.TYPE_CLASS_TEXT
            }
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(uiColor(R.color.ui_field))
                setStroke(dp(1), uiColor(R.color.ui_outline))
                cornerRadius = dp(13).toFloat()
            }
        }
        parent.addView(edit, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        edit.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        edit.setOnEditorActionListener { _, action, _ ->
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_DONE) false
            else {
                dismissEditor(edit)
                true
            }
        }
        edit.tag = key
        return edit
    }

    private fun check(parent: LinearLayout, label: String, default: Boolean, key: String): CheckBox =
        CheckBox(this).apply {
            minHeight = dp(48)
            text = label
            isChecked = Prefs.boolean(this@MainActivity, key, default)
            tag = key
            setTextColor(uiColor(R.color.ui_control_ink))
            buttonTintList = android.content.res.ColorStateList.valueOf(uiColor(R.color.ui_primary))
            parent.addView(this)
        }

    private fun homeButton(label: String, fill: Int, action: () -> Unit) =
        button(label, action).apply {
            textSize = 16f
            minHeight = dp(52)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = homeButtonBackground(fill)
        }

    private fun homeButtonBackground(fill: Int) = android.graphics.drawable.GradientDrawable().apply {
        setColor(uiColor(fill))
        cornerRadius = dp(18).toFloat()
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setTextColor(uiColor(R.color.ui_accent_ink))
        textSize = 14f
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(uiColor(R.color.ui_secondary))
            setStroke(dp(1), uiColor(R.color.ui_outline))
            cornerRadius = dp(15).toFloat()
        }
        setOnClickListener { action() }
        minHeight = dp(52)
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), dp(4), dp(3), dp(4)) }
    }

    private fun row(parent: LinearLayout, vararg views: View) {
        parent.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            views.forEach { addView(it) }
        }, matchWrap())
    }

    private fun matchWrap() = LinearLayout.LayoutParams(-1, -2)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun loadSettings() { }

    private fun showPreviousCrashIfAny() {
        val reportFile = java.io.File(filesDir, ProxyApplication.CRASH_REPORT)
        if (!reportFile.isFile) return
        val report = runCatching { reportFile.readText().take(12000) }.getOrDefault("Не удалось прочитать crash-report.")
        AlertDialog.Builder(this)
            .setTitle("Сохранён отчёт о вылете")
            .setMessage("Скопируй этот текст и пришли мне — по нему можно определить причину.\n\n$report")
            .setPositiveButton("Скопировать") { _, _ ->
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("TG WS Proxy crash report", report))
                reportFile.delete()
                toast("Отчёт скопирован")
            }
            .setNegativeButton("Позже", null)
            .setNeutralButton("Удалить") { _, _ -> reportFile.delete() }
            .show()
    }

    private fun checkUpstreamUpdate() {
        if (!::updateInfo.isInitialized || !::checkUpdateButton.isInitialized) return
        updateInfo.text = "Текущая версия ядра: ${sourceVersion()}\nПроверяю официальный GitHub Flowseal…"
        updateButton.visibility = View.GONE
        pendingRelease = null
        checkUpdateButton.isEnabled = false
        Thread {
            val result = runCatching { UpstreamUpdater.latestRelease() }
            runOnUiThread {
                checkUpdateButton.isEnabled = true
                result.onSuccess { release ->
                    val current = sourceVersion()
                    pendingRelease = if (UpstreamUpdater.isNewer(release.tag, current)) release else null
                    pendingRelease?.let { notifyUpdate(1701, it.tag, "Доступно обновление ядра Flowseal") }
                    val notes = release.notes.take(1000).ifBlank { "Автор не добавил описание." }
                    updateInfo.text = if (pendingRelease != null) {
                        "Доступно обновление исходного ядра ${release.tag} (сейчас $current).\n\n$notes\n\nБудут скачаны только файлы ядра из архива официального релиза. После загрузки потребуется перезапустить приложение."
                    } else {
                        "Установлено ядро $current. Последний стабильный релиз автора: ${release.tag}. Обновлений нет."
                    }
                    updateButton.text = "Скачать исходники ${release.tag}"
                    updateButton.visibility = if (pendingRelease != null) View.VISIBLE else View.GONE
                }.onFailure { error ->
                    updateInfo.text = "Не удалось проверить GitHub: ${error.message ?: "ошибка сети"}\nПроверьте подключение и нажмите «Проверить сейчас»."
                }
                if (appliedUpdateOnLaunch) {
                    updateInfo.append("\n\nОбновлённые исходники загружены и будут использоваться ядром после запуска прокси.")
                    appliedUpdateOnLaunch = false
                }
            }
        }.start()
    }

    private fun editApkManifest() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), 0)
        }
        val input = field(container, "URL файла latest.json", defaultApkManifest, apkManifestKey)
        input.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        input.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        val dialog = AlertDialog.Builder(this)
            .setTitle("Резервный канал Supabase")
            .setView(container)
            .setNegativeButton("Отмена", null)
            .setNeutralButton("По умолчанию", null)
            .setPositiveButton("Сохранить", null)
            .create()
        dialog.setOnShowListener {
            val save = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                input.setText(defaultApkManifest)
            }
            save.setOnClickListener {
                val address = input.text.toString().trim()
                val error = runCatching { ApkUpdater.validateManifestAddress(address) }.exceptionOrNull()
                if (error == null) {
                    prefs.edit().putString(apkManifestKey, address).apply()
                    dialog.dismiss()
                    checkApkUpdate()
                } else input.error = error.message
            }
            input.setOnEditorActionListener { _, action, _ ->
                if (action != android.view.inputmethod.EditorInfo.IME_ACTION_DONE) false
                else {
                    save.performClick()
                    true
                }
            }
        }
        showStyledDialog(dialog)
    }

    private fun showPreviousVersions() {
        val choices = arrayOf("v18.1", "v18", "Все релизы")
        val releases = "https://github.com/z3rxvoid/tgwsp-android/releases"
        val dialog = AlertDialog.Builder(this)
            .setTitle("Предыдущие версии")
            .setItems(choices) { _, index ->
                val address = if (index == choices.lastIndex) releases else "$releases/tag/${choices[index]}"
                val previous = AlertDialog.Builder(this)
                    .setTitle(choices[index])
                    .setMessage("Android обычно требует удалить текущую версию перед установкой более старой. При удалении стираются настройки и локальный ключ. В приватном GitHub нужен доступ к репозиторию.")
                    .setNegativeButton("Отмена", null)
                    .setPositiveButton("Открыть GitHub") { _, _ -> openUrl(address) }
                if (index != choices.lastIndex) {
                    val build = if (index == 0) 1801 else 1800
                    val apk = defaultApkManifest.substringBeforeLast('/') + "/TGWSProxy-Android-$build.apk"
                    previous.setNeutralButton("Скачать из Supabase") { _, _ -> openUrl(apk) }
                }
                showStyledDialog(previous.create())
            }
            .setNegativeButton("Отмена", null)
            .create()
        showStyledDialog(dialog)
    }

    private fun openLogIssue() {
        val dialog = AlertDialog.Builder(this)
            .setTitle("Создать отчёт на GitHub")
            .setMessage("В форму GitHub будет передан короткий фрагмент журнала с замаскированными адресами и ключами. Проверь текст перед публикацией.")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Открыть форму") { _, _ ->
                Thread {
                    val log = runCatching {
                        val file = java.io.File(filesDir, "tg-ws-proxy.log")
                        val tail = if (file.isFile) java.io.RandomAccessFile(file, "r").use {
                            val size = minOf(it.length(), 8192L).toInt()
                            it.seek(it.length() - size)
                            ByteArray(size).also(it::readFully).toString(Charsets.UTF_8)
                        } else Prefs.string(this, Prefs.LOGS, "")
                        sanitizeLog(tail)
                            .replace(Regex("(?i)https?://[^\\s]+"), "<URL>")
                            .replace(Regex("(?i)\\b(?:[a-f0-9]{0,4}:){2,}[a-f0-9:.]*"), "<IPv6>")
                            .replace(Regex("\\b(?:[0-9]{1,3}\\.){3}[0-9]{1,3}\\b"), "<IP>")
                            .replace(Regex("(?i)\\b[0-9a-f]{32,}\\b"), "<ключ>")
                            .replace(96.toChar(), 39.toChar())
                            .takeLast(650)
                    }.getOrElse { "Не удалось прочитать журнал." }
                    val version = packageManager.getPackageInfo(packageName, 0).versionName
                    val fence = 96.toChar().toString().repeat(3)
                    val url = Uri.parse("https://github.com/z3rxvoid/tgwsp-android/issues/new").buildUpon()
                        .appendQueryParameter("title", "Ошибка TGWSP v$version")
                        .appendQueryParameter("body", "Опиши, как повторить ошибку.\n\nTGWSP v$version · Android API ${Build.VERSION.SDK_INT}\n\n${fence}text\n$log\n$fence")
                        .build()
                    runOnUiThread { if (!isDestroyed) openUrl(url.toString()) }
                }.start()
            }
            .create()
        showStyledDialog(dialog)
    }

    private fun checkApkUpdate() {
        if (!::apkUpdateInfo.isInitialized || !::apkUpdateButton.isInitialized) return
        val address = Prefs.string(this, apkManifestKey, defaultApkManifest)
        apkUpdateInfo.text = "Проверяю новую версию приложения…"
        apkUpdateButton.visibility = View.GONE
        pendingApkRelease = null
        Thread {
            val result = runCatching {
                val installed = packageManager.getPackageInfo(packageName, 0)
                val installedCode = if (Build.VERSION.SDK_INT >= 28) installed.longVersionCode else installed.versionCode.toLong()
                val release = ApkUpdater.latestAvailableRelease(address, installedCode)
                Triple(release, installedCode, installed.versionName ?: "текущая")
            }
            runOnUiThread {
                result.onSuccess { (release, installedCode, installedName) ->
                    if (release.versionCode > installedCode) {
                        pendingApkRelease = release
                        notifyUpdate(
                            1702, "v${release.versionName.removePrefix("v")}",
                            "Доступно обновление TGWSP", release.versionCode.toString()
                        )
                        val source = if (release.fromGitHub) "GitHub" else "Supabase"
                        apkUpdateInfo.text = "Доступна TGWSP ${release.versionName} · $source (установлена версия $installedName).\n\n${release.notes.ifBlank { "Описание не добавлено." }}"
                        apkUpdateButton.text = "Скачать и установить ${release.versionName}"
                        apkUpdateButton.visibility = View.VISIBLE
                    } else if (release.versionCode == installedCode) {
                        apkUpdateInfo.text = "Установлена последняя APK-версия ${release.versionName}."
                    } else {
                        apkUpdateInfo.text = "Установленная версия $installedName новее опубликованной ${release.versionName}."
                    }
                }.onFailure { error ->
                    apkUpdateInfo.text = "Не удалось проверить обновления: ${error.message ?: error.javaClass.simpleName}"
                }
            }
        }.start()
    }

    private fun installApkUpdate() {
        val release = pendingApkRelease ?: return
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            toast("Разреши TGWSP устанавливать APK, затем нажми кнопку ещё раз.")
            runCatching {
                startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            }.onFailure { apkUpdateInfo.append("\nОткрой системную настройку «Установка неизвестных приложений» для TGWSP.") }
            return
        }
        apkUpdateButton.isEnabled = false
        apkUpdateButton.text = "Подключаюсь к серверу…"
        Thread {
            val result = runCatching {
                ApkUpdater.downloadAndVerify(this, release,
                    onProgress = { downloaded, expected ->
                        val progress = if (expected > 0) "${downloaded * 100 / expected}%"
                        else "${downloaded / (1024 * 1024)} МБ"
                        runOnUiThread { apkUpdateButton.text = "Скачиваю APK · $progress" }
                    },
                    onVerifying = {
                        runOnUiThread { apkUpdateButton.text = "Проверяю файл и подпись…" }
                    }
                )
            }
            runOnUiThread {
                apkUpdateButton.isEnabled = true
                result.onSuccess { apk ->
                    try {
                        val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", apk)
                        val installer = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "application/vnd.android.package-archive")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(installer)
                        apkUpdateInfo.append("\nПроверка пройдена. Подтверди установку в окне Android.")
                    } catch (error: Exception) {
                        apkUpdateInfo.append("\nНе удалось открыть установщик: ${error.message ?: error.javaClass.simpleName}")
                    }
                    apkUpdateButton.text = "Скачать и установить ${release.versionName}"
                }.onFailure { error ->
                    apkUpdateButton.text = "Повторить загрузку"
                    apkUpdateInfo.append("\nОбновление остановлено: ${error.message ?: error.javaClass.simpleName}")
                }
            }
        }.start()
    }

    private fun handleUpdateAction() {
        if (updateDownloaded) {
            restartToApplyUpdate()
            return
        }
        val release = pendingRelease ?: return
        updateButton.isEnabled = false
        updateButton.text = "Скачиваю и проверяю…"
        Thread {
            val result = runCatching { UpstreamUpdater.downloadAndInstall(this, release) }
            runOnUiThread {
                updateButton.isEnabled = true
                result.onSuccess { version ->
                    updateDownloaded = true
                    prefs.edit().putBoolean("upstream_restart_pending", true).apply()
                    updateInfo.text = "Исходники ядра $version скачаны по HTTPS из официального GitHub автора и проверены по тегу релиза.\n\nНажмите кнопку ниже, чтобы перезапустить приложение и загрузить обновлённый код."
                    updateButton.text = "Применить и перезапустить"
                }.onFailure { error ->
                    updateButton.text = "Повторить загрузку"
                    updateInfo.append("\n\nЗагрузка не удалась: ${error.message ?: "ошибка"}")
                }
            }
        }.start()
    }

    private fun restartToApplyUpdate() {
        val restartIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        val pending = PendingIntent.getActivity(
            this, 77, restartIntent,
            PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val alarm = getSystemService(ALARM_SERVICE) as AlarmManager
        alarm.set(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + 1800, pending)
        runCatching { startService(Intent(this, ProxyService::class.java).setAction(ProxyService.ACTION_STOP)) }
        finishAffinity()
        Handler(Looper.getMainLooper()).postDelayed({ Process.killProcess(Process.myPid()) }, 900)
    }

    private fun openLogsFile() {
        val file = java.io.File(filesDir, "tg-ws-proxy.log")
        if (!file.exists()) {
            toast("Журнал появится после первого запуска прокси.")
            return
        }
        val safeLog = runCatching {
            sanitizeLog(file.readText())
        }.getOrElse {
            toast("Не удалось прочитать журнал: ${it.message ?: "ошибка"}")
            return
        }
        val sharedDir = java.io.File(cacheDir, "shared-logs")
        if (!sharedDir.exists() && !sharedDir.mkdirs()) {
            toast("Не удалось подготовить файл журнала для отправки.")
            return
        }
        val sharedFile = java.io.File(sharedDir, "TGWSP-log.txt")
        runCatching { sharedFile.writeText(safeLog) }.onFailure {
            toast("Не удалось подготовить журнал: ${it.message ?: "ошибка"}")
            return
        }
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", sharedFile)
        val appVersion = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull() ?: "unknown"
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "TGWSP — журнал диагностики")
            putExtra(Intent.EXTRA_TEXT,
                "Здравствуйте!\n\nОтправляю журнал TGWSP для диагностики. " +
                    "Устройство: ${Build.MANUFACTURER} ${Build.MODEL}, Android API ${Build.VERSION.SDK_INT}.\n" +
                    "Версия приложения: $appVersion.\n\n" +
                    "MTProto-секрет удалён из приложенного файла.")
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = android.content.ClipData.newUri(contentResolver, "Журнал TGWSP", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(share, "Поделиться журналом"))
        } catch (_: android.content.ActivityNotFoundException) {
            toast("Нет приложения, которое может принять файл журнала.")
        }
    }

    private fun copyLogs() {
        if (!copyLogsButton.isEnabled) return
        copyLogsButton.isEnabled = false
        copyLogsButton.text = "Готовлю…"
        val file = java.io.File(filesDir, "tg-ws-proxy.log")
        Thread {
            val prepared = runCatching {
                val full = if (file.isFile) sanitizeLog(file.readText())
                else Prefs.string(this, Prefs.LOGS, "").ifBlank { "Журнал пока пуст." }
                val bytes = full.toByteArray(Charsets.UTF_8)
                val limit = 16 * 1024
                val start = (bytes.size - limit).coerceAtLeast(0)
                var safeStart = start
                while (safeStart < bytes.size && (bytes[safeStart].toInt() and 0xc0) == 0x80) safeStart++
                val excerpt = String(bytes, safeStart, bytes.size - safeStart, Charsets.UTF_8)
                Pair(if (bytes.size > limit) "Последние строки журнала (ограничено 16 КБ):\n\n$excerpt" else excerpt,
                    bytes.size > limit)
            }
            runOnUiThread {
                copyLogsButton.isEnabled = true
                copyLogsButton.text = "Копировать"
                prepared.onSuccess { (value, truncated) ->
                    val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    val copied = runCatching {
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Журнал TGWSP", value))
                    }
                    if (copied.isFailure) toast("Не удалось скопировать журнал. Используйте «Поделиться логом».")
                    else toast(if (truncated) "Скопирован фрагмент последних логов" else "Журнал скопирован")
                }.onFailure { error -> toast("Не удалось прочитать журнал: ${error.message ?: "ошибка"}") }
            }
        }.start()
    }

    private fun sanitizeLog(value: String): String = value
        .replace(Regex("(?i)tg://proxy\\?[^\\s]+"), "<ссылка подключения скрыта>")
        .replace(Regex("(?i)(\\bsecret\\s*[=:]\\s*)(?:dd|ee)?[0-9a-f]{32,}"), "$1<скрыт>")
        .replace(Regex("(?i)(\\bsecret\\s*[=:]\\s*)[^\\s,;]+"), "$1<скрыт>")

    private fun saveSettings(): Boolean {
        val p = port.text.toString().toIntOrNull()
        val poolValue = pool.text.toString().toIntOrNull()
        val bufferValue = bufferKb.text.toString().toIntOrNull()
        val key = secret.text.toString().trim().lowercase()
        if (p == null || p !in 1..65535) return invalid("Порт должен быть от 1 до 65535.")
        if (poolValue == null || poolValue !in 0..64) return invalid("Размер пула должен быть от 0 до 64.")
        if (bufferValue == null || bufferValue < 4) return invalid("Размер буфера должен быть не меньше 4 КБ.")
        if (!key.matches(Regex("[0-9a-f]{32}"))) return invalid("Секрет должен содержать ровно 32 hex-символа.")
        if (fakeTls.text.isNotBlank() && !validDomain(fakeTls.text.toString().trim())) return invalid("Проверьте Fake TLS домен.")
        if (customCfEnabled.isChecked && cfDomains.text.isNotBlank() && !validDomains(cfDomains.text.toString())) return invalid("Проверьте список доменов Cloudflare.")
        if (workerEnabled.isChecked && !validDomains(workerDomains.text.toString())) return invalid("Включён Cloudflare Worker, но список доменов пустой или содержит ошибку.")
        val logMax = logMaxMb.text.toString().toFloatOrNull()
        if (logMax == null || logMax !in 0.1f..100f) return invalid("Размер лога должен быть от 0,1 до 100 МБ.")
        val stopHours = autoStopHours.text.toString().toIntOrNull()
        if (autoStopEnabled.isChecked && (stopHours == null || stopHours !in 1..24)) return invalid("Автоотключение должно быть от 1 до 24 часов.")
        val values = listOf(port, secret, dc, pool, cfDomains, workerDomains, fakeTls, bufferKb, logMaxMb, autoStopHours)
        val edit = prefs.edit()
        values.forEach { field -> edit.putString(field.tag as String, field.text.toString().trim()) }
        listOf(cf, h2, disableSecure, customCfEnabled, workerEnabled, testDc, proxyProtocol, verbose, checkUpdatesOnStart, autoStopEnabled, autoRestartEnabled).forEach { edit.putBoolean(it.tag as String, it.isChecked) }
        edit.apply()
        return true
    }

    private fun saveOnly() { saveSettings() }
    private fun invalid(message: String): Boolean { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); return false }
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private fun newSecret(): String = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        .joinToString("") { "%02x".format(it) }

    private fun copySecret() {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("MTProto secret", secret.text.toString()))
        toast("Секрет скопирован")
    }

    private fun startProxy() {
        connectButton.text = "Запускаю…"
        connectButton.isEnabled = false
        status.text = "◌  Подключаю прокси…"
        status.setTextColor(uiColor(R.color.ui_accent_ink))
        statusPanel.background = android.graphics.drawable.GradientDrawable().apply {
            setColor(uiColor(R.color.ui_starting))
            cornerRadius = dp(18).toFloat()
        }
        val intent = Intent(this, ProxyService::class.java)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(this, intent) else startService(intent)
        toast("Запускаю локальный прокси…")
    }

    private fun runConnectivityTest(worker: Boolean) {
        if (!saveSettings()) return
        val domains = when {
            worker && workerEnabled.isChecked -> workerDomains.text.toString()
            worker -> ""
            customCfEnabled.isChecked -> cfDomains.text.toString()
            else -> ""
        }
        if (worker && domains.isBlank()) {
            toast("Включите Worker и укажите его домен.")
            return
        }
        val button = if (worker) workerTestButton else cfTestButton
        button.isEnabled = false
        button.text = "Проверяю…"
        Thread {
            val result = runCatching {
                if (!com.chaquo.python.Python.isStarted()) {
                    com.chaquo.python.Python.start(com.chaquo.python.android.AndroidPlatform(this))
                }
                com.chaquo.python.Python.getInstance().getModule("android_proxy")
                    .callAttr("connectivity_test", worker, domains,
                        !Prefs.boolean(this, "disable_secure", false)).toString()
            }
            runOnUiThread {
                button.isEnabled = true
                button.text = if (worker) "Тест Worker" else "Тест"
                val message = result.fold(
                    onSuccess = { formatConnectivityResult(it) },
                    onFailure = { "Не удалось выполнить проверку: ${it.message ?: it.javaClass.simpleName}" }
                )
                AlertDialog.Builder(this)
                    .setTitle(if (worker) "Проверка Cloudflare Worker" else "Проверка Cloudflare Proxy")
                    .setMessage(message)
                    .setPositiveButton("Закрыть", null)
                    .show()
            }
        }.start()
    }

    private fun formatConnectivityResult(raw: String): String = runCatching {
        val results = org.json.JSONArray(raw)
        buildString {
            for (i in 0 until results.length()) {
                val item = results.getJSONObject(i)
                val good = item.getJSONArray("ok")
                val failed = item.getJSONObject("failed")
                append(item.getString("domain")).append("\n")
                append("Доступно DC: ")
                append(if (good.length() == 0) "нет" else (0 until good.length()).joinToString(", ") { "DC${good.getInt(it)}" })
                append("\n")
                if (failed.length() > 0) {
                    append("Ошибки: ")
                    append(failed.keys().asSequence().joinToString("; ") { "DC$it: ${failed.getString(it)}" })
                    append("\n")
                }
                append("\n")
            }
            if (isBlank()) append("Тест не вернул результатов.")
        }
    }.getOrElse { "Не удалось разобрать ответ теста: $raw" }

    private fun stopProxy() {
        connectButton.text = "Останавливаю…"
        connectButton.isEnabled = false
        status.text = "◌  Останавливаю прокси…"
        startService(Intent(this, ProxyService::class.java).setAction(ProxyService.ACTION_STOP))
    }

    private fun openTelegram() {
        if (!Prefs.boolean(this, Prefs.RUNNING, false)) {
            toast("Сначала дождитесь, пока прокси включится.")
            return
        }
        val linkPort = Prefs.int(this, "active_port", Prefs.int(this, "port", 1443))
        val key = Prefs.string(this, "active_secret", secret.text.toString()).trim().lowercase()
        val domain = Prefs.string(this, "active_fake_tls", fakeTls.text.toString()).trim()
        val telegramSecret = if (domain.isBlank()) "dd$key" else "ee$key" + domain.toByteArray().joinToString("") { "%02x".format(it) }
        val fingerprint = java.security.MessageDigest.getInstance("SHA-256")
            .digest("127.0.0.1|$linkPort|$telegramSecret".toByteArray())
            .joinToString("") { "%02x".format(it) }
        val openLink = {
            val link = Uri.Builder().scheme("tg").authority("proxy")
                .appendQueryParameter("server", "127.0.0.1")
                .appendQueryParameter("port", linkPort.toString())
                .appendQueryParameter("secret", telegramSecret).build()
            try {
                startActivity(Intent(Intent.ACTION_VIEW, link))
                prefs.edit().putString("last_telegram_link_fingerprint", fingerprint).apply()
            } catch (_: Exception) {
                toast("Установите Telegram или добавьте прокси вручную: 127.0.0.1:$linkPort")
            }
        }
        if (Prefs.string(this, "last_telegram_link_fingerprint", "") == fingerprint) {
            val dialog = AlertDialog.Builder(this)
                .setTitle("Этот адрес уже передавался в Telegram")
                .setMessage("Этот прокси уже добавляли. Откройте существующую запись в Telegram. Повторная передача обычно не нужна.")
                .setPositiveButton("Передать снова") { _, _ -> openLink() }
                .setNegativeButton("Отмена", null)
                .create()
            showStyledDialog(dialog)
        } else {
            openLink()
        }
    }

    private fun autoStopCountdown(): String {
        if (!Prefs.boolean(this, "auto_stop_enabled", true)) return ""
        val deadline = prefs.getLong("auto_stop_deadline_elapsed", 0L)
        if (deadline <= 0L) return ""
        val minutes = ((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L) + 59_999L) / 60_000L
        return "До отключения: ${minutes / 60} ч ${minutes % 60} мин"
    }

    private fun tuneMobilePoolDefault() {
        if (Prefs.boolean(this, "mobile_pool_tuned_v1", false)) return
        val stored = prefs.all["pool"] as? String
        if (stored == null || stored == "4") {
            prefs.edit().putString("pool", "0").apply()
        }
        prefs.edit().putBoolean("mobile_pool_tuned_v1", true).apply()
    }

    private fun openUrl(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        catch (_: Exception) { toast(url) }
    }

    private fun validDomain(value: String): Boolean = value.length <= 253 && value.matches(
        Regex("(?i)([a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,}")
    )

    private fun validDomains(value: String): Boolean {
        val domains = value.split(',', ';', ' ', '\n', '\t').map { it.trim() }.filter { it.isNotEmpty() }
        return domains.isNotEmpty() && domains.all(::validDomain)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 31)
        }
    }
}
