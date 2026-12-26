// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.*
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 只记录转换产物。触控贴图另有随包校验表，存档和用户设置不在资源目录内。 */
internal object RustIntegrity {
    fun index(home: File) = File(home, "next-resources-v1.sha256")

    private suspend fun fingerprint(
        home: File, expected: Set<String>? = null, inventory: MutableList<String>? = null
    ): ByteArray {
        val root = File(home, "resources")
        val controls = File(root, "assets/minecraft/textures/gui/bedrock")
        val marker = RustGame.readyMarker(home)
        val context = currentCoroutineContext()
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(65536)
        fun visit(dir: File) {
            context.ensureActive()
            val files = checkNotNull(dir.listFiles()) { "无法读取资源目录：${dir.name}" }
            for (file in files.sortedBy { it.name }) {
                if (file == controls || file == marker) continue
                check(!Files.isSymbolicLink(file.toPath())) { "游戏资源包含符号链接。" }
                if (file.isDirectory) {
                    visit(file)
                    continue
                }
                val path = file.relativeTo(root).invariantSeparatorsPath
                // 引擎会更新生成记录并添加缓存。只跟踪安装时的产物，记录版本由 prepared 校验。
                if (inventory != null && (path == "sunrise-prepare.json" || path == "sunrise-resources.json.stale")) continue
                if (expected != null && path !in expected) continue
                inventory?.add(path)
                val size = file.length()
                digest.update(path.toByteArray())
                digest.update(0.toByte())
                digest.update(size.toString().toByteArray())
                digest.update(0.toByte())
                file.inputStream().use { input ->
                    while (true) {
                        context.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                    }
                }
            }
        }
        visit(root)
        return digest.digest()
    }

    suspend fun record(home: File) {
        val paths = mutableListOf<String>()
        val digest = fingerprint(home, inventory = paths)
        val temp = File.createTempFile("next-resources", ".tmp", home)
        try {
            java.io.DataOutputStream(temp.outputStream().buffered()).use { out ->
                out.write(digest)
                out.writeInt(paths.size)
                paths.forEach(out::writeUTF)
            }
            Files.move(temp.toPath(), index(home).toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally { temp.delete() }
    }

    suspend fun needsRepair(home: File): Boolean {
        if (RustGame.needsGeneration(home)) return true
        val file = index(home)
        try {
            if (file.exists()) {
                val digest = ByteArray(32)
                val paths = java.io.DataInputStream(file.inputStream().buffered()).use { input ->
                    input.readFully(digest)
                    if (file.length() == 32L) null else {
                        val count = input.readInt()
                        if (count !in 1..1_000_000) return true
                        val names = HashSet<String>()
                        repeat(count) { if (!names.add(input.readUTF())) return true }
                        if (input.read() != -1) return true
                        names
                    }
                }
                if (!fingerprint(home, expected = paths).contentEquals(digest)) return true
                if (paths != null) return false
            }
            // 旧摘要匹配或早期安装没有摘要时，建立带文件清单的基线。
            record(home)
            return false
        } catch (_: java.io.IOException) { return true }
    }
}
