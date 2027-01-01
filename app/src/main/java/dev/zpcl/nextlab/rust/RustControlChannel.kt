// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.net.LocalSocket
import android.net.LocalSocketAddress
import java.io.File
import org.json.JSONObject

/** One menu session. Commands are executed between frames by the Sunrise game thread. */
internal class RustControlChannel(private val send: (String) -> String) {
    companion object {
        const val FIELD = "resolution_scale_percent"

        fun connect(home: File) = RustControlChannel { command ->
            LocalSocket().use { client ->
                client.connect(LocalSocketAddress(RustGameInput.endpoint(home).path,
                    LocalSocketAddress.Namespace.FILESYSTEM))
                client.soTimeout = 1500
                client.outputStream.write((command + "\n").toByteArray(Charsets.UTF_8))
                client.inputStream.bufferedReader().readLine().orEmpty()
            }
        }
    }

    @Volatile var failure = ""
        private set
    private var last: Int? = null
    private var attempted = false
    private var originalDynamic: Boolean? = null
    private var dynamicDisabled = false
    private var originalPercent: Int? = null
    var unavailable = false
        private set

    private fun failed(reason: String): Boolean {
        failure = reason
        return false
    }

    private fun request(command: String): JSONObject {
        val reply = JSONObject(send(command))
        if (reply.has("error")) {
            val busy = reply.optString("error").contains("save is in progress")
            throw IllegalStateException(if (busy) "游戏正在存档" else "引擎拒绝了设置请求")
        }
        return reply
    }

    // Starling 0.9.3: with_option -> from_file reloads sunrise-touch.json, then
    // Event::Changed runs mobile_options_apply(true). Re-submit the current bobView
    // boolean, never a default, so the vanilla option itself stays unchanged.
    @Synchronized fun reloadTouch() {
        val current = request("options-get bobView").optJSONObject("options")
            ?.optJSONObject("bobView")?.opt("value") as? Boolean
            ?: error("无法读取游戏选项，未应用触控设置")
        val reply = request("options-set bobView $current")
        check(reply.optBoolean("ok") && reply.optString("key") == "bobView" &&
            reply.optJSONObject("option")?.opt("value") == current) {
            "游戏未确认触控设置"
        }
    }

    private fun graphics() = request("graphics-get resolutionScale dynamicResolution")
        .getJSONObject("graphics")

    private fun setGraphic(key: String, value: String) {
        val reply = request("graphics-set $key $value")
        check(reply.optBoolean("ok") && !reply.optBoolean("restart") &&
            reply.optString("key") == key && reply.optString("value") == value) {
            "引擎未确认画面设置（$key）"
        }
    }

    private fun attempt(block: () -> Unit): Boolean {
        unavailable = false
        return try {
            block()
            failure = ""
            true
        } catch (e: IllegalStateException) {
            failed(e.message ?: "引擎繁忙")
        } catch (_: org.json.JSONException) {
            failed("引擎返回的格式异常")
        } catch (_: java.io.IOException) {
            unavailable = true
            failed("游戏控制连接未就绪或超时")
        } catch (_: SecurityException) {
            failed("无法访问游戏控制接口")
        }
    }

    @Synchronized fun apply(percent: Int): Boolean {
        val scale = percent.coerceIn(50, 100)
        if (last == scale) return true
        last = null
        return attempt {
            if (originalDynamic == null) {
                val before = graphics()
                originalPercent = before.getInt("resolutionScale")
                originalDynamic = before.getBoolean("dynamicResolution")
            }
            attempted = true
            // With dynamic scaling enabled the slider only sets a lower bound.
            if (originalDynamic == true && !dynamicDisabled) {
                setGraphic("dynamicResolution", "false")
                dynamicDisabled = true
            }
            setGraphic("resolutionScale", scale.toString())
            last = scale
        }
    }

    private fun worldRenderer(): JSONObject {
        val state = request("status")
        val renderer = state.optJSONObject("renderer")
        if (renderer == null || state.optString("screen") == "title" || state.optInt("chunks") <= 0) {
            unavailable = true
            error("正在等待三维世界加载")
        }
        return renderer
    }

    // The title renderer can be replaced by world initialization. Force a fresh
    // settings read and send one new command only after the world has chunks.
    @Synchronized fun applyAfterWorldLoad(percent: Int): Boolean {
        if (!attempt { worldRenderer() }) return false
        originalDynamic = null
        originalPercent = null
        last = null
        dynamicDisabled = false
        apply(percent)
        return confirm(percent)
    }

    @Synchronized fun confirm(percent: Int): Boolean {
        val scale = percent.coerceIn(50, 100)
        last = null
        return attempt {
            val renderer = worldRenderer()
            val actual = renderer.getInt("resolution_scale")
            check(!renderer.getBoolean("dynamic_resolution") && actual == scale) {
                "游戏当前使用 $actual%，目标为 $scale%"
            }
            last = scale
        }
    }

    @Synchronized fun restore(original: Int): Boolean {
        if (!attempted) return true
        return attempt {
            setGraphic("resolutionScale", (originalPercent ?: original).toString())
            if (originalDynamic == true) setGraphic("dynamicResolution", "true")
            dynamicDisabled = false
            attempted = false
            last = null
        }
    }
}
