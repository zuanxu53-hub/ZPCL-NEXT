package dev.zpcl.nextlab

import java.io.File
import java.io.DataOutputStream
import java.net.ServerSocket
import java.net.InetAddress
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

class ServerAddTest {
    @Test fun newFileAndDuplicatePort() {
        val dir = kotlin.io.path.createTempDirectory("mcservers").toFile()
        try {
            val f = File(dir, "servers.dat")
            val s = DatServer("测试服", "example.com")
            ServersDat.add(f, s)
            assertThrows(IllegalArgumentException::class.java) {
                ServersDat.add(f, DatServer("重复", "EXAMPLE.COM:25565"))
            }
            val other = DatServer("二服", "example.com:25566")
            ServersDat.add(f, other)
            assertEquals(listOf(s, other), ServersDat.read(f))
        } finally { dir.deleteRecursively() }
    }

    @Test fun preservesExtraTagsAndRejectsTruncatedFiles() {
        val file = File.createTempFile("test-server", ".dat")
        try {
            DataOutputStream(file.outputStream()).use {
                it.writeByte(10); it.writeUTF("")
                it.writeByte(9); it.writeUTF("servers"); it.writeByte(10); it.writeInt(1)
                it.writeByte(8); it.writeUTF("ip"); it.writeUTF("test.example")
                it.writeByte(8); it.writeUTF("custom"); it.writeUTF("old-server-tag"); it.writeByte(0)
                it.writeByte(8); it.writeUTF("other"); it.writeUTF("root-tag"); it.writeByte(0)
            }
            val added = DatServer("新服","localhost")
            ServersDat.add(file, added)
            assertEquals(2, ServersDat.read(file).size)
            assertTrue(file.readText().contains("root-tag"))
            assertTrue(file.readText().contains("old-server-tag"))
            val renamed = DatServer("改名", "test.example")
            ServersDat.edit(file, DatServer("", "test.example"), renamed)
            assertEquals(listOf(renamed, added), ServersDat.read(file))
            assertTrue(file.readText().contains("old-server-tag"))
            assertTrue(file.readText().contains("root-tag"))
            val bad = file.readBytes().dropLast(1).toByteArray()
            file.writeBytes(bad)
            assertThrows(java.io.EOFException::class.java) { ServersDat.add(file, added) }
            assertArrayEquals(bad, file.readBytes())
        } finally { file.delete() }
    }

    @Test fun editKeepsOrderAndRejectsStaleOrDuplicateChanges() {
        val dir = kotlin.io.path.createTempDirectory("mcservers").toFile()
        try {
            val file = File(dir, "servers.dat")
            val first = DatServer("一服", "first.test")
            val second = DatServer("二服", "second.test")
            ServersDat.add(file, first)
            ServersDat.add(file, second)
            val changed = DatServer("新地址", "new.test:25567")
            ServersDat.edit(file, second, changed)
            assertEquals(listOf(first, changed), ServersDat.read(file))
            val bytes = file.readBytes()
            assertThrows(IllegalArgumentException::class.java) { ServersDat.edit(file, second, second) }
            assertThrows(IllegalArgumentException::class.java) {
                ServersDat.edit(file, changed, DatServer("重复", "FIRST.test:25565"))
            }
            assertArrayEquals(bytes, file.readBytes())
        } finally { dir.deleteRecursively() }
    }

    @Test fun localJavaStatus() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val worker = thread(isDaemon = true) {
                server.accept().use { client ->
                    client.soTimeout = 2000
                    val input = client.getInputStream()
                    repeat(input.read() + 2) { input.read() }
                    val data = """{"description":{"text":"§a欢迎","extra":[{"text":"加入"}]},"favicon":"data:image/png;base64,AAAA"}""".toByteArray()
                    client.getOutputStream().write(byteArrayOf((data.size + 2).toByte(), 0, data.size.toByte()) + data)
                }
            }
            val preview = ServerStatus.query("127.0.0.1:${server.localPort}")
            assertEquals("欢迎加入", preview.motd)
            assertEquals("AAAA", preview.icon)
            worker.join(2000)
        }
    }

    @Test fun rejectsInvalidAddresses() {
        for (ip in listOf("", "https://example.org", "abc:65536", "a..b", "test:0", "bad host"))
            assertFalse(ip, ServerStatus.valid(ip))
    }
}
