package dev.zpcl.nextlab

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

internal data class ServerPreview(val motd: String, val icon: String?)

/** Java 版 Server List Ping，仅发送状态请求，不使用账号或第三方查询服务。 */
internal object ServerStatus {
    fun valid(address: String) = address.isNotBlank() && VersionOptions.validServer(address) &&
        address.substringBefore(':').split('.').all { it.length in 1..63 && !it.startsWith('-') && !it.endsWith('-') }

    fun key(address: String) = address.substringBefore(':').lowercase() + ":" +
        (address.substringAfter(':', "25565").toIntOrNull() ?: 25565)

    private fun DataOutputStream.variable(number: Int) {
        var n = number
        while (n >= 128) {
            writeByte((n and 127) or 128)
            n = n ushr 7
        }
        writeByte(n)
    }

    private fun DataInputStream.length(): Int {
        var value = 0
        for (shift in 0..14 step 7) {
            val b = readUnsignedByte()
            value = value or ((b and 127) shl shift)
            if (b < 128) return value
        }
        throw IOException("服务器响应长度无效")
    }

    fun query(address: String): ServerPreview {
        require(valid(address))
        val host = address.substringBefore(':')
        val port = address.substringAfter(':', "25565").toInt()
        val hello = ByteArrayOutputStream()
        DataOutputStream(hello).apply {
            variable(0)
            variable(767)
            variable(host.length)
            writeBytes(host)
            writeShort(port)
            variable(1)
        }
        return Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), 3500)
            val out = DataOutputStream(socket.getOutputStream().buffered())
            out.variable(hello.size())
            hello.writeTo(out)
            out.writeShort(0x0100)
            out.flush()
            socket.soTimeout = 4000
            val input = DataInputStream(socket.getInputStream())
            val packet = ByteArray(input.length().also { require(it in 3..131080) })
            val deadline = System.nanoTime() + 4_000_000_000L
            var offset = 0
            while (offset < packet.size) {
                val ms = (deadline - System.nanoTime()) / 1_000_000
                if (ms <= 0) throw IOException("服务器响应超时")
                socket.soTimeout = ms.toInt()
                val read = input.read(packet, offset, packet.size - offset)
                if (read < 0) throw IOException("服务器响应不完整")
                offset += read
            }
            val body = DataInputStream(packet.inputStream())
            require(body.length() == 0 && body.length() == body.available())
            parse(body.readBytes().toString(Charsets.UTF_8))
        }
    }

    fun parse(json: String): ServerPreview {
        val obj = JsonParser.parseString(json).asJsonObject
        val text = StringBuilder()
        fun appendPart(part: JsonElement?, depth: Int) {
            if (part == null || depth > 16 || text.length > 1024) return
            when {
                part.isJsonPrimitive -> text.append(part.asString)
                part.isJsonArray -> part.asJsonArray.forEach { appendPart(it, depth + 1) }
                part.isJsonObject -> {
                    val node = part.asJsonObject
                    appendPart(node.get("text") ?: node.get("translate"), depth + 1)
                    appendPart(node.get("extra"), depth + 1)
                }
            }
        }
        appendPart(obj.get("description"), 0)
        val motd = text.toString().replace(Regex("(?i)§[0-9a-fk-orx]"), "")
            .lineSequence().map { it.filterNot(Char::isISOControl).trim() }.filter { it.isNotEmpty() }
            .take(2).joinToString("\n").take(220)
        val icon = obj.get("favicon")?.takeIf { it.isJsonPrimitive }?.asString
            ?.takeIf { it.startsWith("data:image/png;base64,") }?.substringAfter(',')
            ?.filterNot(Char::isWhitespace)?.takeIf { it.length <= 90000 }
        return ServerPreview(motd, icon)
    }
}
