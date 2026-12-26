package dev.zpcl.nextlab

import org.junit.Assert.*
import org.junit.Test

class PointerChoicesTest {
    @Test fun detectsIniAndInfWithoutRequiringAnExactName() {
        val manual = PointerChoices(listOf("desktop.ini", "Theme.inf", "install.ini", "blue/1.ANI", "red/1.ani"))
        assertEquals("install.ini", manual.automatic)
        assertEquals(listOf("install.ini", "Theme.inf"), manual.configs)
        assertEquals(2, manual.cursors.size)
        assertThrows(IllegalArgumentException::class.java) { manual.resolve(null, "1.ani") }
        assertEquals("blue/1.ANI", manual.resolve("blue/Theme.inf", "1.ani"))
        assertEquals("theme.ini", PointerChoices(listOf("theme.ini")).automatic)
        assertEquals("blue/Theme.INF", PointerChoices(listOf("desktop.ini", "blue/Theme.INF")).automatic)
        assertNull(PointerChoices(listOf("red.ini", "blue.inf")).automatic)
        assertNull(PointerChoices(listOf("a/点我安装.ini", "b/点我安装.ini")).automatic)
        assertEquals("a/点我安装.INI", PointerChoices(listOf("a/点我安装.INI", "other.inf")).automatic)
    }

    @Test fun noConfigStillListsFiles() {
        val choices = PointerChoices(listOf("Wait.ANI", "Arrow.CUR", "notice.txt"))
        assertNull(choices.automatic)
        assertTrue(choices.configs.isEmpty())
        assertEquals(listOf("Arrow.CUR", "Wait.ANI"), choices.cursors)
    }
}
