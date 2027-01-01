// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.zip.*

internal object RustInstanceFiles {
    data class Mod(val file: File, val native: Boolean, val enabled: Boolean) {
        val id get() = file.name.removeSuffix(".disabled").substringBeforeLast('.')
    }

    val groups = linkedMapOf(
        "sunrise-mods" to "内容模组", "sunrise-native-mods" to "原生模组源码",
        "resourcepacks" to "资源包", "shaderpacks" to "光影包",
        "schematics" to "投影原理图", "saves" to "存档", "screenshots" to "截图"
    )

    fun mods(home: File): List<Mod> {
        val list = File(home, "sunrise-mods.txt")
        val enabled = if (list.exists()) list.readLines().filter { it.substringAfter(':', "").trim() == "true" }
            .map { it.substringBefore(':').trim() }.toSet() else emptySet()
        return listOf("sunrise-mods","sunrise-native-mods").flatMap { folder ->
            val native = folder == "sunrise-native-mods"
            File(home, folder).listFiles().orEmpty().filter {
                !it.name.startsWith(".") && !Files.isSymbolicLink(it.toPath()) &&
                    ((native && it.isFile && (it.name.endsWith(".hnmod") || it.name.endsWith(".hnmod.disabled"))) || (!native && it.isFile && it.extension == "smod") || (!native && it.isDirectory && File(it,"sunrise-mod.toml").isFile))
            }.sortedBy { it.name }.map { Mod(it, native, if (native) !it.name.endsWith(".disabled") else "mod."+it.nameWithoutExtension in enabled) }
        }
    }

    @Synchronized fun setActive(home: File, file: File, mod: Mod?, active: Boolean) {
        check(file.isFile || file.isDirectory) { "文件已变更，请刷新列表" }
        if (mod != null && !mod.native) {
            enable(home, mod.id, active)
            return
        }
        val base = file.name.removeSuffix(".disabled")
        require(base.endsWith(if (mod == null) ".jar" else ".hnmod", ignoreCase = true))
        val target = File(file.parentFile, if (active) base else "$base.disabled")
        if (target == file) return
        check(!target.exists()) { "已存在同名文件，无法切换状态" }
        Files.move(file.toPath(), target.toPath())
    }

    @Synchronized fun enable(home: File, id: String, on: Boolean) {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,96}")))
        val list = File(home, "sunrise-mods.txt")
        val key = "mod.$id"
        val lines = if (list.exists()) list.readLines().filterNot { it.substringBefore(':').trim() == key } else emptyList()
        val temp = File.createTempFile("mods-", ".part", home)
        try {
            temp.writeText((if (on) lines + "$key:true" else lines).joinToString("\n", postfix="\n"))
            Files.move(temp.toPath(),list.toPath(),ATOMIC_MOVE)
        } finally { temp.delete() }
    }

    @Synchronized fun importMod(home: File, input: InputStream): String {
        val tmp = File.createTempFile("incoming-", ".part", home)
        try {
            tmp.outputStream().use { out ->
                val buffer = ByteArray(65536)
                var size = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    size += n
                    check(size <= 268435456L) { "模组文件不能超过 256 MiB" }
                    out.write(buffer,0,n)
                }
            }
            val (id,native) = ZipFile(tmp).use { zip ->
                val entry = zip.getEntry("sunrise-mod.toml") ?: error("请选择 Rust 模组包，不能导入 Java 模组。")
                check(entry.size in 1..262144L) { "模组清单大小异常" }
                val text = zip.getInputStream(entry).bufferedReader().use { it.readText() }
                val id = Regex("""(?m)^\s*id\s*=\s*["']([A-Za-z0-9_-]{1,96})["']""").find(text)?.groupValues?.get(1)
                    ?: error("未找到有效的模组 ID")
                id to (zip.getEntry("Cargo.toml") != null)
            }
            val target = File(home, if (native) "sunrise-native-mods/$id.hnmod" else "sunrise-mods/$id.smod")
            target.parentFile!!.mkdirs()
            check(!target.exists() && !File(target.path + ".disabled").exists() && !File(target.parentFile!!,id).exists()) { "同名模组已存在" }
            Files.move(tmp.toPath(),target.toPath())
            if (!native) enable(home,id,true)
            return id
        } finally { tmp.delete() }
    }

    fun export(home: File, selected: Set<String>, output: OutputStream): Int {
        require(selected.isNotEmpty() && groups.keys.containsAll(selected))
        val roots = selected.toMutableSet()
        if ("sunrise-mods" in roots) roots.add("sunrise-mods.txt")
        var count = 0
        ZipOutputStream(output.buffered()).use { zip ->
            for (root in roots) {
                val dir = File(home,root)
                if (!dir.exists() || Files.isSymbolicLink(dir.toPath())) continue
                dir.walkTopDown().onEnter { !Files.isSymbolicLink(it.toPath()) }.onFail { _,e -> throw e }
                    .filter { it.isFile && !Files.isSymbolicLink(it.toPath()) && !it.name.endsWith(".part") && it.name != "session.lock" }
                    .forEach { file ->
                        val path = file.relativeTo(home).invariantSeparatorsPath
                        require('\\' !in path)
                        zip.putNextEntry(ZipEntry(path))
                        file.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                        count++
                    }
            }
        }
        return count
    }
}
