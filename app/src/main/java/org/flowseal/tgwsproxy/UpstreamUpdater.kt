package org.flowseal.tgwsproxy

import android.content.Context
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.BufferedInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

data class UpstreamRelease(
    val tag: String,
    val name: String,
    val notes: String,
    val sourceUrl: String
)

object UpstreamUpdater {
    private const val API = "https://api.github.com/repos/Flowseal/tg-ws-proxy/releases/latest"
    private const val MAX_ARCHIVE_BYTES = 100L * 1024 * 1024
    private const val MAX_EXTRACTED_BYTES = 24L * 1024 * 1024
    private const val MAX_SOURCE_FILES = 200

    fun currentVersion(context: Context): String =
        Prefs.defaults(context).getString("upstream_version", "1.11.4") ?: "1.11.4"

    fun latestRelease(): UpstreamRelease {
        val json = JSONObject(readUrl(API, "application/vnd.github+json", 2 * 1024 * 1024))
        if (json.optBoolean("draft", true) || json.optBoolean("prerelease", true)) {
            error("GitHub не вернул стабильный релиз.")
        }
        val tag = json.getString("tag_name")
        require(versionParts(tag) != null) { "Неподдерживаемый формат версии: $tag" }
        val sourceUrl = json.getString("zipball_url")
        require(sourceUrl.startsWith("https://api.github.com/repos/Flowseal/tg-ws-proxy/")) {
            "GitHub вернул неожиданный адрес исходников."
        }
        return UpstreamRelease(
            tag = tag,
            name = json.optString("name", tag),
            notes = json.optString("body", "").take(6000),
            sourceUrl = sourceUrl
        )
    }

    fun isNewer(candidate: String, installed: String): Boolean {
        val left = versionParts(candidate) ?: return false
        val right = versionParts(installed) ?: return false
        for (i in 0 until maxOf(left.size, right.size)) {
            val a = left.getOrElse(i) { 0 }
            val b = right.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    fun downloadAndInstall(context: Context, release: UpstreamRelease): String {
        val archive = File(context.cacheDir, "tg-ws-proxy-${release.tag}.zip.tmp")
        val connection = (URL(release.sourceUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 45000
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("User-Agent", "TGWSProxy-Android")
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        try {
            val code = connection.responseCode
            require(code in 200..299) { "GitHub вернул HTTP $code при загрузке исходников." }
            val declaredLength = connection.contentLengthLong
            require(declaredLength <= MAX_ARCHIVE_BYTES) { "Архив исходников слишком большой." }
            connection.inputStream.use { input ->
                archive.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_ARCHIVE_BYTES) { "Архив исходников превысил допустимый размер." }
                        output.write(buffer, 0, count)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }

        val root = File(context.filesDir, "upstream")
        check(root.exists() || root.mkdirs()) { "Не удалось создать каталог обновления." }
        val stage = File(root, "candidate-${release.tag.removePrefix("v")}")
        deleteTree(stage)
        check(stage.mkdirs()) { "Не удалось создать временный каталог обновления." }
        var totalExpanded = 0L
        var fileCount = 0
        var versionText: String? = null

        try {
            ZipInputStream(BufferedInputStream(archive.inputStream())).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val normalized = entry.name.replace('\\', '/')
                    val segments = normalized.split('/')
                    if (segments.any { it == ".." || it.isEmpty() } || segments.size < 3 || segments[1] != "proxy") {
                        zip.closeEntry()
                        continue
                    }
                    val relative = segments.drop(2).joinToString("/")
                    if (entry.isDirectory || !relative.endsWith(".py") || relative.startsWith("/")) {
                        zip.closeEntry()
                        continue
                    }
                    fileCount++
                    require(fileCount <= MAX_SOURCE_FILES) { "В архиве слишком много файлов." }
                    val destination = File(File(stage, "proxy"), relative)
                    require(destination.canonicalPath.startsWith(File(stage, "proxy").canonicalPath + File.separator)) {
                        "Некорректный путь в архиве исходников."
                    }
                    check(destination.parentFile?.exists() == true || destination.parentFile?.mkdirs() == true) {
                        "Не удалось распаковать файлы ядра."
                    }
                    destination.outputStream().buffered().use { output ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            val count = zip.read(buffer)
                            if (count < 0) break
                            totalExpanded += count
                            require(totalExpanded <= MAX_EXTRACTED_BYTES) { "Распакованные исходники слишком велики." }
                            output.write(buffer, 0, count)
                        }
                    }
                    if (relative == "__init__.py") versionText = destination.readText()
                    zip.closeEntry()
                }
            }
            require(fileCount >= 10) { "В архиве не найдено ожидаемое Python-ядро." }
            val embeddedVersion = Regex("__version__\\s*=\\s*['\"]([^'\"]+)['\"]")
                .find(versionText.orEmpty())?.groupValues?.get(1)
            require(embeddedVersion != null && embeddedVersion == release.tag.removePrefix("v")) {
                "Версия исходников не совпадает с релизом ${release.tag}."
            }

            val active = File(root, "active")
            val previous = File(root, "previous")
            deleteTree(previous)
            if (active.exists()) check(active.renameTo(previous)) { "Не удалось сохранить предыдущие исходники." }
            if (!stage.renameTo(active)) {
                if (previous.exists()) previous.renameTo(active)
                error("Не удалось активировать загруженные исходники.")
            }
            deleteTree(previous)
            Prefs.defaults(context).edit().putString("upstream_version", embeddedVersion).apply()
            return embeddedVersion
        } catch (t: Throwable) {
            deleteTree(stage)
            throw t
        } finally {
            archive.delete()
        }
    }

    private fun readUrl(address: String, accept: String, maxBytes: Int): String {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 20000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "TGWSProxy-Android")
            setRequestProperty("Accept", accept)
        }
        try {
            val code = connection.responseCode
            require(code in 200..299) { "GitHub вернул HTTP $code при проверке обновлений." }
            connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= maxBytes) { "Ответ GitHub слишком большой." }
                    output.write(buffer, 0, count)
                }
                return String(output.toByteArray(), Charsets.UTF_8)
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun versionParts(version: String): List<Int>? {
        val normalized = version.removePrefix("v")
        if (!normalized.matches(Regex("\\d+(?:\\.\\d+){1,3}"))) return null
        return normalized.split('.').map { it.toIntOrNull() ?: return null }
    }

    private fun deleteTree(file: File) {
        if (file.isDirectory) file.listFiles()?.forEach(::deleteTree)
        file.delete()
    }
}
