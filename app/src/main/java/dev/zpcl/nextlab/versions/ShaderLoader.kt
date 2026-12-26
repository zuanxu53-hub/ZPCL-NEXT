package dev.zpcl.nextlab

import com.google.gson.JsonParser
import java.io.File
import java.util.zip.ZipFile

/** 只读版本声明和启用的模组元数据，不执行 JAR。 */
internal object ShaderLoader {
    private const val MAX_METADATA = 256 * 1024
    private val tomlId = Regex("""(?m)^\s*modId\s*=\s*["'](iris|oculus)["']\s*(?:#.*)?$""")
    private val table = Regex("""(?m)^\s*\[\[mods]]\s*(?:#.*)?$""")

    fun installed(root: File, info: InstalledInfo, mods: File): Boolean {
        if (info.loader == "OptiFine") return true
        val libraries = runCatching { GameLayout.resolve(root, info.id).libraries }.getOrNull().orEmpty()
        if (libraries.any { (coord, _) -> coord.key.equals("optifine:OptiFine", true) }) return true
        if (!info.moddable) return false
        return mods.listFiles().orEmpty().any { file ->
            file.isFile && !file.name.startsWith('.') && file.extension.equals("jar", true) &&
                runCatching { ZipFile(file).use { jar -> matches(jar, info.loader) } }.getOrDefault(false)
        }
    }

    private fun ZipFile.metadata(path: String): String? {
        val entry = getEntry(path) ?: return null
        if (entry.size !in 1L..MAX_METADATA.toLong()) return null
        val bytes = ByteArray(entry.size.toInt())
        getInputStream(entry).use { java.io.DataInputStream(it).readFully(bytes) }
        return bytes.toString(Charsets.UTF_8)
    }

    private fun matches(jar: ZipFile, loader: String?): Boolean {
        if (loader == "Fabric" || loader == "Quilt") {
            val fabric = jar.metadata("fabric.mod.json")
            if (fabric != null && JsonParser.parseString(fabric).asJsonObject.get("id")?.asString == "iris") return true
            val quilt = if (loader == "Quilt") jar.metadata("quilt.mod.json") else null
            return quilt != null && JsonParser.parseString(quilt).asJsonObject
                .getAsJsonObject("quilt_loader")?.get("id")?.asString == "iris"
        }
        if (loader !in listOf("Forge", "NeoForge", "Cleanroom")) return false
        if (jar.getEntry("optifine/OptiFineTweaker.class") != null ||
            jar.getEntry("optifine/OptiFineTransformationService.class") != null) return true
        return listOf("META-INF/neoforge.mods.toml", "META-INF/mods.toml").any { path ->
            val data = jar.metadata(path) ?: return@any false
            // 依赖表中的 modId 仅表示依赖，不代表安装了该加载器。
            table.split(data).drop(1).any { section ->
                tomlId.containsMatchIn(section.lineSequence().takeWhile { !it.trimStart().startsWith('[') }.joinToString("\n"))
            }
        }
    }
}
