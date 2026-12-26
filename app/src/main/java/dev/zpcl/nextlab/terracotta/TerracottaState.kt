/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 陶瓦联机状态机（原生层 getState() 的 JSON）。
 * 结构移植自 ZPCL Launcher 的 terracotta/TerracottaState.kt（其上游注明修改自 HMCL 的 TerracottaState.java），
 * 字符串资源改为内联中文。
 */
package dev.zpcl.nextlab.terracotta

import androidx.annotation.Keep
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

@Keep
enum class ProfileKind(val label: String) {
    @SerializedName("HOST") HOST("房主"),
    @SerializedName("LOCAL") LOCAL("你"),
    @SerializedName("GUEST") GUEST("房客"),
}

@Keep
class TerracottaProfile private constructor(
    @SerializedName("machine_id") val machineID: String?,
    @SerializedName("name") val name: String?,
    @SerializedName("vendor") val vendor: String?,
    @SerializedName("kind") val type: ProfileKind?,
)

@Keep
sealed class TerracottaState(
    @SerializedName("index") val index: Int,
    @SerializedName("state") val state: String,
) {
    /** 界面与通知里显示的状态文字。 */
    abstract val label: String

    @Keep class Waiting(index: Int, state: String) : TerracottaState(index, state) {
        override val label get() = "空闲"
    }
    @Keep class HostScanning(index: Int, state: String) : TerracottaState(index, state) {
        override val label get() = "正在扫描局域网世界中……"
    }
    @Keep class HostStarting(index: Int, state: String) : TerracottaState(index, state) {
        override val label get() = "正在启动房间"
    }
    @Keep class HostOK(
        index: Int, state: String,
        @SerializedName("room") val code: String?,
        @SerializedName("profile_index") val profileIndex: Int,
        @SerializedName("profiles") val profiles: List<TerracottaProfile>?,
    ) : TerracottaState(index, state) {
        override val label get() = "已启动房间"
    }
    @Keep class GuestConnecting(index: Int, state: String) : TerracottaState(index, state) {
        override val label get() = "正在加入房间中……"
    }
    @Keep class GuestStarting(
        index: Int, state: String,
        @SerializedName("difficulty") val difficulty: Difficulty?,
    ) : TerracottaState(index, state) {
        @Keep enum class Difficulty(val text: String?) {
            UNKNOWN(null),
            EASIEST("当前网络状态极好：稍等一下就成功！"),
            SIMPLE("当前网络状态较好：建立连接需要一段时间……"),
            MEDIUM("当前网络状态中等：已启用抗干扰备用线路，连接可能失败"),
            TOUGH("当前网络状态极差：已启用抗干扰备用线路，连接可能失败"),
        }
        override val label get() = "正在加入房间中……"
    }
    @Keep class GuestOK(
        index: Int, state: String,
        @SerializedName("url") val url: String?,
        @SerializedName("profile_index") val profileIndex: Int,
        @SerializedName("profiles") val profiles: List<TerracottaProfile>?,
    ) : TerracottaState(index, state) {
        override val label get() = "已加入房间"
    }
    @Keep class Exception(index: Int, state: String, val type: Int) : TerracottaState(index, state) {
        override val label get() = "连接已断开"
        /** 原生层给的断开原因（type 越界时为 null）。 */
        val reason: String? get() = REASONS.getOrNull(type)
    }

    companion object {
        private val REASONS = listOf(
            "加入房间失败：房间已关闭或网络不稳定",
            "房间连接断开：房间已关闭或网络不稳定",
            "加入房间失败：EasyTier 已崩溃",
            "创建房间失败：EasyTier 已崩溃",
            "房间已关闭：房主已退出游戏存档",
            "协议错误：房主端发送了错误的响应数据",
        )

        val gson: Gson = GsonBuilder().registerTypeAdapterFactory(StateAdapterFactory()).create()

        fun parse(json: String): TerracottaState =
            gson.fromJson(json, TerracottaState::class.java) ?: throw JsonParseException("state is null")
    }
}

private class StateAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T>? {
        if (!TerracottaState::class.java.isAssignableFrom(type.rawType)) return null
        fun <S : TerracottaState> of(c: Class<S>) = gson.getDelegateAdapter(this, TypeToken.get(c))
        val adapters: Map<String, TypeAdapter<out TerracottaState>> = mapOf(
            "waiting" to of(TerracottaState.Waiting::class.java),
            "host-scanning" to of(TerracottaState.HostScanning::class.java),
            "host-starting" to of(TerracottaState.HostStarting::class.java),
            "host-ok" to of(TerracottaState.HostOK::class.java),
            "guest-connecting" to of(TerracottaState.GuestConnecting::class.java),
            "guest-starting" to of(TerracottaState.GuestStarting::class.java),
            "guest-ok" to of(TerracottaState.GuestOK::class.java),
            "exception" to of(TerracottaState.Exception::class.java),
        )
        @Suppress("UNCHECKED_CAST")
        return object : TypeAdapter<TerracottaState>() {
            override fun write(out: JsonWriter, value: TerracottaState) {
                (adapters.getValue(value.state) as TypeAdapter<TerracottaState>).write(out, value)
            }
            override fun read(reader: JsonReader): TerracottaState {
                val obj = JsonParser.parseReader(reader).asJsonObject
                val name = obj.get("state")?.asString
                val adapter = adapters[name] ?: throw JsonParseException("Unknown state type: $name")
                return adapter.fromJsonTree(obj)
            }
        } as TypeAdapter<T>
    }
}
