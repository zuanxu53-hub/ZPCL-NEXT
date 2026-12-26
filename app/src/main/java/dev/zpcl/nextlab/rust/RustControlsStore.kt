// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import org.json.JSONObject
import java.io.File

/** 游戏退出时引擎会回写设置，单独保存用户改过的字段，下一次进入原生进程前合并。 */
internal class RustControlsStore(home: File) {
    private val touch = File(home, "sunrise-touch.json")
    private val graphics = File(home, "sunrise-graphics.txt")
    private val original = File(home, "next-rust-layout.json")
    // 旧版的图层预览覆盖值不再参与设置或传给游戏。
    private val legacyLayers = "next_zpcl_layers"
    private val pending = File(home, "next-controls-pending.json")

    private fun read(file: File) = if (file.exists()) JSONObject(file.readText()) else JSONObject()

    private fun write(file: File, data: String) {
        val temp = File(file.parentFile, file.name + ".next-tmp")
        try {
            temp.outputStream().use {
                it.write(data.toByteArray(Charsets.UTF_8))
                it.fd.sync()
            }
            Files.move(temp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    private fun nativeSettings(): JSONObject {
        val settings = read(touch)
        if (original.isFile) {
            val backup = read(original)
            for (key in RustZpclLayout.fields) {
                if (backup.has(key)) settings.put(key, backup.get(key)) else settings.remove(key)
            }
        }
        return settings
    }

    fun snapshot(): JSONObject {
        val settings = nativeSettings().put(RustZpclLayout.USE, original.isFile)
        if (graphics.isFile) graphics.useLines { lines ->
            lines.filter { it.startsWith("resolutionScale:") }.lastOrNull()
                ?.substringAfter(':')?.trim()?.toIntOrNull()?.let { settings.put("resolution_scale_percent", it) }
        }
        val patch = read(pending)
        patch.keys().forEach { settings.put(it, patch.get(it)) }
        settings.remove(legacyLayers)
        return settings.put("show_control_hub", false)
    }

    fun usesOverlay() = original.isFile
    fun hasPending() = pending.isFile

    fun save(changes: Map<String, Any>) {
        if (changes.isEmpty()) return
        val patch = read(pending)
        changes.forEach { (field, value) -> patch.put(field, value) }
        write(pending, patch.toString())
    }

    fun applyBeforeLaunch(applyZpcl: (JSONObject) -> Unit = { error("未提供 ZPCL 布局") }) {
        val patch = read(pending)
        val useZpcl = patch.optBoolean(RustZpclLayout.USE, original.isFile)
        patch.remove(RustZpclLayout.USE)
        patch.remove(legacyLayers)
        val settings = nativeSettings()
        settings.remove(legacyLayers)
        patch.keys().forEach { settings.put(it, patch.get(it)) }
        settings.put("show_control_hub", false)
        if (patch.has("resolution_scale_percent")) {
            val scale = patch.getInt("resolution_scale_percent").coerceIn(50, 100)
            val lines = if (graphics.isFile) graphics.readLines() else emptyList()
            val rest = lines.filterNot { it.startsWith("resolutionScale:") }
            write(graphics, (rest + "resolutionScale:$scale").joinToString("\n", postfix = "\n"))
        }
        if (useZpcl) {
            val backup = JSONObject()
            for (key in RustZpclLayout.fields) if (settings.has(key)) backup.put(key, settings.get(key))
            applyZpcl(settings)
            write(original, backup.toString())
        }
        write(touch, settings.toString())
        if (!useZpcl) Files.deleteIfExists(original.toPath())
        Files.deleteIfExists(pending.toPath())
    }
}
