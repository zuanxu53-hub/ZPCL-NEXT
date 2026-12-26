package dev.zpcl.nextlab

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Minecraft 26.3 的原生库：LWJGL 3.4.3（含 lwjgl-sdl 需要的 SDL3）。
 *
 * 这几个库与随包的 Pojav LWJGL 3.3 同名（liblwjgl.so、libfreetype.so），不能同时放进 jniLibs，
 * 所以解到应用私有目录，用 `-Dorg.lwjgl.librarypath` 指过去；LWJGL 会优先在自己的库路径里找。
 * 里面的 libSDL3.so 也由这里提供，PojavSdl 按绝对路径 dlopen，保证与客体 JVM 拿到同一份实例。
 *
 * 库的构建方式见 native/lwjgl34/build_lwjgl34.py、build_sdl3.py 与 build_spirv.py。
 */
internal object Lwjgl34 {
    /** 换库时必须改：否则用户机器上还是旧的那份。 */
    internal const val revision = BundledComponents.LWJGL34_REVISION

    /** libshaderc / libspirv-cross：26.3 的 OpenGL 后端先把 GLSL 编成 SPIR-V 再转回 GLSL，缺了在 Initializing game 崩。 */
    private val names = BundledComponents.lwjgl34Files.map { it.relativePath }

    const val SDL = "libSDL3.so"

    /** Private patched copy of the official LWJGL core module. */
    const val PATCHED_MODULE = "lwjgl-3.4.3.jar"
    fun dir(context: Context): File = File(context.noBackupFilesDir, "lwjgl34")

    /** 使用首启组件清单中的 SHA-256 完整校验。 */
    internal fun isReady(context: Context): Boolean {
        val dir = dir(context)
        val stamp = File(dir, "revision")
        return stamp.isFile && runCatching { stamp.readText().trim() }.getOrNull() == revision &&
            BundledComponents.lwjgl34Files.all { asset ->
                val file = File(dir, asset.relativePath)
                file.isFile && runCatching { BundledComponents.sha256(file) == asset.sha256 }.getOrDefault(false)
            }
    }

    /** 解压（或复用）到私有目录；返回目录，SDL3 的路径是 [SDL]。 */
    fun install(context: Context): File {
        val dir = dir(context)
        val stamp = File(dir, "revision")
        if (isReady(context)) return dir
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("无法创建 LWJGL 3.4 目录：${dir.path}")
        stamp.delete()
        for (asset in BundledComponents.lwjgl34Files) {
            val target = File(dir, asset.relativePath)
            BundledComponents.installOne(target, asset.sha256, asset.relativePath) {
                context.assets.open(asset.assetPath)
            }
        }
        stamp.writeText("$revision\n")
        return dir
    }
}
