// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import java.io.File

/** Single-use launch target. Never persist it in the instance settings. */
internal object WorldQuickPlay {
    const val EXTRA = "dev.zpcl.nextlab.world"
    const val FLAG = "--quickPlaySingleplayer"
    private val legacy = Regex("""^1\.(\d+)(?:\D|$)""")
    private val conflicting = setOf(FLAG, "--quickPlayMultiplayer", "--quickPlayRealms", "--server", "--port")

    fun legacyVersion(version: String): Boolean =
        (legacy.find(version)?.groupValues?.get(1)?.toIntOrNull() ?: 20) < 20

    fun checkName(name: String, rust: Boolean = false) {
        require(name.isNotBlank() && name !in setOf(".", "..") && !name.startsWith("-") &&
            name.none { it == '/' || it == '\\' || it.isISOControl() }) { "存档文件夹名称无效，请检查存档。" }
        // The Android Rust argument file trims each line and handles comments and environment variables.
        if (rust) require(name == name.trim() && !name.startsWith('#') && !Regex("^[A-Z0-9_]+=").containsMatchIn(name)) {
            "此存档名称无法传给 Rust 版，请在游戏内选择存档。"
        }
    }

    fun checkSave(home: File, name: String, rust: Boolean = false) {
        checkName(name, rust)
        val saves = File(home, "saves").canonicalFile
        val folder = File(saves, name)
        val level = File(folder, "level.dat")
        require(folder.canonicalFile == folder && level.isFile && level.canonicalFile == level) {
            "找不到有效的存档「$name」，请刷新列表并检查 level.dat。"
        }
    }

    // Insert the folder as one argument after tokenizing any user settings (spaces and Unicode are valid).
    fun arguments(original: List<String>, name: String): List<String> = buildList {
        var i = 0
        while (i < original.size) {
            val arg = original[i++]
            if (arg.substringBefore('=') !in conflicting) add(arg)
            else if ('=' !in arg && i < original.size && !original[i].startsWith("--")) i++
        }
        add(FLAG)
        add(name)
    }
}
