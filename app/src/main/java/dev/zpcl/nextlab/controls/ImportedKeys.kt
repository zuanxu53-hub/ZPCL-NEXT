// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab.controls

/** 同一行依次为 SDL 扫描码起点、ZL 的 GLFW 键名、FCL 的 Linux 输入码。 */
internal object ImportedKeys {
    private val fcl = mutableMapOf<Int, Key>()
    private val zl = mutableMapOf<String, Key>()

    init {
        fun row(start: Int, names: String, vararg codes: Int) {
            val labels = names.split(' ')
            check(labels.size == codes.size)
            labels.forEachIndexed { i, label ->
                val scan = start + i
                val key = Keys.byScancode(scan) ?: Key(label, scan, 0x40000000 or scan)
                fcl[codes[i]] = key
                zl["GLFW_KEY_$label"] = key
            }
        }
        row(4, ('A'..'Z').joinToString(" "), 30,48,46,32,18,33,34,35,23,36,37,38,50,49,24,25,16,19,31,20,22,47,17,45,21,44)
        row(30, "1 2 3 4 5 6 7 8 9 0", 2,3,4,5,6,7,8,9,10,11)
        row(40, "ENTER ESCAPE BACKSPACE TAB SPACE MINUS EQUAL LEFT_BRACKET RIGHT_BRACKET BACKSLASH", 28,1,14,15,57,12,13,26,27,43)
        row(51, "SEMICOLON APOSTROPHE GRAVE_ACCENT COMMA PERIOD SLASH CAPS_LOCK", 39,40,41,51,52,53,58)
        row(58, (1..12).joinToString(" ") { "F$it" }, 59,60,61,62,63,64,65,66,67,68,87,88)
        row(70, "PRINT_SCREEN SCROLL_LOCK PAUSE INSERT HOME PAGE_UP DELETE END PAGE_DOWN RIGHT LEFT DOWN UP",
            99,70,119,110,102,104,111,107,109,106,105,108,103)
        row(83, "NUM_LOCK KP_DIVIDE KP_MULTIPLY KP_SUBTRACT KP_ADD KP_ENTER", 69,98,55,74,78,96)
        row(89, "KP_1 KP_2 KP_3 KP_4 KP_5 KP_6 KP_7 KP_8 KP_9 KP_0 KP_DECIMAL", 79,80,81,75,76,77,71,72,73,82,83)
        row(103, "KP_EQUAL", 117)
        row(104, (13..24).joinToString(" ") { "F$it" }, *(183..194).toList().toIntArray())
        row(224, "LEFT_CONTROL LEFT_SHIFT LEFT_ALT LEFT_SUPER RIGHT_CONTROL RIGHT_SHIFT RIGHT_ALT RIGHT_SUPER",
            29,42,56,125,97,54,100,126)
    }

    private val glfwNames by lazy {
        zl.keys.associateBy { dev.zpcl.nextlab.GlfwGameInput.glfwKey(zl.getValue(it).scancode) }
    }
    fun glfwName(code: Int): String? = if (code > 0) glfwNames[code] else null

    fun lookup(code: String): Key? = code.toIntOrNull()?.let { fcl[it] } ?: zl[code]
}
