package dev.zpcl.nextlab

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal class LocalDeskStore(context: Context) {
    private val prefs = context.getSharedPreferences("desk_v1", Context.MODE_PRIVATE)
    private val homePrefs = context.getSharedPreferences("pcl-home", Context.MODE_PRIVATE)
    var rustRemoved: Boolean
        get() = prefs.getBoolean("rustRemoved", false)
        set(value) { prefs.edit().putBoolean("rustRemoved", value).apply() }
    var localMode: Boolean
        get() = homePrefs.getBoolean("localMode", false)
        set(value) { homePrefs.edit().putBoolean("localMode", value).apply() }
    /** 用户是否亲手选过登录方式（用来区分「默认值」与「他自己选的离线」）。 */
    val localModeChosen: Boolean get() = homePrefs.contains("localMode")
    var displayName: String
        get() = homePrefs.getString("display", null)?.let(::cleanDisplayName) ?: DEFAULT_DISPLAY_NAME
        set(value) { homePrefs.edit().putString("display", requireNotNull(cleanDisplayName(value))).apply() }
    /** 离线页输入过的玩家名（最近 8 个）。 */
    var offlineNames: List<String>
        get() = runCatching { JSONArray(homePrefs.getString("offline_names", "[]")).let { a -> List(a.length()) { a.getString(it) } } }.getOrElse { emptyList() }
        set(value) { homePrefs.edit().putString("offline_names", JSONArray(value.take(8)).toString()).apply() }
    var servers: ServerBook
        get() = runCatching { ServerBook.decode(prefs.getString("servers", null)) }.getOrElse { ServerBook() }
        set(value) { prefs.edit().putString("servers", value.encode()).apply() }
    var uiScale: PclUiScale
        get() = PclUiScale.restore(prefs.getInt("ui_scale_percent", PclUiScale.Auto.percent))
        set(value) { prefs.edit().putInt("ui_scale_percent", value.percent).apply() }
    var homePanelOnRight: Boolean
        get() = homePrefs.getBoolean("panel_on_right", false)
        set(value) { homePrefs.edit().putBoolean("panel_on_right", value).apply() }
    var runtime: RuntimeRelease?
        get() {
            val version = prefs.getString("java_version", null) ?: return null
            val arch = prefs.getString("java_arch", null) ?: return null
            return RuntimeRelease(version, arch)
        }
        set(value) { prefs.edit().putString("java_version", value?.version).putString("java_arch", value?.arch).apply() }

    fun loadBook(): ProfileBook {
        val raw = prefs.getString("profiles", null) ?: return ProfileBook()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return ProfileBook()
        var book = ProfileBook()
        for (i in 0 until minOf(array.length(), ProfileBook.LIMIT)) {
            val obj = array.optJSONObject(i) ?: continue
            val p = UiProfile(obj.optString("id"), obj.optString("name"), obj.optString("version"), obj.optInt("memory"))
            if (book.profiles.none { it.id == p.id } && book.validationError(p) == null) book = book.put(p)
        }
        return prefs.getString("active", null)?.let(book::select) ?: book
    }
    fun saveBook(book: ProfileBook) {
        val array = JSONArray()
        for (p in book.profiles) array.put(JSONObject().put("id", p.id).put("name", p.name)
            .put("version", p.version).put("memory", p.memoryMiB))
        prefs.edit().putString("profiles", array.toString()).putString("active", book.activeId).apply()
    }
}
