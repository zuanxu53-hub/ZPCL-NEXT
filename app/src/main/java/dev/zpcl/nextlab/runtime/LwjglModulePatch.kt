package dev.zpcl.nextlab

import android.content.Context
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.jar.JarFile
import java.util.jar.JarOutputStream
import java.util.zip.ZipEntry

/** Builds a private derived LWJGL core module without modifying Minecraft's SHA-1 checked artifact. */
internal object LwjglModulePatch {
    private const val OVERLAY = "lwjgl34/lwjgl-library-overlay.jar"
    private const val MANIFEST = "META-INF/MANIFEST.MF"
    private const val SIGNATURE_SUFFIXES = ".SF .RSA .DSA .EC"
    private const val MARKER = "lwjgl-3.4.3-patched.sha256"

    fun install(context: Context, gameRoot: File, profile: VersionProfile, coreArtifact: RemoteFile): File? {
        if (!profile.usesSdl) return null
        val core = profile.lwjgl34Core ?: return null
        val source = File(gameRoot, coreArtifact.path).canonicalFile
        if (!source.isFile) throw IOException("缺少 LWJGL 核心库：${coreArtifact.path}")
        if (coreArtifact.size != null && source.length() != coreArtifact.size)
            throw IOException("LWJGL 核心库大小校验失败：${coreArtifact.path}")
        if (coreArtifact.sha1 == null || GameDownloader.sha1(source) != coreArtifact.sha1.lowercase())
            throw IOException("LWJGL 核心库 SHA-1 校验失败：${coreArtifact.path}")
        val overlay = File(context.noBackupFilesDir, OVERLAY).canonicalFile
        if (!overlay.isFile) throw IOException("缺少 LWJGL Library 补丁，请重新安装应用")
        val sourceHash = sha256(source)
        val patchHash = sha256(overlay)
        val revision = "${core.first.version}:$sourceHash:$patchHash"
        val outDir = File(context.noBackupFilesDir, "lwjgl-modules/${core.first.version}")
        val output = File(outDir, "lwjgl-${core.first.version}.jar")
        val marker = File(outDir, MARKER)
        if (output.isFile && marker.isFile && runCatching { marker.readText().trim() == revision }.getOrDefault(false)) {
            validateModule(output)
            return output
        }
        if (!outDir.isDirectory && !outDir.mkdirs()) throw IOException("无法创建 LWJGL 模块目录")
        val temp = File(outDir, output.name + ".part")
        try {
            merge(source, readOverlayClass(overlay), temp)
            validateModule(temp)
            FilesAtomic.replace(temp, output)
            marker.writeText("$revision\n")
            return output
        } catch (e: Exception) {
            temp.delete()
            throw e
        }
    }

    internal fun mergeOverlayForTest(source: File, overlay: File, target: File) =
        merge(source, readOverlayClass(overlay), target)

    internal fun validateModuleForTest(file: File) = validateModule(file)

    private fun merge(source: File, patchBytes: ByteArray, target: File) {
        var replaced = false
        JarFile(source, false).use { jar ->
            JarOutputStream(target.outputStream()).use { out ->
                val entries = jar.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val upper = entry.name.uppercase()
                    // Recompute invalidated JAR signatures after the class replacement.
                    if (upper.startsWith("META-INF/") && SIGNATURE_SUFFIXES.split(' ').any(upper::endsWith)) continue
                    if (entry.name.matches(Regex("META-INF/versions/[0-9]+/org/lwjgl/system/Library\\.class"))) {
                        // Keep one patched root class so every JVM version uses it, including Java 25.
                        continue
                    } else if (entry.name == "org/lwjgl/system/Library.class") {
                        if (!replaced) {
                            put(out, entry.name, patchBytes)
                            replaced = true
                        }
                    } else if (entry.name == MANIFEST) {
                        val manifest = jar.manifest ?: throw IOException("LWJGL JAR manifest is missing")
                        val clean = java.util.jar.Manifest()
                        clean.mainAttributes.putAll(manifest.mainAttributes)
                        // The patched filename no longer derives the original JPMS name. Preserve it explicitly
                        // in this private copy so Forge's ModuleFinder sees exactly org.lwjgl.
                        clean.mainAttributes.putValue("Automatic-Module-Name", "org.lwjgl")
                        val bytes = java.io.ByteArrayOutputStream().use { buffer -> clean.write(buffer); buffer.toByteArray() }
                        put(out, entry.name, bytes)
                    } else {
                        val bytes = jar.getInputStream(entry).use { it.readBytes() }
                        put(out, entry.name, bytes)
                    }
                }
                if (!replaced) put(out, "org/lwjgl/system/Library.class", patchBytes)
            }
        }
    }

    private fun put(out: JarOutputStream, name: String, bytes: ByteArray) {
        val entry = ZipEntry(name)
        entry.time = 0L
        out.putNextEntry(entry)
        out.write(bytes)
        out.closeEntry()
    }

    private fun readOverlayClass(overlay: File): ByteArray = JarFile(overlay, false).use { jar ->
        val libraryName = "org/lwjgl/system/Library.class"
        val matches = jar.entries().asSequence().filter { !it.isDirectory && it.name == libraryName }.toList()
        if (matches.size != 1) throw IOException("LWJGL Library 补丁必须且只能包含一个 Library.class")
        jar.getInputStream(matches.single()).use { it.readBytes() }
    }

    private fun validateModule(file: File) {
        JarFile(file, false).use { jar ->
            val libraryName = "org/lwjgl/system/Library.class"
            if (jar.getJarEntry(libraryName) == null) throw IOException("合并后的 LWJGL 模块缺少 Library.class")
            var count = 0
            val entries = jar.entries()
            while (entries.hasMoreElements()) if (entries.nextElement().name == libraryName) count++
            if (count != 1) throw IOException("合并后的 LWJGL 模块含重复 Library.class")
            val manifest = jar.manifest ?: throw IOException("LWJGL JAR manifest is missing")
            val explicitModuleName = manifest.mainAttributes.getValue("Automatic-Module-Name")
                ?: throw IOException("patched LWJGL manifest 缺少 Automatic-Module-Name")
            if (explicitModuleName != "org.lwjgl")
                throw IOException("patched LWJGL module name 异常：$explicitModuleName")
            if (!manifest.mainAttributes.getValue("Multi-Release").equals("true", ignoreCase = true))
                throw IOException("patched LWJGL manifest 缺少 Multi-Release: true")
        }
    }

    private fun sha256(file: File): String = file.inputStream().use { input ->
        val md = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) { val n = input.read(buffer); if (n < 0) break; md.update(buffer, 0, n) }
        md.digest().joinToString("") { "%02x".format(it) }
    }

    private object FilesAtomic {
        fun replace(from: File, to: File) {
            try { java.nio.file.Files.move(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
            catch (_: java.nio.file.AtomicMoveNotSupportedException) { java.nio.file.Files.move(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
        }
    }

}
