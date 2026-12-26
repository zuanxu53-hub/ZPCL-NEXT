package dev.zpcl.nextlab

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Locale

internal fun InputStream.readAtMost(limit: Int): ByteArray? {
    require(limit in 1 until Int.MAX_VALUE)
    val output = ByteArrayOutputStream()
    val buf = ByteArray(4096)
    while (output.size() <= limit) {
        val n = read(buf, 0, minOf(buf.size, limit + 1 - output.size()))
        if (n < 0) return output.toByteArray()
        if (n == 0) return null
        output.write(buf, 0, n)
    }
    return null
}

internal data class RuntimeRelease(val version: String, val arch: String) {
    val summary get() = "Java $version · $arch"
    fun matchesAny(abis: List<String>): Boolean = abis.any { canonical(it) == canonical(arch) }
    private fun canonical(raw: String) = when (val name = raw.lowercase(Locale.ROOT)) {
        "aarch64", "arm64", "arm64-v8a" -> "arm64"
        "arm", "arm32", "aarch32", "armv7", "armv7l", "armeabi-v7a" -> "arm32"
        "amd64", "x86_64", "x64" -> "x86_64"
        "i386", "i486", "i586", "i686", "x86" -> "x86"
        else -> name
    }
}

/** Equivalent Kotlin implementation is used on builds/devices without the optional native probe. */
internal object ReleaseReader {
    const val LIMIT = 65536
    private val token = Regex("[A-Za-z0-9._+\\-]{1,80}")
    fun bounded(input: InputStream): ByteArray? = input.readAtMost(LIMIT)
    fun kotlinInspect(data: ByteArray): RuntimeRelease? {
        if (data.isEmpty() || data.size > LIMIT || data.any { it == 0.toByte() }) return null
        val text = try { data.decodeToString(throwOnInvalidSequence = true) } catch (_: java.nio.charset.CharacterCodingException) { return null }
        var version: String? = null
        var arch: String? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim(' ', '\t')
            if (line.isEmpty() || line.startsWith('#')) continue
            val equals = line.indexOf('=')
            if (equals < 0) continue
            val key = line.substring(0, equals).trim(' ', '\t')
            if (key != "JAVA_VERSION" && key != "OS_ARCH") continue
            val value = line.substring(equals + 1).trim(' ', '\t').removeSurrounding("\"")
            if (!token.matches(value)) return null
            if (key == "JAVA_VERSION") {
                if (version != null) return null
                version = value
            } else {
                if (arch != null) return null
                arch = value
            }
        }
        return RuntimeRelease(version ?: return null, arch ?: return null)
    }
    fun inspect(data: ByteArray): RuntimeRelease? {
        if (!NativeProbe.available) return kotlinInspect(data)
        val result = NativeProbe.inspect(data) ?: return null
        val fields = result.split('\n', limit = 2)
        return if (fields.size == 2 && fields.all(token::matches)) RuntimeRelease(fields[0], fields[1]) else null
    }
}

internal object NativeProbe {
    val available: Boolean by lazy {
        try { System.loadLibrary("nextprobe"); true } catch (_: UnsatisfiedLinkError) { false }
    }
    @JvmStatic external fun inspect(release: ByteArray): String?
}
