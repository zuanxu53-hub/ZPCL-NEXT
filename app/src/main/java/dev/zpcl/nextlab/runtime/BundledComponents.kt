/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * APK 内置、首次运行需释放到应用私有目录的游戏运行组件。
 *
 * 原则：
 *  - 只解压 APK assets 中已有的文件，不在首启偷偷联网下载；
 *  - 每个文件按 SHA-256 校验，先写 .part 临时文件，再原子替换；
 *  - LWJGL 3.4 体积较大且只有 Minecraft 26.3 SDL 路径会用到，首启不强制解压。
 */
package dev.zpcl.nextlab

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest

internal data class BundledComponent(
    val id: String,
    val title: String,
    val description: String,
    val target: File,
    val assets: List<AssetFile>,
    val revision: String,
    val optional: Boolean = false,
) {
    data class AssetFile(val assetPath: String, val relativePath: String, val sha256: String)
}

internal object BundledComponents {
    private const val PREFS = "bundled_components_v1"
    private const val LOADER_REVISION = "pcl2-components-v5"
    internal const val LWJGL34_REVISION = "lwjgl-3.4.3/sdl-3.4.14/shaderc-spirv-55api-2/spvc-6c09849/forge-module-merge-2/gl-slots-1/glfw34-1/mg-uniform-1"

    internal const val LEGACY_LWJGL_SHA256 = "7c7f240fd42eefc08eda3c336b082a844b6de0e66afb22356c2d1918a4e352b9"

    private val coreFiles = listOf(
        BundledComponent.AssetFile("lwjgl3/lwjgl-glfw-classes.jar", "lwjgl3/lwjgl-glfw-classes.jar",
            LEGACY_LWJGL_SHA256),
        BundledComponent.AssetFile("authlib/authlib-injector.jar", "authlib/authlib-injector.jar",
            "9c7f4343e6c82034958ffb48c14a2cb0c85928be7283103ce17da00c6d5a7b10"),
    )
    private val jnaFiles = listOf(
        BundledComponent.AssetFile("jna/5.19.1-mojang/arm64-v8a/libjnidispatch.so", "libjnidispatch.so",
            "abc26e994517bcaa3309acdb0a27373864086c7569c89d3087b8626fada9ef06"),
    )

    internal val lwjgl34Files = listOf(
        BundledComponent.AssetFile("lwjgl34/lwjgl-glfw34.jar", "lwjgl-glfw34.jar",
            "241dc08998cd470bf706dcf9724a713951783462d8a0591082f959cd31f928cb"),
        BundledComponent.AssetFile("lwjgl34/liblwjgl.so", "liblwjgl.so", "c4d8ab181272a76ea59140d1e69351b394820d50ab94b688ec61e3bc4f3428d6"),
        BundledComponent.AssetFile("lwjgl34/liblwjgl_opengl.so", "liblwjgl_opengl.so", "da2399777d06df5ed8ca3e812cc65a1793435b6fc7666f1bb45eb12ddf6870ce"),
        BundledComponent.AssetFile("lwjgl34/liblwjgl_stb.so", "liblwjgl_stb.so", "d8ca6e0cfe8930648a52a94a9e735c72812b120fe53d3d0ab8a5f5489039e246"),
        BundledComponent.AssetFile("lwjgl34/libfreetype.so", "libfreetype.so", "bdf52651fcb36254b468805160607a6c1a93cc3c0a5847018ac8e8c0908b1dc9"),
        BundledComponent.AssetFile("lwjgl34/libSDL3.so", "libSDL3.so", "5f259bb02a68f4a70b15760c327e2c3e64a6f031b3a594277962462e42d16890"),
        BundledComponent.AssetFile("lwjgl34/libshaderc.so", "libshaderc.so", "91a0296e0878bdc9e90d2bfdf728bbc1d576d6554104321a0c6dc91d8cdb0a5d"),
        BundledComponent.AssetFile("lwjgl34/libspirv-cross.so", "libspirv-cross.so", "9635b101e4690947c27407d290ef97133a1a4c38b85f3e11bfa69a13cdea02ef"),
        BundledComponent.AssetFile("lwjgl34/lwjgl-library-overlay.jar", "lwjgl-library-overlay.jar", "e9ca8e276f53be61cb9b7290482df41b86a3ba3c1a1949883cbfac5c1964f61d"),
    )

    internal fun coreAssetsForTest(): List<BundledComponent.AssetFile> = coreFiles
    internal fun jnaAssetForTest(): BundledComponent.AssetFile = jnaFiles.single()

    fun components(context: Context): List<BundledComponent> = listOf(
        BundledComponent(
            id = "minecraft-core",
            title = "游戏启动组件",
            description = "LWJGL 3 游戏类库 + authlib-injector（第三方账号 / 皮肤支持）",
            target = context.noBackupFilesDir,
            assets = coreFiles,
            revision = LOADER_REVISION,
        ),
        BundledComponent(
            id = "jna-5.19.1-mojang",
            title = "JNA 5.19.1 Android native",
            description = "与 Minecraft 26.4 的 JNA JAR 匹配",
            target = JnaRuntime.dir(context),
            assets = jnaFiles.map { it.copy(relativePath = it.assetPath.substringAfterLast('/')) },
            revision = JnaRuntime.revision,
        ),
        BundledComponent(
            id = "lwjgl34",
            title = "LWJGL 3.4.3 + SDL3",
            description = "用于 LWJGL 3.4 游戏版本，包含 GLFW 和 SDL3 支持，首次启动时自动解压。",
            target = Lwjgl34.dir(context),
            assets = lwjgl34Files,
            revision = Lwjgl34.revision,
            optional = false,
        ),
    )

    internal fun componentsForTest(): List<String> = listOf("Java 8/17/21/25", "LWJGL 3 / authlib-injector", "JNA 5.19.1 / Minecraft 26.4", "Minecraft 26.3 / SDL3")

    fun component(context: Context, id: String): BundledComponent =
        components(context).firstOrNull { it.id == id } ?: error("未知的内置组件：$id")

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun marker(component: BundledComponent) = if (component.id == "lwjgl34" || component.id == "jna-5.19.1-mojang") {
        File(component.target, "revision")
    } else File(component.target, ".${component.id}-ready")

    internal fun isReady(context: Context, component: BundledComponent): Boolean {
        if (component.id == "lwjgl34") return Lwjgl34.isReady(context)
        if (component.id == "jna-5.19.1-mojang") return JnaRuntime.isReady(context)
        val mark = marker(component)
        if (!mark.isFile || runCatching { mark.readText().trim() }.getOrNull() != component.revision) return false
        return component.assets.all { asset ->
            val file = File(component.target, asset.relativePath)
            file.isFile && runCatching { sha256(file) == asset.sha256 }.getOrDefault(false)
        }
    }

    fun pending(context: Context, includeOptional: Boolean = false): List<BundledComponent> =
        components(context).filter { (includeOptional || !it.optional) && !isReady(context, it) }

    /** 在后台线程重新校验必需组件；文件损坏、被删除或版本更新时都会重新引导修复。 */
    fun firstRunPending(context: Context): Boolean = pending(context).isNotEmpty()

    fun markFirstRunDone(context: Context) {
        val editor = prefs(context).edit().putBoolean("first_run_done", true)
        components(context).filterNot { it.optional }.forEach {
            editor.putString("done_revision_${it.id}", it.revision)
        }
        editor.apply()
    }

    /** 工作线程中运行。失败不写 ready 标记，下次打开可安全重试。 */
    fun install(context: Context, component: BundledComponent, onProgress: (Int, Int, String) -> Unit = { _, _, _ -> }) {
        if (isReady(context, component)) return
        if (!component.target.isDirectory && !component.target.mkdirs())
            throw IOException("无法创建组件目录：${component.target.path}")
        val ready = marker(component)
        ready.delete()
        val total = component.assets.size
        for ((index, asset) in component.assets.withIndex()) {
            val target = File(component.target, asset.relativePath)
            val temp = File(target.parentFile, target.name + ".part")
            onProgress(index, total, asset.relativePath)
            installOne(target, asset.sha256, asset.relativePath) {
                context.assets.open(asset.assetPath)
            }
        }
        // 先写临时标记，全部文件通过校验后才提交 ready 状态。
        val tempMarker = File(component.target, ".${component.id}-ready.part")
        tempMarker.writeText(component.revision)
        if (!tempMarker.renameTo(ready)) {
            tempMarker.delete()
            throw IOException("无法写入组件完成标记")
        }
        prefs(context).edit().putString("${component.id}_revision", component.revision).apply()
    }

    internal fun installOne(target: File, expectedSha256: String, displayName: String, openAsset: () -> java.io.InputStream) {
        val parent = target.parentFile ?: throw IOException("组件目标路径无父目录：${target.path}")
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("无法创建目录：${parent.path}")
        val temp = File(parent, target.name + ".part")
        try {
            openAsset().use { input -> FileOutputStream(temp).use(input::copyTo) }
            if (sha256(temp) != expectedSha256) throw IOException("SHA-256 校验失败：$displayName")
            try {
                Files.move(temp.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), target.toPath(), REPLACE_EXISTING)
            }
            // Android 10+ 的 dlopen 只接受只读原生库。
            if (target.extension == "so" && !target.setReadOnly()) throw IOException("无法将 ${target.name} 设为只读")
        } catch (e: Exception) {
            temp.delete()
            throw e
        }
    }

    internal fun sha256(file: File): String = file.inputStream().use { input ->
        val md = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            md.update(buffer, 0, n)
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }
}
