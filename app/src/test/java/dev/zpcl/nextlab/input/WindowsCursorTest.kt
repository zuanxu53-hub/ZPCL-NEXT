// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import org.junit.Test
import org.junit.Assert.*
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WindowsCursorTest {
    @Test fun schemeAndAliases() {
        val inf = """
            [Strings]
            A="正常.ani"
            B="Link.cur"
            [Scheme.Reg]
            HKCU,"Control Panel\Cursors\Schemes","Custom",0x00020000,"%10%\%A%,,,Busy.ani,Cross.cur,Text.cur,,No.cur,NS.cur,EW.cur,,,Move.cur,,%B%"
        """.trimIndent()
        val roles = CursorScheme.parse(inf.toByteArray(charset("GB18030")))
        assertEquals(9, roles.size)
        assertEquals("正常.ani", roles[CursorKind.ARROW])
        assertEquals("link.cur", roles[CursorKind.HAND])
        assertEquals("busy.ani", roles[CursorKind.WAIT])
        assertEquals("鼠标.cur", CursorScheme.parse("\uFEFF[指针]\n正常选择=鼠标.cur".toByteArray(Charsets.UTF_16LE))[CursorKind.ARROW])
        assertThrows(IllegalArgumentException::class.java) { CursorScheme.parse("run=install.exe".toByteArray()) }
    }

    private fun chunk(name: String, bytes: ByteArray) = name.toByteArray() + ints(bytes.size) + bytes + ByteArray(bytes.size % 2)
    private fun ints(vararg data: Int) = ByteBuffer.allocate(data.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        .apply { data.forEach { putInt(it) } }.array()

    @Test fun animationSequenceHotspotAndTransparency() {
        val cur = byteArrayOf(0,0,2,0,1,0,2,1,0,0,1,0,0,0) + ints(52,22) +
            ints(40,2,2,0x200001,0,0,0,0,0,0,0xffff0000.toInt(),0,0)
        val frame = chunk("icon",cur)
        val ani = chunk("RIFF","ACON".toByteArray() + chunk("anih",ints(36,2,3,0,0,32,1,2,3)) +
            chunk("rate",ints(6,3,3)) + chunk("seq ",ints(1,0,1)) +
            chunk("LIST","fram".toByteArray() + frame + frame))
        val track = WindowsCursor.decode(ani) { _, _, x, y, pixels, _ ->
            assertEquals(1,x); assertEquals(0,y)
            assertArrayEquals(intArrayOf(0xffff0000.toInt(),0),pixels)
        }
        assertEquals(1, track.sequence[track.step(99)])
        assertEquals(0, track.sequence[track.step(100)])
        assertEquals(50L, track.remaining(150))
        assertEquals(0, track.step(200))
        val fullLength = ani.copyOf().also { ints(ani.size).copyInto(it, 4) }
        val compatible = WindowsCursor.decode(fullLength) { _,_,_,_,_,_ -> Unit }
        assertArrayEquals(track.sequence, compatible.sequence)
        assertThrows(IllegalArgumentException::class.java) { WindowsCursor.decode(ani.copyOf(30)) { _,_,_,_,_,_ -> Unit } }
    }

    @Test fun choosesResolutionForDisplayedSize() {
        fun layer(width: Int) = ints(40,width,2,0x200001,0,0,0,0,0,0) + ByteArray(width * 4 + 4)
        val small = layer(2)
        val large = layer(4)
        val cur = byteArrayOf(0,0,2,0,2,0) +
            byteArrayOf(2,1,0,0,0,0,0,0) + ints(small.size,38) +
            byteArrayOf(4,1,0,0,1,0,0,0) + ints(large.size,38 + small.size) + small + large
        fun chosen(px: Int) = WindowsCursor.decode(cur, px) { w, _, _, _, _, _ -> w }.frames.single()
        assertEquals(2, chosen(2))
        assertEquals(4, chosen(3))
        assertEquals(4, chosen(5))
    }
}
