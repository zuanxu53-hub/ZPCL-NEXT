package dev.zpcl.nextlab

import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.util.UUID

/** A read-only subset of Pojav's launcher_profiles.json. Never import accounts, paths or Java args. */
internal object ProfileImport {
    const val LIMIT = 512 * 1024
    fun read(input: InputStream): List<UiProfile> {
        val bytes = input.readAtMost(LIMIT) ?: throw IllegalArgumentException("文件超过 512 KiB。")
        return JsonReader(InputStreamReader(ByteArrayInputStream(bytes), Charsets.UTF_8)).use { r ->
            val result = mutableListOf<UiProfile>()
            var seenProfiles = false
            r.beginObject()
            while (r.hasNext()) {
                if (r.nextName() != "profiles") { r.skipValue(); continue }
                require(!seenProfiles && r.peek() == JsonToken.BEGIN_OBJECT) { "profiles 必须是唯一的配置对象。" }
                seenProfiles = true
                r.beginObject()
                var count = 0
                while (r.hasNext()) {
                    require(++count <= 256) { "源文件配置过多（上限 256）。" }
                    val fallbackName = r.nextName()
                    if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue }
                    var name: String? = null
                    var version: String? = null
                    r.beginObject()
                    while (r.hasNext()) {
                        when (r.nextName()) {
                            "name" -> name = r.readStringOrNull()
                            "lastVersionId" -> version = r.readStringOrNull()
                            else -> r.skipValue()
                        }
                    }
                    r.endObject()
                    val id = UUID.randomUUID().toString()
                    val p = UiProfile(id, name?.ifBlank { null } ?: fallbackName, version ?: continue, 1024)
                    if (ProfileBook().validationError(p) == null) result += p
                }
                r.endObject()
            }
            r.endObject()
            require(r.peek() == JsonToken.END_DOCUMENT && seenProfiles) { "未找到 Pojav 配置列表 profiles。" }
            result
        }
    }
    private fun JsonReader.readStringOrNull(): String? {
        if (peek() == JsonToken.STRING) return nextString()
        skipValue()
        return null
    }
}
