package org.flowseal.tgwsproxy

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.json.JSONObject

data class ApkRelease(
    val versionCode: Long,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val notes: String,
    val fromGitHub: Boolean = false
)

object ApkUpdater {
    const val GITHUB_REPOSITORY = "z3rxvoid/tgwsp-android"
    private const val GITHUB_APK = "TGWSProxy-Android.apk"
    private const val MAX_MANIFEST_BYTES = 64 * 1024
    // Supabase Free allows individual uploads up to 50 MB.
    private const val MAX_APK_BYTES = 49L * 1024 * 1024

    fun latestAvailableRelease(manifestAddress: String, installedCode: Long): ApkRelease {
        val github = runCatching { latestGitHubRelease() }
        val primary = github.getOrNull()
        if (primary != null && primary.versionCode > installedCode) return primary
        val fallback = runCatching { latestRelease(manifestAddress) }
        return fallback.getOrNull()?.takeIf { primary == null || it.versionCode > primary.versionCode }
            ?: primary ?: error(
                "GitHub: ${github.exceptionOrNull()?.message}\nSupabase: ${fallback.exceptionOrNull()?.message}"
            )
    }

    private fun latestGitHubRelease(): ApkRelease {
        val address = URL("https://api.github.com/repos/$GITHUB_REPOSITORY/releases/latest")
        val json = JSONObject(readHttps(address, MAX_MANIFEST_BYTES))
        val tag = json.getString("tag_name")
        val version = Regex("v([0-9]+)(?:\\.([0-9]+))?").matchEntire(tag)
            ?: error("Неизвестный формат тега GitHub: $tag.")
        val major = version.groupValues[1].toLong()
        val minor = version.groupValues[2].ifEmpty { "0" }.toLong()
        require(major >= 18 && minor in 0..99 && major <= 10000) { "GitHub-канал начинается с v18." }
        val assets = json.getJSONArray("assets")
        val asset = (0 until assets.length()).map { assets.getJSONObject(it) }
            .singleOrNull { it.optString("name") == GITHUB_APK && it.optString("state") == "uploaded" }
            ?: error("В релизе GitHub нет $GITHUB_APK.")
        val url = asset.getString("browser_download_url")
        validateGitHubApkAddress(url)
        require(URL(url).path == "/$GITHUB_REPOSITORY/releases/download/$tag/$GITHUB_APK")
        val hash = asset.optString("digest").removePrefix("sha256:").lowercase()
        require(hash.matches(Regex("[0-9a-f]{64}"))) { "GitHub не вернул SHA-256 файла." }
        return ApkRelease(major * 100 + minor, tag.removePrefix("v"), url, hash,
            json.optString("body").take(3000), fromGitHub = true)
    }

    fun latestRelease(manifestAddress: String): ApkRelease {
        val manifestUrl = validateManifestAddress(manifestAddress)
        val json = JSONObject(readHttps(manifestUrl, MAX_MANIFEST_BYTES))
        require(json.optString("packageName") == "org.flowseal.tgwsproxy") {
            "Манифест предназначен для другого приложения."
        }
        val versionCode = json.optLong("versionCode", -1L)
        require(versionCode > 0L) { "В latest.json неверный versionCode." }
        val versionName = json.optString("versionName").trim()
        require(versionName.isNotBlank() && versionName.length <= 80) { "В latest.json неверный versionName." }
        val apkAddress = json.optString("apkUrl")
        validateApkAddress(manifestUrl, apkAddress)
        val hash = json.optString("sha256").lowercase()
        require(hash.matches(Regex("[0-9a-f]{64}"))) { "В latest.json неверный SHA-256." }
        return ApkRelease(versionCode, versionName, apkAddress, hash, json.optString("notes").take(3000))
    }

    fun validateManifestAddress(value: String): URL {
        val url = URL(value.trim())
        require(url.protocol == "https") { "URL манифеста должен начинаться с https://." }
        require(url.host.endsWith(".supabase.co", ignoreCase = true)) {
            "Укажите публичный URL Supabase Storage."
        }
        require(url.path.startsWith("/storage/v1/object/public/")) {
            "Путь должен вести к файлу в публичном Supabase bucket."
        }
        require(url.path.endsWith("/latest.json", ignoreCase = true) && url.query == null && url.ref == null) {
            "Укажите прямой URL файла latest.json без дополнительных параметров."
        }
        require(url.userInfo == null && url.port in listOf(-1, 443)) { "В URL Supabase есть недопустимые параметры." }
        return url
    }

    fun downloadAndVerify(
        context: Context,
        release: ApkRelease,
        onProgress: (downloaded: Long, expected: Long) -> Unit,
        onVerifying: () -> Unit
    ): File {
        if (release.fromGitHub) validateGitHubApkAddress(release.apkUrl)
        else validateApkAddress(validateManifestAddress(Prefs.string(context, "supabase_manifest_url", "")), release.apkUrl)
        val directory = File(context.cacheDir, "apk-updates")
        check(directory.exists() || directory.mkdirs()) { "Не удалось создать временную папку обновления." }
        val partial = File.createTempFile("TGWSP-download-", ".apk", directory)
        val apk = File(directory, "TGWSP-update.apk")
        val connection = try {
            openApkConnection(URL(release.apkUrl), release.fromGitHub)
        } catch (error: Exception) {
            partial.delete()
            throw error
        }
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            val code = connection.responseCode
            require(code in 200..299) { "Источник обновления вернул HTTP $code при загрузке APK." }
            val expected = connection.contentLengthLong
            require(expected <= MAX_APK_BYTES) { "APK больше лимита 49 МБ." }
            onProgress(0L, expected)
            connection.inputStream.use { input ->
                partial.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    var lastProgress = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_APK_BYTES) { "Скачанный APK больше лимита 49 МБ." }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        if (total - lastProgress >= 512 * 1024) {
                            lastProgress = total
                            onProgress(total, expected)
                        }
                    }
                }
            }
            onVerifying()
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            require(actualHash.equals(release.sha256, ignoreCase = true)) {
                "SHA-256 APK не совпал с данными релиза. Файл не будет установлен."
            }
            inspectPackage(context, partial, release)
            if (apk.exists()) check(apk.delete()) { "Не удалось заменить временный APK." }
            check(partial.renameTo(apk)) { "Не удалось подготовить APK для установки." }
            return apk
        } catch (t: Throwable) {
            partial.delete()
            throw t
        } finally {
            connection.disconnect()
        }
    }

    private fun inspectPackage(context: Context, apk: File, release: ApkRelease) {
        val packageManager = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        }
        val candidate = packageManager.getPackageArchiveInfo(apk.absolutePath, flags)
            ?: error("Файл не распознан как Android APK.")
        require(candidate.packageName == context.packageName) { "Этот APK предназначен для другого приложения." }
        val candidateCode = candidate.longVersionCodeCompat()
        require(candidateCode == release.versionCode) { "Внутренний номер APK не совпадает с данными релиза." }
        val installed = packageManager.getPackageInfo(context.packageName, flags)
        require(candidateCode > installed.longVersionCodeCompat()) { "APK не новее установленной версии." }
        val installedCerts = certificateDigests(installed)
        val candidateCerts = certificateDigests(candidate)
        require(installedCerts.isNotEmpty() && candidateCerts.any(installedCerts::contains)) {
            "Подпись APK отличается от установленного приложения. Обновление отклонено."
        }
    }

    @Suppress("DEPRECATION")
    private fun PackageInfo.longVersionCodeCompat(): Long =
        if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun certificateDigests(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.apkContentsSigners
        } else {
            info.signatures
        } ?: return emptySet()
        return signatures.map { signature ->
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
                .joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    private fun validateGitHubApkAddress(value: String) {
        val url = URL(value)
        require(url.protocol == "https" && url.host == "github.com" &&
            url.port in listOf(-1, 443) && url.userInfo == null && url.query == null && url.ref == null &&
            url.path.startsWith("/$GITHUB_REPOSITORY/releases/download/") &&
            url.path.endsWith("/$GITHUB_APK")
        ) { "APK должен находиться в релизе $GITHUB_REPOSITORY." }
    }

    private fun openApkConnection(address: URL, fromGitHub: Boolean): HttpURLConnection {
        var url = address
        repeat(4) {
            val connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 60000
                instanceFollowRedirects = !fromGitHub
                setRequestProperty("User-Agent", "TGWSP-Android")
            }
            if (!fromGitHub) return connection
            try {
                if (connection.responseCode !in setOf(301, 302, 303, 307, 308)) return connection
                val next = URL(url, connection.getHeaderField("Location") ?: error("Нет адреса файла GitHub."))
                require(next.protocol == "https" && next.userInfo == null && next.port in listOf(-1, 443) &&
                    next.host in setOf("release-assets.githubusercontent.com", "objects.githubusercontent.com")
                ) { "GitHub перенаправил загрузку на неизвестный сервер." }
                url = next
            } catch (error: Exception) {
                connection.disconnect()
                throw error
            }
            connection.disconnect()
        }
        error("Слишком много перенаправлений GitHub.")
    }

    private fun validateApkAddress(manifestUrl: URL, value: String) {
        val url = URL(value)
        require(url.protocol == "https" && url.host.equals(manifestUrl.host, ignoreCase = true)) {
            "APK должен скачиваться по HTTPS из того же проекта Supabase."
        }
        require(url.path.startsWith("/storage/v1/object/public/") && url.path.endsWith(".apk", true)) {
            "Ссылка APK должна вести к .apk в публичном Storage bucket."
        }
        val manifestBucket = manifestUrl.path.split('/').getOrNull(5)
        val apkBucket = url.path.split('/').getOrNull(5)
        require(!manifestBucket.isNullOrBlank() && manifestBucket == apkBucket) {
            "Манифест и APK должны находиться в одном Supabase bucket."
        }
        require(url.userInfo == null && url.port in listOf(-1, 443)) { "В ссылке APK есть недопустимые параметры." }
    }

    private fun readHttps(address: URL, maxBytes: Int): String {
        val connection = (address.openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 20000
            instanceFollowRedirects = false
            requestMethod = "GET"
            setRequestProperty("User-Agent", "TGWSP-Android")
            setRequestProperty("Accept", "application/json")
        }
        try {
            require(connection.responseCode in 200..299) { "Сервер вернул HTTP ${connection.responseCode}." }
            require(connection.contentLengthLong <= maxBytes) { "Файл манифеста слишком большой." }
            connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= maxBytes) { "Файл манифеста слишком большой." }
                    output.write(buffer, 0, count)
                }
                return output.toString(Charsets.UTF_8.name())
            }
        } finally {
            connection.disconnect()
        }
    }
}
