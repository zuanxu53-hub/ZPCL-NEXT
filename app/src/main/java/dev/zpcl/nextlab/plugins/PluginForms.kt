// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import com.google.gson.*

internal data class PluginItem(
    val type: String, val label: String, val id: String = "",
    val options: List<String> = emptyList(), val initial: JsonPrimitive? = null
) {
    fun accept(v: JsonElement?): JsonPrimitive? {
        if (v == null || !v.isJsonPrimitive) return null
        val p = v.asJsonPrimitive
        return when (type) {
            "toggle" -> p.takeIf { it.isBoolean }
            "select" -> p.takeIf { it.isString && it.asString in options }
            "input" -> p.takeIf { it.isString && it.asString.length <= 128 && it.asString.none(Char::isISOControl) }
            else -> null
        }
    }
}

internal object PluginForms {
    private val key = Regex("[A-Za-z][A-Za-z0-9_]{0,31}")
    private fun string(v: JsonElement?, limit: Int, multiline: Boolean = false): String {
        val s = v?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString.orEmpty()
        require(s.isNotBlank() && s.length <= limit && s.none {
            (it.isISOControl() && !(multiline && it == '\n')) || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069'
        }) { "插件界面文本无效或过长。" }
        return s
    }

    fun parse(data: JsonElement, settings: Boolean = false): List<PluginItem> {
        require(data.isJsonArray && data.asJsonArray.size() in 1..(if (settings) 12 else 40)) { "插件界面组件数量无效。" }
        val ids = mutableSetOf<String>()
        return data.asJsonArray.map { element ->
            require(element.isJsonObject) { "插件组件格式错误。" }
            val item = element.asJsonObject
            val type = string(item["type"], 12)
            val text = type == "text"
            val label = string(item["label"], if (text) 1024 else 40, text)
            if (!settings && (text || type == "heading")) return@map PluginItem(type, label)
            val id = string(item["id"], 32)
            require(key.matches(id) && ids.add(id)) { "插件组件 ID 无效或重复。" }
            if (!settings && type == "button") return@map PluginItem(type, label, id)
            val options = if (type == "select") {
                val arr = item["options"]
                require(arr != null && arr.isJsonArray && arr.asJsonArray.size() in 2..24) { "下拉选项数量无效。" }
                arr.asJsonArray.map { string(it, 40) }.also { require(it.distinct() == it) { "下拉选项重复。" } }
            } else emptyList()
            val fallback = when (type) {
                "toggle" -> JsonPrimitive(false)
                "input" -> JsonPrimitive("")
                "select" -> JsonPrimitive(options.first())
                else -> error("不支持此插件组件。")
            }
            val field = PluginItem(type, label, id, options)
            field.copy(initial = requireNotNull(field.accept(item["value"] ?: fallback)) { "插件字段初始值无效。" })
        }
    }

    fun values(items: List<PluginItem>, saved: JsonObject = JsonObject()) = JsonObject().apply {
        for (field in items) field.initial?.let { add(field.id, field.accept(saved[field.id]) ?: it) }
    }
}
