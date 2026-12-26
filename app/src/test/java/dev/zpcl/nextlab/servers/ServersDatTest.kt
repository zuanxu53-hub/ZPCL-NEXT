package dev.zpcl.nextlab

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class ServersDatTest {
    private fun dat(): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { o ->
            o.writeByte(10); o.writeUTF("")
            o.writeByte(1); o.writeUTF("junk"); o.writeByte(7)
            o.writeByte(9); o.writeUTF("servers"); o.writeByte(10); o.writeInt(3)
            // 1: 正常
            o.writeByte(8); o.writeUTF("name"); o.writeUTF("生存服")
            o.writeByte(8); o.writeUTF("ip"); o.writeUTF("mc.example.com:25566")
            o.writeByte(7); o.writeUTF("icon"); o.writeInt(3); o.write(byteArrayOf(1, 2, 3))
            o.writeByte(1); o.writeUTF("hidden"); o.writeByte(0)
            o.writeByte(0)
            // 2: 非法地址，被丢弃
            o.writeByte(8); o.writeUTF("ip"); o.writeUTF("bad host!")
            o.writeByte(0)
            // 3: 没有名字
            o.writeByte(8); o.writeUTF("ip"); o.writeUTF("127.0.0.1")
            o.writeByte(0)
            o.writeByte(0)
        }
        return bytes.toByteArray()
    }

    @Test fun readsNameAndIp() {
        val f = File.createTempFile("servers", ".dat"); f.writeBytes(dat())
        try {
            assertEquals(listOf(DatServer("生存服", "mc.example.com:25566"), DatServer("", "127.0.0.1")), ServersDat.read(f))
        } finally { f.delete() }
    }

    @Test fun brokenFileIsEmpty() {
        val f = File.createTempFile("servers", ".dat"); f.writeBytes(dat().copyOf(30))
        try { assertEquals(emptyList<DatServer>(), ServersDat.read(f)) } finally { f.delete() }
    }
}
