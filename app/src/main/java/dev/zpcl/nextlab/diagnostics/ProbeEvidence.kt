package dev.zpcl.nextlab

import java.io.File
import java.util.UUID

/** Private run journals live on disk (not SharedPreferences, which is not multi-process safe). */
internal object ProbeEvidence {
    private val nonce = Regex("[a-f0-9]{32}")
    fun newId() = UUID.randomUUID().toString().replace("-", "")
    fun validId(s: String?) = s != null && nonce.matches(s)
    @JvmStatic fun validResult(id: String, text: String): String? {
        if (!validId(id) || text.length !in 1..1024) return null
        val parts = text.trimEnd('\r', '\n').lines()
        if (parts.size != 4 || parts[0] != id || parts.drop(1).any { s -> s.isBlank() || s.length > 200 || s.any(Char::isISOControl) }) return null
        if (!Regex("17(?:[.+\\-][A-Za-z0-9.+_\\-]+)?").matches(parts[1]) ||
            !parts[2].contains("64-Bit") || !parts[2].endsWith("Server VM") || parts[3] !in setOf("aarch64", "arm64")) return null
        return "Java ${parts[1]} · ${parts[2]} · ${parts[3]}"
    }
    /** No argv[0], shell, class name, or flags supplied by the caller of the service. */
    fun guestArguments(dir: File, id: String): List<String> {
        require(validId(id) && dir.isAbsolute && dir.name == id && dir.parentFile?.name == "engine-runs")
        val jar = File(dir, "next-probe.jar")
        return listOf("-Xms16m", "-Xmx64m", "-XX:+UseSerialGC", "-Djava.awt.headless=true",
            "-cp", jar.absolutePath, "dev.zpcl.probe.Check", dir.absolutePath, id)
    }
    fun directory(parent: File, id: String): File {
        require(validId(id)); return File(parent, "engine-runs/$id")
    }
    fun write(dir: File, name: String, value: String) {
        require(name == "state" || name == "exit" || name == "pid")
        check(dir.isDirectory || dir.mkdirs())
        val tmp = File(dir, "$name.part")
        tmp.writeText(value.take(1500), Charsets.UTF_8)
        check(tmp.renameTo(File(dir, name))) { "无法写入运行记录" }
    }
    fun read(dir: File, name: String, limit: Int = 2048): String? {
        val f = File(dir, name)
        return runCatching { if (!f.isFile || f.length() > limit) null else f.inputStream().use { it.readAtMost(limit)?.toString(Charsets.UTF_8) } }.getOrNull()
    }
}
