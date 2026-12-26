/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 读写游戏目录里的 servers.dat（未压缩 NBT），增改条目时保留已有标签。
 * 按公开的 NBT 格式手写，不依赖第三方库。
 */
package dev.zpcl.nextlab

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException

internal data class DatServer(val name: String, val ip: String)

internal object ServersDat {
    private const val MAX_BYTES = 4L shl 20

    fun read(file: File): List<DatServer> {
        if (!file.isFile || file.length() !in 3..MAX_BYTES) return emptyList()
        return runCatching {
            DataInputStream(file.inputStream().buffered()).use { input ->
                if (input.readByte().toInt() != 10) return emptyList()
                input.skipBytes(input.readUnsignedShort())
                parse(input)
            }
        }.getOrDefault(emptyList())
    }

    fun add(file: File, server: DatServer) = save(file, server, null)

    fun edit(file: File, previous: DatServer, server: DatServer) = save(file, server, previous)

    @Synchronized
    private fun save(file: File, server: DatServer, previous: DatServer?) {
        require(ServerStatus.valid(server.ip)) { "请输入正确的服务器地址和端口。" }
        require(server.name.length <= 260 && server.name.none(Char::isISOControl)) { "服务器名称无效。" }
        val dir = requireNotNull(file.parentFile)
        require(dir.isDirectory || dir.mkdirs()) { "无法创建游戏目录。" }
        val exists = file.exists()
        require(!exists || file.length() in 4..MAX_BYTES) { "服务器列表异常，未修改原文件。" }
        val original = if (exists) file.readBytes() else byteArrayOf(10, 0, 0, 0)
        val input = DataInputStream(original.inputStream())
        require(input.readUnsignedByte() == 10) { "服务器列表格式错误。" }
        input.readUTF()
        var header = -1
        var end = -1
        var count = 0
        var start = -1
        var after = -1
        val existing = parse(input, onServer = { entry, before ->
            if (entry == previous) {
                require(start < 0) { "存在相同的服务器条目，无法确定要编辑哪一条。" }
                start = original.size - before
                after = original.size - input.available()
            }
        }) { offset, size ->
            require(header < 0 && (previous != null || size < 4096)) { "服务器列表重复或已满。" }
            header = original.size - offset
            end = original.size - input.available()
            count = size
        }
        require(input.available() == 0) { "服务器列表存在未知尾部数据。" }
        require(previous == null || start >= 0) { "服务器列表已变更，请重新打开后编辑。" }
        require(existing.none { it != previous && ServerStatus.key(it.ip) == ServerStatus.key(server.ip) }) { "这个服务器已经添加过了。" }
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            if (previous != null) {
                out.write(original, 0, start)
                // 仅替换名称和地址，换服时移除旧图标，保留其他游戏设置和未知标签。
                val entry = DataInputStream(original.inputStream(start, after - start))
                val changed = ServerStatus.key(previous.ip) != ServerStatus.key(server.ip)
                while (true) {
                    val pos = after - entry.available()
                    val type = entry.readUnsignedByte()
                    if (type == 0) break
                    val key = entry.readUTF()
                    skip(entry, type, 1)
                    if (key != "name" && key != "ip" && !(changed && key == "icon")) {
                        out.write(original, pos, after - entry.available() - pos)
                    }
                }
                end = after
            } else {
                if (header < 0) {
                    end = original.lastIndex
                    out.write(original, 0, end)
                    out.writeByte(9)
                    out.writeUTF("servers")
                } else out.write(original, 0, header)
                out.writeByte(10)
                out.writeInt(count + 1)
                if (header >= 0) out.write(original, header + 5, end - header - 5)
            }
            out.writeByte(8)
            out.writeUTF("name")
            out.writeUTF(server.name.ifBlank { server.ip })
            out.writeByte(8)
            out.writeUTF("ip")
            out.writeUTF(server.ip)
            out.writeByte(0)
            out.write(original, end, original.size - end)
        }
        require(bytes.size() <= MAX_BYTES) { "服务器列表已满。" }
        val temp = File.createTempFile("servers-", ".tmp", dir)
        try {
            temp.writeBytes(bytes.toByteArray())
            require(if (exists) file.readBytes().contentEquals(original) else !file.exists()) { "服务器列表已变更，请重新打开后重试。" }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temp.delete() }
    }

    private fun parse(input: DataInputStream, onServer: ((DatServer, Int) -> Unit)? = null, onList: ((Int, Int) -> Unit)? = null): List<DatServer> {
        val out = ArrayList<DatServer>()
        // 根 compound：找名为 servers 的 list<compound>，其余标签跳过。
        while (true) {
            val type = input.readByte().toInt()
            if (type == 0) break
            val name = input.readUTF()
            if (name == "servers") {
                require(type == 9) { "服务器列表格式无效。" }
                val offset = input.available()
                val inner = input.readByte().toInt()
                val count = input.readInt()
                require(inner == 10 || (count == 0 && inner == 0)) { "服务器列表类型错误。" }
                if (count < 0 || count > 4096) throw IOException("bad list")
                repeat(count) {
                    val before = input.available()
                    readServer(input)?.let {
                        out.add(it)
                        onServer?.invoke(it, before)
                    }
                }
                onList?.invoke(offset, count)
            } else skip(input, type, 0)
        }
        return out
    }

    private fun readServer(input: DataInputStream): DatServer? {
        var name = ""; var ip = ""
        while (true) {
            val type = input.readByte().toInt()
            if (type == 0) break
            val key = input.readUTF()
            if (type == 8 && key == "name") name = input.readUTF()
            else if (type == 8 && key == "ip") ip = input.readUTF()
            else skip(input, type, 1)
        }
        val clean = ip.trim()
        return if (clean.isEmpty() || !VersionOptions.validServer(clean)) null else DatServer(name.trim(), clean)
    }

    private fun skip(input: DataInputStream, type: Int, depth: Int) {
        if (depth > 32) throw IOException("too deep")
        when (type) {
            1 -> input.skipFully(1); 2 -> input.skipFully(2); 3, 5 -> input.skipFully(4); 4, 6 -> input.skipFully(8)
            7 -> input.skipFully(len(input, 1)); 8 -> input.skipFully(input.readUnsignedShort())
            9 -> { val t = input.readByte().toInt(); val n = len(input, 1); repeat(n) { skip(input, t, depth + 1) } }
            10 -> while (true) { val t = input.readByte().toInt(); if (t == 0) break; input.readUTF(); skip(input, t, depth + 1) }
            11 -> input.skipFully(len(input, 4)); 12 -> input.skipFully(len(input, 8))
            else -> throw IOException("bad tag $type")
        }
    }

    private fun len(input: DataInputStream, unit: Int): Int {
        val n = input.readInt()
        if (n < 0 || n.toLong() * unit > MAX_BYTES) throw IOException("bad length")
        return n * unit
    }

    private fun DataInputStream.skipFully(n: Int) {
        var left = n
        while (left > 0) { val s = skipBytes(left); if (s <= 0) { readByte(); left-- } else left -= s }
        if (left < 0) throw EOFException()
    }
}

/** 版本实际使用的游戏目录：版本独立设置的隔离项叠加全局设置。 */
internal fun versionGameDir(context: Context, state: DeskState, profile: UiProfile): File {
    if (profile.version == RustGame.VERSION) return RustGame.home(context)
    val options = VersionSettings.read(context, profile.version).applyTo(LaunchSettings.read(context))
    return GameLaunch.gameDirectory(File(state.gameDir), profile.version, options)
}
