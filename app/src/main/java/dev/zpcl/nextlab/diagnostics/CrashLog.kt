/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 启动器界面进程的崩溃记录：未捕获异常时把调用栈写进私有目录，下次打开启动器时弹窗展示并可复制。
 */
package dev.zpcl.nextlab

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object CrashLog {
    private const val NAME = "launcher-crash.txt"
    @Volatile private var installed = false

    private fun file(context: Context) = File(context.noBackupFilesDir, NAME)

    fun install(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { file(app).writeText(describe(app, thread, error)) }
            previous?.uncaughtException(thread, error)
        }
    }

    /** 读取并删除上次的崩溃记录；没有则返回 null。 */
    fun take(context: Context): String? {
        val f = file(context)
        if (!f.isFile) return null
        val text = runCatching { f.readText().take(16000) }.getOrNull()
        f.delete()
        return text?.takeIf { it.isNotBlank() }
    }

    internal fun describe(context: Context, thread: Thread, error: Throwable): String {
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        val version = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "?"
        return buildString {
            appendLine("ZPCL Next Lab $version · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date()) + " · 线程 " + thread.name)
            appendLine()
            append(trace)
        }
    }
}
