package dev.zpcl.nextlab

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.IDN
import java.net.URI
import java.util.Locale

internal data class SavedServer(val nickname: String, val address: String)

internal class ServerBook private constructor(val entries: List<SavedServer>) {
    constructor() : this(emptyList())

    fun add(nickname: String, address: String): ServerBook {
        val name = nickname.trim()
        require(name.length in 1..40 && nickname.none(::unsafeCharacter)) { "昵称需为 1–40 个字符，不能包含控制符。" }
        val normalized = normalizeAddress(address)
        require(entries.none { it.address == normalized }) { "此地址已在地址簿中。" }
        require(entries.size < LIMIT) { "最多可保存 $LIMIT 个地址。" }
        return ServerBook(entries + SavedServer(name, normalized))
    }

    fun remove(address: String) = ServerBook(entries.filterNot { it.address == address })

    fun encode(): String = JsonArray().apply {
        for (entry in entries) add(JsonObject().apply {
            addProperty("nickname", entry.nickname)
            addProperty("address", entry.address)
        })
    }.toString()

    companion object {
        const val LIMIT = 48
        private const val ADDRESS_ERROR = "请输入域名或 IP，可带 1–65535 的端口；IPv6 带端口时请使用 [地址]:端口。"
        private val label = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
        private val digits = Regex("[0-9]+")

        fun decode(value: String?): ServerBook {
            if (value == null) return ServerBook()
            require(value.length <= 64 * 1024)
            val rows = JsonParser.parseString(value).asJsonArray
            require(rows.size() <= LIMIT)
            return rows.fold(ServerBook()) { book, row ->
                val obj = row.asJsonObject
                val name = obj.getAsJsonPrimitive("nickname"); val address = obj.getAsJsonPrimitive("address")
                require(name.isString && address.isString)
                book.add(name.asString, address.asString)
            }
        }

        private fun unsafeCharacter(c: Char) = c.isISOControl() || Character.getType(c) == Character.FORMAT.toInt()

        // 仅解析文本。URI 和 IDN 不解析 DNS，也不会打开网络连接。
        fun normalizeAddress(raw: String): String {
            val value = raw.trim()
            require(value.length in 1..320 && raw.none(::unsafeCharacter) &&
                value.none { it.isWhitespace() || it in "/\\@?#%" }) { ADDRESS_ERROR }
            val host: String
            val port: String?
            if (value.startsWith('[')) {
                val end = value.indexOf(']')
                require(end > 1) { ADDRESS_ERROR }
                host = ipv6(value.substring(1, end))
                val tail = value.substring(end + 1)
                require(tail.isEmpty() || tail.startsWith(':')) { ADDRESS_ERROR }
                port = if (tail.isEmpty()) null else tail.substring(1)
            } else if (value.count { it == ':' } > 1) {
                host = ipv6(value); port = null
            } else {
                val name = value.substringBefore(':')
                val ascii = try { IDN.toASCII(name, IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT) }
                catch (_: IllegalArgumentException) { throw IllegalArgumentException(ADDRESS_ERROR) }
                val labels = ascii.split('.')
                require(ascii.length in 1..253 && labels.all(label::matches)) { ADDRESS_ERROR }
                if (labels.all(digits::matches)) {
                    require(labels.size == 4 && labels.all { it.length <= 3 && (it.length == 1 || it[0] != '0') && it.toInt() <= 255 }) { ADDRESS_ERROR }
                }
                host = ascii
                port = if (':' in value) value.substringAfter(':') else null
            }
            if (port == null) return host
            require(port.length in 1..5 && digits.matches(port) && port.toInt() in 1..65535) { ADDRESS_ERROR }
            return "$host:${port.toInt()}"
        }

        private fun ipv6(value: String): String {
            require(':' in value && value.all { it in "0123456789abcdefABCDEF:." } &&
                runCatching { URI("http://[$value]/").host != null }.getOrDefault(false)) { ADDRESS_ERROR }
            return "[${value.lowercase(Locale.ROOT)}]"
        }
    }
}
