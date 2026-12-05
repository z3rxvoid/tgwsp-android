package org.flowseal.tgwsproxy

import android.app.Application
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

class ProxyApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val stack = StringWriter().also { writer -> error.printStackTrace(PrintWriter(writer)) }.toString()
                File(filesDir, CRASH_REPORT).writeText(
                    "App: $packageName\nDevice: ${Build.MANUFACTURER} ${Build.MODEL}\nAndroid API: ${Build.VERSION.SDK_INT}\nThread: ${thread.name}\n\n$stack",
                    Charsets.UTF_8
                )
            }
            previousHandler?.uncaughtException(thread, error)
        }
    }

    companion object {
        const val CRASH_REPORT = "last-crash.txt"
    }
}
