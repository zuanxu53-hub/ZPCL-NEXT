package dev.zpcl.nextlab

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Android JNA native component matching Minecraft's 5.19.1-mojang JAR (native reports 7.0.4). */
internal object JnaRuntime {
    const val VERSION = "5.19.1-mojang"
    // Both Minecraft JNA jars declare com.sun.jna.Version.VERSION_NATIVE = 7.0.4.
    fun supports(version: String?) = version == VERSION || version == "5.17.0"
    private const val ASSET = "jna/5.19.1-mojang/arm64-v8a/libjnidispatch.so"
    private const val FILE = "libjnidispatch.so"
    internal const val SHA256 = "abc26e994517bcaa3309acdb0a27373864086c7569c89d3087b8626fada9ef06"
    internal const val revision = "jna-5.19.1-mojang-android-arm64-1"

    fun dir(context: Context): File = File(context.noBackupFilesDir, "jna/$VERSION")

    internal fun isReady(context: Context): Boolean {
        val dir = dir(context)
        val target = File(dir, FILE)
        val stamp = File(dir, "revision")
        return stamp.isFile && runCatching { stamp.readText().trim() == revision }.getOrDefault(false) &&
            target.isFile && runCatching { BundledComponents.sha256(target) == SHA256 }.getOrDefault(false)
    }

    fun install(context: Context): File {
        val dir = dir(context)
        val target = File(dir, FILE)
        val stamp = File(dir, "revision")
        if (isReady(context)) return dir
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("无法创建 JNA 目录：${dir.path}")
        val temp = File(dir, "$FILE.part")
        context.assets.open(ASSET).use { input -> FileOutputStream(temp).use(input::copyTo) }
        if (BundledComponents.sha256(temp) != SHA256) {
            temp.delete(); throw IOException("JNA Android native SHA-256 校验失败")
        }
        try {
            java.nio.file.Files.move(temp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            java.nio.file.Files.move(temp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
        if (!target.setReadOnly()) throw IOException("无法将 JNA native 设为只读")
        val stampPart = File(dir, "revision.part")
        stampPart.writeText("$revision\n")
        java.nio.file.Files.move(stampPart.toPath(), stamp.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        return dir
    }
}
