package dev.zpcl.nextlab

internal enum class Tab(val title: String) {
    HOME("启动"), INSTANCES("版本选择"), VERSION("版本独立设置"), ENGINE("设置"), DOWNLOAD("下载"), SERVERS("联机"), MORE("更多");

    val primary: Tab get() = if (this == INSTANCES || this == VERSION) HOME else this
    /** 二级页：标题栏显示返回箭头与页名。 */
    val inner: Boolean get() = this == INSTANCES || this == VERSION

    companion object {
        val titleTabs = listOf(HOME, DOWNLOAD, SERVERS, ENGINE, MORE)
        fun restore(name: String?) = entries.firstOrNull { it.name == name } ?: HOME
    }
}

// Auto is deliberately fixed, not window-dependent.
internal enum class PclUiScale(val percent: Int, val label: String) {
    Auto(0, "自动（75%）"), Half(50, "50%"), ThreeQuarters(75, "75%"), Full(100, "100%"),
    OneTen(110, "110%"), OneQuarter(125, "125%"), OneHalfMore(150, "150%");

    val factor: Float get() = if (this == Auto) 0.75f else percent / 100f

    companion object {
        fun restore(percent: Int): PclUiScale = entries.firstOrNull { it.percent == percent } ?: Auto
    }
}

internal const val DEFAULT_DISPLAY_NAME = "本地玩家"
internal fun cleanDisplayName(raw: String): String? = raw.trim().takeIf {
    it.length in 1..32 && raw.none { c -> c.isISOControl() || Character.getType(c) == Character.FORMAT.toInt() }
}
internal data class UiProfile(val id: String, val name: String, val version: String, val memoryMiB: Int)
internal data class DeskState(
    val tab: Tab,
    val profiles: List<UiProfile>,
    val activeId: String?,
    val uiScale: PclUiScale,
    val homePanelOnRight: Boolean,
    val embeddedStatus: String,
    val runtimeSummary: String?,
    val deviceAbi: String,
    val servers: List<SavedServer>,
    val localMode: Boolean,
    val displayName: String,
    val lastProbe: String?,
    val gameDir: String = "",
    val installed: Map<String, InstalledInfo> = emptyMap(),
    val editingId: String? = null,
    val versionBack: Tab = Tab.HOME,
    val launchLog: String? = null,
    val offlineNames: List<String> = emptyList(),
    /** 版本独立设置变化时递增，让读 SharedPreferences 的界面重新读取。 */
    val versionToken: Int = 0,
    /** 已登录的正版账号（只有名字与过期标记，不含令牌）。 */
    val microsoftAccounts: List<MicrosoftAccountSummary> = emptyList(),
    /** 当前选中的正版账号 id；null = 没选/没登录。 */
    val microsoftActiveId: String? = null,
    /** 正版登录进行中的步骤；null = 空闲。 */
    val microsoftLogin: MicrosoftLoginStep? = null,
    /** 等用户在浏览器里输入时显示的那串码；null = 不显示。 */
    val microsoftDeviceCode: String? = null,
    /** 第三方（Yggdrasil）账号状态；只用摘要，不含令牌与密码。 */
    val thirdParty: ThirdPartyUiState = ThirdPartyUiState(),
) {
    val activeProfile: UiProfile? get() = profiles.firstOrNull { it.id == activeId }
    val editingProfile: UiProfile? get() = profiles.firstOrNull { it.id == (editingId ?: activeId) }
    fun info(p: UiProfile): InstalledInfo = installed[p.version] ?: InstalledInfo(p.version, false, null, null, null)
    val activeAccount: MicrosoftAccountSummary? get() = microsoftAccounts.firstOrNull { it.id == microsoftActiveId }
    val loggingIn: Boolean get() = microsoftLogin != null
}
internal fun filterDeskProfiles(profiles: List<UiProfile>, keyword: String): List<UiProfile> {
    val query = keyword.trim()
    return if (query.isEmpty()) profiles else profiles.filter {
        it.name.contains(query, ignoreCase = true) || it.version.contains(query, ignoreCase = true)
    }
}

internal interface DeskActions {
    fun navigate(tab: Tab)
    fun createProfile()
    fun importProfiles()
    fun importModpack()
    fun editProfile(id: String)
    fun selectProfile(id: String)
    fun deleteProfile(id: String)
    fun inspectRuntime()
    fun showPreflight()
    fun launchEmbedded()
    fun installRuntime()
    fun showEngineLicense()
    fun setUiScale(scale: PclUiScale)
    fun setHomePanelOnRight(onRight: Boolean)
    fun setLocalMode(local: Boolean)
    fun editDisplayName()
    fun explainAccount()
    /** 用设备码流程添加一个微软账号。 */
    fun loginMicrosoft()
    /** 取消正在进行的微软登录（或在等待授权时放弃）。 */
    fun cancelMicrosoftLogin()
    /** 切换当前使用的正版账号。 */
    fun selectMicrosoftAccount(id: String)
    /** 移除一个正版账号（连同本地加密凭据）。 */
    fun removeMicrosoftAccount(id: String)
    /** 把等待授权时显示的设备码重新复制到剪贴板。 */
    fun copyDeviceCode()
    /** 第三方（Yggdrasil）账号登录。 */
    fun loginThirdParty(server: String, email: String, password: String, remember: Boolean)
    /**
     * 第三方登录并继续启动：PCL2 把登录放在启动流程的 `McLoginLoader` 里，
     * 点「启动游戏」时才会拿页面上的邮箱密码去登录。
     */
    fun launchThirdParty(server: String, email: String, password: String, remember: Boolean)
    fun selectThirdParty(id: String)
    fun removeThirdParty(id: String)
    /** 退出当前第三方账号的登录态（保留已保存的账号，回到表单让用户换一个）。 */
    fun logoutThirdParty()
    fun addServer()
    fun copyServer(address: String)
    fun deleteServer(address: String)
    fun openVersionSettings(id: String)
    fun versionChanged()
    fun renameProfile(id: String)
    fun describeProfile(id: String)
    fun resetVersion(id: String)
    fun testGame(id: String)
    fun repairVersion(id: String)
    fun setPlayerName(name: String)
    /** 用 [id] 指定的版本（为空则当前版本）启动并自动进入 [address]。 */
    fun launchToServer(address: String, id: String? = null)
    fun launchWorld(id: String, folder: String)
    fun setProfileMemory(id: String, memoryMiB: Int)
    fun confirm(title: String, text: String, ok: String, onOk: () -> Unit)
    fun clearLaunchLog()
    fun openUrl(url: String)
    fun notice(title: String, text: String)
}

/** Configuration only: none of these operations install a version or touch a game directory. */
internal data class ProfileBook(val profiles: List<UiProfile> = emptyList(), val activeId: String? = null) {
    val active: UiProfile? get() = profiles.firstOrNull { it.id == activeId }

    fun validationError(p: UiProfile): String? = when {
        p.id.isBlank() -> "配置标识无效。"
        p.name.trim().isEmpty() || p.name.trim().length > 40 || p.name.any(Char::isISOControl) -> "名称需为 1–40 个字符，不能包含控制符。"
        !versionId.matches(p.version.trim()) || ".." in p.version -> "版本 ID 需为 1–80 个字母、数字或 . _ + -，不能是路径。"
        p.memoryMiB != 0 && p.memoryMiB !in 256..16384 -> "内存需为 0（跟随全局设置）或 256–16384 MiB。"
        profiles.any { it.id != p.id && it.name.equals(p.name.trim(), ignoreCase = true) } -> "已有同名配置，请换一个名称。"
        profiles.size >= LIMIT && profiles.none { it.id == p.id } -> "此实验版最多保存 $LIMIT 个配置。"
        else -> null
    }
    fun put(p: UiProfile): ProfileBook {
        require(validationError(p) == null)
        val clean = p.copy(name = p.name.trim(), version = p.version.trim())
        val next = if (profiles.any { it.id == p.id }) profiles.map { if (it.id == p.id) clean else it }
        else profiles + clean
        return ProfileBook(next, activeId ?: clean.id)
    }
    fun withRust(select: Boolean): ProfileBook {
        val existing = profiles.firstOrNull { it.version == RustGame.VERSION }
        if (existing != null) return if (select) select(existing.id) else this
        if (profiles.size >= LIMIT) return this
        var title = RustGame.DISPLAY_NAME
        var n = 2
        while (profiles.any { it.name.equals(title, true) }) title = "${RustGame.DISPLAY_NAME} (${n++})"
        val profile = UiProfile(java.util.UUID.randomUUID().toString(), title, RustGame.VERSION, 0)
        val next = put(profile)
        return if (select) next.select(profile.id) else next
    }
    fun select(id: String) = if (profiles.any { it.id == id }) copy(activeId = id) else this
    fun remove(id: String): ProfileBook {
        val next = profiles.filterNot { it.id == id }
        return ProfileBook(next, if (id == activeId) next.firstOrNull()?.id else activeId)
    }
    companion object {
        const val LIMIT = 48
        private val versionId = Regex("[a-zA-Z0-9][a-zA-Z0-9._+\\-]{0,79}")
    }
}
