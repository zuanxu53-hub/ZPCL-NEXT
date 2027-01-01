// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import org.json.JSONObject
import java.io.File

internal enum class HubMode(val label: String, val hint: String, val style: String, val preset: String) {
    MCPE("MCPE", "原生触控", "mcpe", "active_mcpe_preset"),
    GOY("GoyControl", "自定义按键", "goy-control", "active_goy_preset"),
    ZPCL("ZPCL", "启动器键位", "", "")
}

/** 版本设置在启动时合并。游戏内通过引擎重载触控配置，保留原生布局备份。 */
internal class RustControlsStore(private val home: File) {
    private val waitingScale = File(home, "next-world-scale.txt")

    fun waitingPercent() = if (waitingScale.isFile)
        waitingScale.readText().trim().toIntOrNull()?.takeIf { it in 50..100 } else null

    /** The early title menu exists before Sunrise starts accepting live commands. */
    fun applyWaitingScale(channel: RustControlChannel): Int? {
        val wanted = waitingPercent() ?: return null
        if (!channel.applyAfterWorldLoad(wanted) || waitingPercent() != wanted) return null
        Files.deleteIfExists(waitingScale.toPath())
        return wanted
    }

    private val touch = File(home, "sunrise-touch.json")
    private val graphics = File(home, "sunrise-graphics.txt")
    private val nativeChoice = File(home, "next-native-controls.json")
    private val original = File(home, "next-rust-layout.json")
    // 旧版的图层预览覆盖值不再参与设置或传给游戏。
    private val legacyLayers = "next_zpcl_layers"
    private val live = File(home, "next-controls-live.json")
    fun liveSettings() = RustLiveSettings.from(read(live))

    private val pending = File(home, "next-controls-pending.json")

    private fun read(file: File) = if (file.exists()) JSONObject(file.readText()) else JSONObject()

    private fun write(file: File, data: String) {
        val parent = requireNotNull(file.parentFile)
        check(parent.isDirectory || parent.mkdirs() || parent.isDirectory) { "无法创建游戏设置目录" }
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
        // Only an explicit ZPCL menu choice overrides the default, even on older installations.
        val settings = read(touch).put(RustZpclLayout.HUB, nativeMenuEnabled())
        if (original.isFile) {
            val backup = read(original)
            for (key in RustZpclLayout.fields) {
                if (backup.has(key)) settings.put(key, backup.get(key)) else settings.remove(key)
            }
        }
        return settings
    }

    private fun style(settings: JSONObject) =
        if (settings.optString("control_style") == HubMode.GOY.style) HubMode.GOY else HubMode.MCPE

    fun nativeMode() = style(nativeSettings())

    fun activeMode() = if (usesOverlay()) HubMode.ZPCL else style(read(touch))

    fun selectMode(mode: HubMode, channel: RustControlChannel) {
        if (mode == activeMode()) return
        val changes = mutableMapOf<String, Any>(RustZpclLayout.USE to (mode == HubMode.ZPCL))
        if (mode != HubMode.ZPCL) changes["control_style"] = mode.style
        saveInGame(changes, channel)
    }

    // Keep each layout separately without overwriting Starling's protected presets.
    private fun switchPreset(current: JSONObject, target: HubMode): JSONObject {
        val from = style(current)
        if (from == target) return current
        fun cache(mode: HubMode) = File(home, "next-layout-${mode.style}.json")
        fun id(value: String) = value.takeIf { it.isNotBlank() && '/' !in it && '\\' !in it } ?: "default"
        current.put(from.preset, id(current.optString("preset_id")))
        write(cache(from), current.toString())
        val wanted = id(current.optString(target.preset))
        val folder = if (target == HubMode.GOY) "goycontrol" else "mcpe"
        val preset = File(home, "controls/$folder/$wanted.json")
        val saved = read(cache(target))
        val next = when {
            saved.optString("preset_id", "default") == wanted && saved.length() > 0 -> saved
            preset.isFile -> read(preset)
            else -> JSONObject().put("preset_id", "default").put("active_profile", "default")
                .put("mode", "crosshair").put("split_controls", target == HubMode.GOY)
        }
        for (key in listOf(HubMode.MCPE.preset, HubMode.GOY.preset, "floating_menu_pos",
            "invert_y", "virtual_mouse_enabled", "virtual_mouse_sensitivity", "virtual_mouse_pointer_scale",
            "vibrate", "ui_vibrate", RustZpclLayout.HUB, "auto_jump", RustControlChannel.FIELD)) {
            if (current.has(key)) next.put(key, current.get(key))
        }
        return next.put("control_style", target.style)
    }

    fun snapshot(): JSONObject {
        val settings = nativeSettings().put(RustZpclLayout.USE, original.isFile || !nativeChoice.isFile)
        if (graphics.isFile) graphics.useLines { lines ->
            lines.filter { it.startsWith("resolutionScale:") }.lastOrNull()
                ?.substringAfter(':')?.trim()?.toIntOrNull()?.let { settings.put("resolution_scale_percent", it) }
        }
        val patch = read(pending)
        patch.keys().forEach { settings.put(it, patch.get(it)) }
        waitingPercent()?.let { settings.put(RustControlChannel.FIELD, it) }
        val runtime = read(live)
        RustLiveSettings.keys.forEach { if (runtime.has(it)) settings.put(it, runtime.get(it)) }
        settings.remove(legacyLayers)
        return settings
    }

    fun nativeMenuEnabled() = read(if (original.isFile) original else nativeChoice).optBoolean(RustZpclLayout.HUB, false)

    fun usesOverlay() = original.isFile
    fun hasPending() = pending.isFile

    fun save(changes: Map<String, Any>) {
        val (instant, native) = changes.entries.partition { it.key in RustLiveSettings.keys }
        if (instant.isNotEmpty()) {
            val data = read(live)
            instant.forEach { data.put(it.key, it.value) }
            write(live, data.toString())
        }
        if (native.isEmpty()) return
        val patch = read(pending)
        native.forEach { (field, value) -> patch.put(field, value) }
        write(pending, patch.toString())
        if (RustControlChannel.FIELD in changes) Files.deleteIfExists(waitingScale.toPath())
    }

    private fun writeLayout(settings: JSONObject, useZpcl: Boolean, applyZpcl: (JSONObject) -> Unit) {
        if (useZpcl) {
            val backup = JSONObject().put(RustZpclLayout.HUB, settings.optBoolean(RustZpclLayout.HUB, false))
            for (key in RustZpclLayout.fields) if (settings.has(key)) backup.put(key, settings.get(key))
            applyZpcl(settings)
            write(original, backup.toString())
        }
        write(touch, settings.toString())
        if (useZpcl) {
            Files.deleteIfExists(nativeChoice.toPath())
        } else {
            val preference = JSONObject().put(RustZpclLayout.HUB, settings.optBoolean(RustZpclLayout.HUB))
            write(nativeChoice, preference.toString())
            Files.deleteIfExists(original.toPath())
        }
    }

    private fun restore(file: File, data: String?) {
        if (data == null) Files.deleteIfExists(file.toPath()) else write(file, data)
    }

    /** Never queue a failed live change for restart or leave a partially switched layout. */
    fun saveInGame(changes: Map<String, Any>, channel: RustControlChannel): Boolean {
        var deferred = false
        val scale = changes[RustControlChannel.FIELD] as? Number
        if (scale != null) {
            channel.apply(scale.toInt())
            if (!channel.confirm(scale.toInt())) {
                check(channel.unavailable) { channel.failure }
                deferred = true
            }
        }
        val native = changes.filterKeys { it !in RustLiveSettings.keys && it != RustControlChannel.FIELD }
        val before = if (native.isNotEmpty() && touch.isFile) touch.readText() else null
        val backup = if (native.isNotEmpty() && original.isFile) original.readText() else null
        val priorChoice = if (native.isNotEmpty() && nativeChoice.isFile) nativeChoice.readText() else null
        var written = false
        try {
            if (native.isNotEmpty()) {
                val useZpcl = native[RustZpclLayout.USE] as? Boolean ?: usesOverlay()
                val current = nativeSettings()
                val settings = if (!useZpcl && "control_style" in native) {
                    switchPreset(current, if (native["control_style"] == HubMode.GOY.style) HubMode.GOY else HubMode.MCPE)
                } else current
                native.forEach { (key, value) -> if (key != RustZpclLayout.USE) settings.put(key, value) }
                scale?.let { settings.put(RustControlChannel.FIELD, it.toInt()) }
                writeLayout(settings, useZpcl, RustZpclLayout::useOverlay)
                written = true
                channel.reloadTouch()
                // A bad JSON layout can make the engine silently fall back to defaults.
                val actual = read(touch)
                val verify = native.keys - RustZpclLayout.USE + if (useZpcl) setOf("button_visibility") else emptySet()
                for (key in verify) {
                    val want = settings.opt(key)
                    val got = actual.opt(key)
                    check(if (want is Number && got is Number)
                        kotlin.math.abs(want.toDouble() - got.toDouble()) < 0.001
                    else want.toString() == got.toString()) { "游戏未接受触控设置（$key）" }
                }
            }
            save(changes.filterKeys { it in RustLiveSettings.keys })
            if (scale != null) {
                if (deferred) write(waitingScale, scale.toInt().toString())
                else Files.deleteIfExists(waitingScale.toPath())
            }
            if (pending.isFile) {
                val patch = read(pending)
                changes.keys.forEach { patch.remove(it) }
                if (patch.length() == 0) Files.deleteIfExists(pending.toPath())
                else write(pending, patch.toString())
            }
            return deferred
        } catch (e: Exception) {
            if (native.isNotEmpty()) {
                restore(nativeChoice, priorChoice)
                restore(original, backup)
                restore(touch, before)
                if (written) runCatching { channel.reloadTouch() }
            }
            throw e
        }
    }

    fun applyBeforeLaunch(applyZpcl: (JSONObject) -> Unit = { error("未提供 ZPCL 布局") }) {
        applyLayout(false, applyZpcl)
    }

    fun prepareGameControls() = applyLayout(!nativeChoice.isFile, RustZpclLayout::useOverlay)

    private fun applyLayout(defaultOverlay: Boolean, applyZpcl: (JSONObject) -> Unit) {
        val patch = read(pending)
        waitingPercent()?.let { patch.put(RustControlChannel.FIELD, it) }
        val useZpcl = patch.optBoolean(RustZpclLayout.USE, original.isFile || defaultOverlay)
        patch.remove(RustZpclLayout.USE)
        patch.remove(legacyLayers)
        val settings = nativeSettings()
        settings.remove(legacyLayers)
        patch.keys().forEach { settings.put(it, patch.get(it)) }
        if (patch.has("resolution_scale_percent")) {
            val scale = patch.getInt("resolution_scale_percent").coerceIn(50, 100)
            write(waitingScale, scale.toString())
            val lines = if (graphics.isFile) graphics.readLines() else emptyList()
            val rest = lines.filterNot { it.startsWith("resolutionScale:") || it.startsWith("dynamicResolution:") }
            write(graphics, (rest + "resolutionScale:$scale" + "dynamicResolution:false").joinToString("\n", postfix = "\n"))
        }
        writeLayout(settings, useZpcl, applyZpcl)
        Files.deleteIfExists(pending.toPath())
    }
}
