package dev.zpcl.nextlab


import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentResolver
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Color
import dev.zpcl.nextlab.pcltheme.PclTheme
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import kotlinx.coroutines.currentCoroutineContext

class MainActivity : ComponentActivity() {
    private lateinit var store: LocalDeskStore
    private lateinit var book: ProfileBook
    private lateinit var servers: ServerBook
    private var tab = Tab.HOME
    private var editingId: String? = null
    private var versionBack = Tab.HOME
    private var versionToken = 0
    private var installed: Map<String, InstalledInfo> = emptyMap()
    private var launchLog: String? = null
    private var gameError by mutableStateOf<GameErrorReport?>(null)
    private var viewingGameOutput by mutableStateOf(false)
    private var pendingGameReport: GameErrorReport? = null
    private val saveGameReport = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val report = pendingGameReport
        pendingGameReport = null
        if (uri != null && report != null) fileIo.execute {
            val result = runCatching {
                contentResolver.openOutputStream(uri)?.let(report::export) ?: error("无法写入文件")
            }
            postIfAlive {
                if (result.isSuccess) PclToastHost.push("错误报告已导出！", PclToastTheme.Green)
                else notice("导出错误报告失败", "无法写入所选文件，请重新选择保存位置。")
            }
        }
    }
    private val desk = mutableStateOf<DeskState?>(null)
    /** 启动准备中的进度；null 表示不在启动流程里。 */
    private val launching = mutableStateOf<LaunchProgress?>(null)
    /** 启动页显示用的版本名与登录方式（PCL2 的 LabLaunchingName / LabLaunchingMethod）。 */
    private var launchingName by mutableStateOf("")
    private var launchingAccount by mutableStateOf("离线登录")
    private var launchingHint by mutableStateOf("")
    private val launchScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var launchJob: Job? = null
    private var engineReady: Boolean? = null
    private var lastProbe: String? = null
    private val fileIo = Executors.newSingleThreadExecutor()
    private var editor: Form? = null
    private val firstExtract = mutableStateOf(false)
    /** 0.19.13 及以前游戏放在内部 no_backup/minecraft，首次打开新版时搬到 Android/data。 */
    private val migrateDir = mutableStateOf(false)
    private val gameRoot by lazy { GameLayout.root(this) }

    // ---- 正版登录状态（界面只从这里读，令牌不进 UI 状态）
    private lateinit var accounts: MicrosoftAccountStore
    private lateinit var thirdPartyStore: ThirdPartyAccountStore
    private var microsoftAccounts: List<MicrosoftAccountSummary> = emptyList()
    private var microsoftActiveId: String? = null
    private var thirdPartyAccounts: List<ThirdPartySummary> = emptyList()
    private var thirdPartyActiveId: String? = null
    private val thirdPartyLoggingIn = mutableStateOf(false)
    /** 多角色选择：非空时界面弹「选择角色」框。 */
    private var pendingProfileChoice by mutableStateOf<MultipleProfilesException?>(null)
    private var pendingProfileContext: PendingThirdPartyLaunch? = null
    private val microsoftLogin = mutableStateOf<MicrosoftLoginStep?>(null)
    private val microsoftDeviceCode = mutableStateOf<String?>(null)
    // 取消或重新登录后，丢弃上一轮授权的异步回调。
    @Volatile private var microsoftAttempt = 0L
    private var microsoftVerificationUrl: String? = null
    private var deviceCodeCopied = false

    private val actions = object : DeskActions {
        override fun navigate(tab: Tab) { this@MainActivity.tab = tab; redraw() }
        override fun createProfile() { editConfiguration(null) }
        override fun importProfiles() { pick(PICK_PROFILES) }
        override fun importModpack() { pick(PICK_MODPACK) }
        override fun editProfile(id: String) { book.profiles.find { it.id == id }?.let { editConfiguration(it) } }
        override fun selectProfile(id: String) {
            if (book.profiles.none { it.id == id }) return
            tab = Tab.HOME; update(book.select(id))
        }
        override fun deleteProfile(id: String) {
            val p = book.profiles.find { it.id == id } ?: return
            if (p.version == RustGame.VERSION) {
                PclMsgBox.Builder(this@MainActivity).setTitle("从版本列表移除 Rust 版？")
                    .setMessage("保留游戏文件和存档。在下载页再次点击 Rust 版本即可恢复。")
                    .setNegativeButton("取消", null).setPositiveButton("移除") { _, _ ->
                        store.rustRemoved = true
                        leaveVersion(id)
                        update(book.remove(id))
                    }.show()
                return
            }
            val shared = book.profiles.count { it.version == p.version } > 1
            val dialog = PclMsgBox.Builder(this@MainActivity).setTitle("删除「${p.name}」？")
                .setMessage("「删除配置」只移除列表里的这一项，游戏文件保留。" + if (shared) "" else
                    "\n「连同版本文件删除」会删除游戏目录中的 versions/${p.version}；开启版本隔离时，该版本的存档、Mod 与设置也在里面，删除后无法恢复。")
                .setNegativeButton("取消", null).setPositiveButton("删除配置") { _, _ -> leaveVersion(id); update(book.remove(id)) }
            if (!shared) dialog.setNeutralButton("连同版本文件删除") { _, _ ->
                leaveVersion(id); update(book.remove(id))
                fileIo.execute {
                    val root = GameLayout.root(this@MainActivity)
                    val ok = GameLayout.validName(p.version) && File(root, "versions/${p.version}").let { !it.exists() || it.deleteRecursively() }
                    if (ok) VersionSettings.reset(this@MainActivity, p.version)
                    postIfAlive { if (!ok) notice("删除未完成", "部分文件没能删除，可稍后重试。"); refreshInstalled() }
                }
            }
            dialog.show()
        }
        override fun inspectRuntime() { pick(PICK_RUNTIME) }
        override fun showPreflight() {
            fileIo.execute {
                val installed = RuntimeProvision.isReady(this@MainActivity)
                postIfAlive {
                    engineReady = installed; redraw()
                    notice("启动前检查", preflight(book, store.runtime, Build.SUPPORTED_ABIS.toList(), installed).joinToString("\n\n"))
                }
            }
        }
        override fun launchEmbedded() { launchGame() }
        override fun installRuntime() { openEngine(EngineActivity.PAGE_RUNTIME) }
        override fun showEngineLicense() { openEngine(EngineActivity.PAGE_LICENSES) }
        override fun setUiScale(scale: PclUiScale) { store.uiScale = scale; redraw() }
        override fun setHomePanelOnRight(onRight: Boolean) { store.homePanelOnRight = onRight; redraw() }
        override fun setLocalMode(local: Boolean) { store.localMode = local; redraw() }
        override fun editDisplayName() { displayForm() }
        override fun explainAccount() { notice("正版账号", "正版登录使用微软设备码流程：点「登录」后浏览器会让您输入一串代码，输完回到这里就会自动继续。") }
        override fun loginMicrosoft() { startMicrosoftLogin() }
        override fun loginThirdParty(server: String, email: String, password: String, remember: Boolean) {
            startThirdPartyLogin(server, email, password, remember)
        }
        override fun launchThirdParty(server: String, email: String, password: String, remember: Boolean) {
            // 注意：这里必须调用 Activity 的方法（名字与 override 相同会解析到自己，造成无限递归）。
            startThirdPartyAndLaunch(server, email, password, remember)
        }
        override fun selectThirdParty(id: String) {
            if (thirdPartyAccounts.none { it.id == id }) return
            thirdPartyStore.activeId = id
            thirdPartyActiveId = id
            store.localMode = false
            redraw()
        }
        override fun logoutThirdParty() {
            // 只清「当前选中」，账号仍留在列表里，方便下次点选回来。
            thirdPartyStore.activeId = null
            thirdPartyActiveId = null
            redraw()
        }
        override fun removeThirdParty(id: String) {
            val target = thirdPartyAccounts.firstOrNull { it.id == id } ?: return
            PclMsgBox.Builder(this@MainActivity).setTitle("移除第三方账号「${target.name}」？")
                .setMessage("只删除启动器里保存的登录凭据（含密码），游戏文件、存档与设置都不受影响。")
                .setNegativeButton("取消", null)
                .setPositiveButton("移除") { _, _ ->
                    fileIo.execute {
                        val all = thirdPartyStore.load().filterNot { it.id == id }
                        val next = if (thirdPartyStore.activeId == id) all.firstOrNull()?.id else thirdPartyStore.activeId
                        val error = thirdPartyStore.save(all, next)
                        postIfAlive {
                            refreshThirdParty()
                            if (error != null) notice("未能保存", error)
                            else PclToastHost.push("已移除账号「${target.name}」", PclToastTheme.Green)
                        }
                    }
                }.show()
        }
        override fun cancelMicrosoftLogin() { cancelMicrosoftLoginInternal() }
        override fun selectMicrosoftAccount(id: String) {
            if (microsoftAccounts.none { it.id == id }) return
            accounts.activeId = id
            microsoftActiveId = id
            // 选了正版账号就切到正版面板，免得用户在离线面板上找不到刚才的账号。
            store.localMode = false
            redraw()
        }
        override fun removeMicrosoftAccount(id: String) {
            val target = microsoftAccounts.firstOrNull { it.id == id } ?: return
            PclMsgBox.Builder(this@MainActivity).setTitle("移除正版账号「${target.name}」？")
                .setMessage("只删除启动器里保存的登录凭据，游戏文件、存档与设置都不受影响。之后可以重新登录。")
                .setNegativeButton("取消", null)
                .setPositiveButton("移除") { _, _ ->
                    fileIo.execute {
                        val all = accounts.load().filterNot { it.id == id }
                        val nextActive = if (accounts.activeId == id) all.firstOrNull()?.id else accounts.activeId
                        val error = accounts.save(all, nextActive)
                        postIfAlive {
                            refreshAccounts()
                            if (error != null) notice("未能保存", error)
                            else PclToastHost.push("已移除账号「${target.name}」", PclToastTheme.Green)
                        }
                    }
                }.show()
        }
        override fun copyDeviceCode() {
            val code = microsoftDeviceCode.value ?: return
            val message = if (copyLoginCode(code)) "已复制设备代码" else "复制失败，请手动输入代码"
            Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
        }
        override fun addServer() { serverForm() }
        override fun copyServer(address: String) {
            val entry = servers.entries.find { it.address == address } ?: return
            val clipboard = getSystemService(ClipboardManager::class.java) ?: return
            clipboard.setPrimaryClip(ClipData.newPlainText("服务器地址", entry.address))
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(this@MainActivity, "地址已复制", Toast.LENGTH_SHORT).show()
        }
        override fun openVersionSettings(id: String) {
            if (book.profiles.none { it.id == id }) return
            if (tab != Tab.VERSION) versionBack = tab
            editingId = id; tab = Tab.VERSION; redraw()
        }
        override fun versionChanged() { versionToken++; redraw() }
        override fun renameProfile(id: String) { book.profiles.find { it.id == id }?.let { renameForm(it) } }
        override fun describeProfile(id: String) { book.profiles.find { it.id == id }?.let { describeForm(it) } }
        override fun resetVersion(id: String) {
            val p = book.profiles.find { it.id == id } ?: return
            PclMsgBox.Builder(this@MainActivity).setTitle("重置「${p.name}」的版本设置？")
                .setMessage(if (p.version == RustGame.VERSION) "重置登录方式、自动进入服务器、图标、描述、收藏与分类。操控设置、游戏文件和存档保留。"
                    else "版本独立设置（启动选项、Java、服务器、参数、图标与分类）恢复为默认，内存改为跟随全局。游戏文件不受影响。")
                .setNegativeButton("取消", null).setPositiveButton("重置") { _, _ ->
                    VersionSettings.reset(this@MainActivity, p.version); versionToken++
                    update(book.put(p.copy(memoryMiB = 0)))
                }.show()
        }
        override fun testGame(id: String) {
            if (book.profiles.none { it.id == id }) return
            update(book.select(id)); launchGame()
        }
        override fun repairVersion(id: String) {
            if (book.profiles.any { it.id == id && it.version == RustGame.VERSION }) {
                if (RustInstallSession.active == null) RustInstallSession.start(this@MainActivity)
                else notice("正在补全文件", "请在右下角查看下载进度。")
                return
            }
            notice("补全文件", "启动时会逐项检查客户端、依赖库与资源文件，缺失时会提示具体文件。若要重新下载，请在「下载」里再次安装同一版本，已下载且校验通过的文件会自动跳过。")
        }
        override fun setPlayerName(name: String) {
            val clean = cleanDisplayName(name) ?: return
            store.displayName = clean
            store.offlineNames = (listOf(clean) + store.offlineNames.filterNot { it.equals(clean, ignoreCase = true) })
            redraw()
        }
        override fun launchWorld(id: String, folder: String) {
            if (launchJob?.isCompleted == false) return
            val profile = book.profiles.find { it.id == id } ?: return
            val version = installed[profile.version]?.gameVersion ?: profile.version
            if (profile.version != RustGame.VERSION && WorldQuickPlay.legacyVersion(version)) {
                notice("无法快捷进入", "这个版本不支持单人存档快速启动，请在游戏的「单人游戏」里选择存档。")
                return
            }
            if (id != book.activeId) update(book.select(id))
            launchGame(world = folder)
        }
        override fun launchToServer(address: String, id: String?) {
            if (id != null && id != book.activeId) { if (book.profiles.none { it.id == id }) return; update(book.select(id)) }
            launchGame(address)
        }
        override fun setProfileMemory(id: String, memoryMiB: Int) {
            val p = book.profiles.find { it.id == id } ?: return
            val next = p.copy(memoryMiB = memoryMiB)
            if (next != p && book.validationError(next) == null) update(book.put(next))
        }
        override fun confirm(title: String, text: String, ok: String, onOk: () -> Unit) {
            PclMsgBox.Builder(this@MainActivity).setTitle(title).setMessage(text)
                .setNegativeButton("取消", null).setPositiveButton(ok) { _, _ -> onOk() }.show()
        }
        override fun clearLaunchLog() {
            fileIo.execute { GameDirs.launchLog(this@MainActivity).delete(); postIfAlive { launchLog = null; redraw() } }
        }
        override fun openUrl(url: String) {
            OpenConfirmation.link(this@MainActivity, "启动器", url) { notice("无法打开链接", url) }
        }
        override fun notice(title: String, text: String) { this@MainActivity.notice(title, text) }
        override fun deleteServer(address: String) {
            val entry = servers.entries.find { it.address == address } ?: return
            PclMsgBox.Builder(this@MainActivity).setTitle("删除「${entry.nickname}」？").setMessage(entry.address)
                .setNegativeButton("保留", null).setPositiveButton("删除地址") { _, _ -> updateServers(servers.remove(address)) }.show()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.hideSystemBars()
    }

    private var launcherOpening by mutableStateOf(0)
    private var leftByUser = false

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        leftByUser = true
    }

    override fun onRestart() {
        super.onRestart()
        if (leftByUser) launcherOpening++
        leftByUser = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        PluginEvents.start(this)
        SystemSetup.read(this)
        PclPersonalize.load(this)
        PclMusic.onLauncherCreate(this)
        store = LocalDeskStore(this); book = store.loadBook(); servers = store.servers
        accounts = MicrosoftAccountStore(this)
        thirdPartyStore = ThirdPartyAccountStore(this)
        microsoftActiveId = accounts.activeId
        thirdPartyActiveId = thirdPartyStore.activeId
        tab = Tab.restore(savedInstanceState?.getString("tab"))
        editingId = savedInstanceState?.getString("editing")
        versionBack = Tab.restore(savedInstanceState?.getString("version_back")).takeIf { it != Tab.VERSION } ?: Tab.HOME
        if (tab == Tab.VERSION && book.profiles.none { it.id == (editingId ?: book.activeId) }) tab = Tab.HOME
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, 0xff344b62.toInt()))
        // 全屏：不显示状态栏和导航栏，从屏幕边缘滑动可临时呼出
        window.hideSystemBars()
        // 系统栏偶尔被临时呼出（下拉通知等）后，收回去时再压一次
        window.decorView.setOnSystemUiVisibilityChangeListener { window.decorView.postDelayed({ window.hideSystemBars() }, 1500) }
        redraw()
        refreshAccounts()
        refreshThirdParty()
        fileIo.execute {
            val pending = JavaRuntimes.firstExtractPending(this) || BundledComponents.firstRunPending(this)
            val move = runCatching { GameDirs.migrationPending(this) }.getOrDefault(false)
            postIfAlive { firstExtract.value = pending; migrateDir.value = move }
        }
        setContent {
            val state = desk.value ?: return@setContent
            var downloadDetail by remember(state.tab) { mutableStateOf<DownloadDetail?>(null) }
            var installFailure by remember { mutableStateOf<DownloadFailure?>(null) }
            val downloadState = rememberSaveableStateHolder()
            val detail = downloadDetail
            val closeDetail: () -> Unit = { downloadDetail = null }
            var managerOpen by rememberSaveable { mutableStateOf(SystemSetup.current.autoExpandTaskMenu && downloadBallVisible()) }
            val runningTaskCount = downloadTaskCount()
            val pendingResult = DownloadResults.next
            androidx.compose.runtime.LaunchedEffect(pendingResult) {
                val result = DownloadResults.next ?: return@LaunchedEffect
                if (DownloadResults.consume(result)) {
                    if (result.theme == PclToastTheme.Green) PluginEvents.emit("download.finished")
                    if (result.rustInstalled) {
                        store.rustRemoved = false
                        tab = Tab.HOME
                        managerOpen = false
                        downloadDetail = null
                        update(book.withRust(select = true))
                        refreshInstalled()
                        if (book.active?.version != RustGame.VERSION) notice("版本列表已满", "移除不用的配置后重新校验 Rust 版本。")
                    }
                    result.versionName?.let(::registerInstalled)
                    PclToastHost.push(result.message, result.theme)
                    result.failure?.let { installFailure = it }
                    if (result.versionName != null) downloadDetail = null
                }
            }
            // PCL 的做法：点「开始下载」后切到下载管理页看进度；
            // 版本装完自动退出下载界面（下载管理 + 下载版块）回到启动页，左下角绿色提示「版本下载完成」。
            // 失败则留在下载管理页，红叉停在出错步骤，并弹红色提示。
            val installStage = InstallSession.stage
            val installRequest = InstallSession.request
            val modpackStage = ModpackSession.stage
            val modpackRequest = ModpackSession.request
            val awaitingModpackName = modpackStage as? ModpackStage.AwaitingName
            androidx.compose.runtime.LaunchedEffect(awaitingModpackName, modpackRequest) {
                if (awaitingModpackName != null && modpackRequest != null) {
                    val defaultName = awaitingModpackName.defaultName
                    val form = Form(FORM_MODPACK, defaultName)
                    val field = form.field("实例 ID（独立游戏目录）", defaultName, InputType.TYPE_CLASS_TEXT, 64, awaitingModpackName.defaultName.take(64))
                    var answered = false
                    form.show("安装整合包", positive = "开始安装", onDismiss = { if (!answered) ModpackSession.cancel() }) {
                        val name = field.text.toString().trim()
                        when {
                            !GameLayout.validName(name) -> invalid(field, "只能包含英文字母、数字和 . _ + -，且不能以点结尾。")
                            GameLayout.versionJson(gameRoot, name).parentFile!!.exists() -> invalid(field, "此实例目录已存在，请换一个。")
                            book.profiles.any { it.version.equals(name, true) } -> invalid(field, "已有配置使用此实例 ID，请换一个。")
                            else -> { answered = true; ModpackSession.submitName(name); true }
                        }
                    }
                }
            }
            // 失败弹窗：独立 PCL 风格对话框，左下角红条只作补充。
            androidx.compose.runtime.LaunchedEffect(installRequest, modpackRequest, RustInstallSession.active?.id) {
                if ((RustInstallSession.active != null || (installRequest != null && InstallSession.running) || (modpackRequest != null && ModpackSession.running)) && SystemSetup.current.autoExpandTaskMenu) managerOpen = true
            }
            androidx.compose.runtime.LaunchedEffect(runningTaskCount) {
                if (runningTaskCount == 0 && managerOpen) {
                    managerOpen = false
                    downloadDetail = null
                    if (state.tab == Tab.DOWNLOAD) actions.navigate(Tab.HOME)
                }
            }
            val installTaskId = InstallSession.taskId
            val packTaskId = ModpackSession.taskId
            androidx.compose.runtime.LaunchedEffect(installStage, installTaskId) {
                if (installStage !is InstallStage.Running && installTaskId != null) InstallSession.dismiss(installTaskId)
            }
            androidx.compose.runtime.LaunchedEffect(modpackStage, packTaskId) {
                if (modpackStage !is ModpackStage.Running && modpackStage !is ModpackStage.AwaitingName && packTaskId != null) ModpackSession.dismiss(packTaskId)
            }
            BackHandler(enabled = state.tab != Tab.HOME) {
                if (detail != null) closeDetail() else actions.navigate(if (state.tab == Tab.VERSION) state.versionBack else Tab.HOME)
            }
            BackHandler(enabled = managerOpen) { managerOpen = false }
            BackHandler(enabled = launching.value != null) { cancelLaunch() }
            PclTheme(palette = PclPersonalize.palette, uiScale = state.uiScale.factor) { Box(Modifier.fillMaxSize()) {
                androidx.compose.runtime.key(launcherOpening) {
                    PluginStartupDialogs()
                    PluginEventPages()
                }
                Column(Modifier.fillMaxSize().background(Color(0xffeef4fa))) {
                    PclTitleBar(state.tab, { target ->
                        managerOpen = false
                        closeDetail()
                        actions.navigate(target)
                    }, { moveTaskToBack(true) }, ::finish,
                        backTo = if (state.tab == Tab.VERSION) state.versionBack else Tab.HOME,
                        innerTitle = if (managerOpen) "下载管理" else (detail as? DownloadDetail.Resource)?.let { "资源下载 - ${it.project.title}" },
                        onInnerBack = { if (managerOpen) managerOpen = false else closeDetail() })
                    Box(Modifier.weight(1f).fillMaxSize()) {
                        if (managerOpen) PclDownloadManagerPage(Modifier.fillMaxSize())
                        else PclShellBody(
                            state = state,
                            actions = actions,
                            downloadDetail = detail,
                            downloadState = downloadState,
                            onOpenDownload = { target -> downloadDetail = target },
                            onCloseVanilla = closeDetail,
                            modifier = Modifier.fillMaxSize(),
                            // PCL2 的 PanLaunching 只占左栏，右侧页面原样留在后面。
                            launching = launching.value,
                            launchingName = launchingName,
                            launchingAccount = launchingAccount,
                            launchingHint = launchingHint,

                            onCancelLaunch = ::cancelLaunch,
                        )
                        if (!managerOpen) PclDownloadBall(
                            Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 18.dp)
                        ) {
                            managerOpen = true
                        }
                        PclToastStack()
                    }
                }
                val loginCode = state.microsoftDeviceCode
                val loginUrl = microsoftVerificationUrl
                if (state.microsoftLogin == MicrosoftLoginStep.WAIT_AUTHORIZE && loginCode != null && loginUrl != null) {
                    MicrosoftDeviceDialog(
                        code = loginCode,
                        verificationUrl = loginUrl,
                        copied = deviceCodeCopied,
                        onOpen = { openUrlInternal(loginUrl) },
                        onCopy = actions::copyDeviceCode,
                        onCancel = actions::cancelMicrosoftLogin,
                    )
                }
                // 多角色：登录返回多个角色时让用户选一个，选完继续启动。
                pendingProfileChoice?.let { choice ->
                    val ctx = pendingProfileContext
                    ThirdPartyProfileDialog(
                        profiles = choice.profiles,
                        onDismiss = { pendingProfileChoice = null; pendingProfileContext = null },
                        onChoose = { picked ->
                            pendingProfileChoice = null
                            pendingProfileContext = null
                            if (ctx != null) finishThirdPartyLaunch(choice, picked, ctx)
                        },
                    )
                }
                gameError?.let { report ->
                    PclGameErrorDialog(report, viewingGameOutput,
                        close = { gameError = null },
                        viewOutput = { viewingGameOutput = true },
                        closeOutput = { viewingGameOutput = false },
                        export = {
                            pendingGameReport = report
                            val stamp = java.text.SimpleDateFormat("yyyy-MM-dd_HH.mm.ss", java.util.Locale.ROOT).format(java.util.Date())
                            try {
                                saveGameReport.launch("错误报告-$stamp.zip")
                            } catch (_: ActivityNotFoundException) {
                                pendingGameReport = null
                                notice("导出错误报告失败", "系统没有可用的文件选择器。")
                            }
                        })
                }
                installFailure?.let { failure ->
                    PclInstallFailedDialog(
                        title = if (failure.version == null) "下载失败" else "安装失败",
                        version = failure.version,
                        step = failure.step,
                        message = failure.message,
                        onViewTasks = { installFailure = null; managerOpen = true },
                        onDismiss = { installFailure = null },
                    )
                }
                if (!migrateDir.value && !firstExtract.value) LauncherUpdateHost()
                if (migrateDir.value) GameDirMigration(gameRoot.path) {
                    migrateDir.value = false; refreshInstalled()
                } else if (firstExtract.value) FirstRunJavaExtract { tasks ->
                    if (tasks.isEmpty()) {
                        JavaRuntimes.markFirstExtractDone(this@MainActivity)
                        BundledComponents.markFirstRunDone(this@MainActivity)
                        firstExtract.value = false
                    } else if (ComponentExtractSession.activeCount == 0) {
                        firstExtract.value = false
                        managerOpen = true
                        actions.navigate(Tab.DOWNLOAD)
                        ComponentExtractSession.start(this@MainActivity, tasks) {
                            fileIo.execute {
                                val ready = RuntimeProvision.isReady(this@MainActivity)
                                postIfAlive { engineReady = ready; redraw() }
                            }
                        }
                    }
                }
            } }
        }
        if (savedInstanceState == null) CrashLog.take(this)?.let { report ->
            PclMsgBox.Builder(this).setTitle("启动器上次异常退出")
                .setMessage("下面是崩溃时的调用栈，复制后发给作者可以更快定位问题。\n\n$report")
                .setNegativeButton("关闭", null)
                .setPositiveButton("复制") { _, _ ->
                    getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("崩溃记录", report))
                    if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show()
                }.show()
        }
        val draft = savedInstanceState?.getStringArrayList("form_values").orEmpty()
        when (savedInstanceState?.getString("form")) {
            FORM_PROFILE -> savedInstanceState.getString("form_id")?.let { editConfiguration(book.profiles.find { p -> p.id == it }, draft, it) }
            FORM_SERVER -> serverForm(draft)
            FORM_DISPLAY -> displayForm(draft.firstOrNull())
            FORM_RENAME -> book.profiles.find { it.id == savedInstanceState.getString("form_id") }?.let { renameForm(it) }
            FORM_MODPACK -> Unit
            FORM_DESCRIBE -> book.profiles.find { it.id == savedInstanceState.getString("form_id") }?.let { describeForm(it) }
        }
    }

    override fun onResume() {
        super.onResume()
        leftByUser = false
        SystemSetup.read(this)
        RustInstallSession.resumed(this)
        window.hideSystemBars()
        PclMusic.onLauncherResume(this)
        fileIo.execute {
            // 系统文件管理器放入的完整版本在返回前台时加入列表，不重复添加手动移除的配置。
            val index = getSharedPreferences("external_versions", MODE_PRIVATE)
            val pending = index.all.keys.filter { GameLayout.installed(gameRoot, it) }
            if (pending.isNotEmpty()) postIfAlive {
                var next = book
                val edit = index.edit()
                for (id in pending.sorted()) {
                    if (next.profiles.none { it.version == id }) {
                        if (next.profiles.size >= ProfileBook.LIMIT) break
                        var name = id.take(40)
                        var n = 2
                        while (next.profiles.any { it.name.equals(name, true) }) name = "${id.take(34)} (${n++})"
                        next = next.put(UiProfile(UUID.randomUUID().toString(), name, id, 2048))
                    }
                    edit.remove(id)
                }
                if (next != book) update(next)
                edit.apply()
            }
            val ready = RuntimeProvision.isReady(this)
            val result = readLastProbe()
            postIfAlive { engineReady = ready; lastProbe = result; redraw() }
            Thread.sleep(400) // 刚从游戏回来时 :game 进程可能还在收尾
            val failure = GameDirs.takeGameFailure(this)
            if (failure != null) reportGameCrash(failure.title, failure.details)
            else GameDirs.takeDeadGame(this)?.let { pid ->
                // 进程消失本身不等于崩溃：划掉最近任务也会杀掉 :game。
                // 仅 logcat 明确记录 native fatal signal/abort 时才生成崩溃报告。
                val logcat = GameDirs.logcatOf(pid)
                val signal = logcat.lineSequence().lastOrNull { "Fatal signal" in it || "Abort message" in it }
                if (hasNativeFatalSignal(logcat) && signal != null) reportNativeGameCrash(pid, signal, logcat)
            }
            loadInstalled()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("tab", tab.name)
        outState.putString("editing", editingId); outState.putString("version_back", versionBack.name)
        editor?.let { f ->
            outState.putString("form", f.kind); outState.putString("form_id", f.profileId)
            outState.putStringArrayList("form_values", ArrayList(f.inputs.map { it.text.toString() }))
        }
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        RustInstallSession.paused(this)
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        PclMusic.onLauncherStop()
    }

    override fun onDestroy() {
        launchScope.cancel()
        if (isFinishing) PclMusic.stop()
        fileIo.shutdownNow(); super.onDestroy()
    }

    // ---------------------------------------------------------------- 第三方（Yggdrasil）登录

    /** 重读第三方账号表（只取摘要）。 */
    private fun refreshThirdParty() {
        fileIo.execute {
            val all = thirdPartyStore.load()
            val summaries = ThirdPartyAccountStore.summaries(all)
            val active = thirdPartyStore.activeId?.takeIf { id -> all.any { it.id == id } } ?: all.firstOrNull()?.id
            val error = thirdPartyStore.lastError
            postIfAlive {
                thirdPartyAccounts = summaries
                thirdPartyActiveId = active
                if (error != null) PclToastHost.push(error, PclToastTheme.Red)
                redraw()
            }
        }
    }

    /**
     * 第三方登录：向填入的认证服务器提交邮箱与密码，成功后保存账号并切到第三方面板。
     *
     * 在单线程池里跑（要联网）；界面通过 [thirdPartyLoggingIn] 显示「正在登录」。
     */
    private fun startThirdPartyLogin(serverRaw: String, email: String, passwordRaw: String, remember: Boolean,
                                     onSuccess: ((ThirdPartyAccount) -> Unit)? = null) {
        if (thirdPartyLoggingIn.value) return
        val server = YggdrasilAuth.normalize(serverRaw)
        if (server == null) {
            notice("无法登录", "认证服务器地址无效。请到「版本设置 → 服务器」填写完整的 Yggdrasil 地址（例如 https://littleskin.cn/api/yggdrasil）。")
            return
        }
        thirdPartyLoggingIn.value = true
        redraw()
        fileIo.execute {
            try {
                val session = YggdrasilAuth.login(server, email, passwordRaw)
                // 服务器名称来自当前版本的「服务器」设置；没填就用地址本身。
                val configuredName = book.active?.let { p ->
                    runCatching { VersionSettings.read(this, p.version).authName }.getOrDefault("")
                }.orEmpty().trim()
                val name = configuredName.ifEmpty { server }
                val account = ThirdPartyAccount(
                    id = java.util.UUID.randomUUID().toString(),
                    server = server,
                    serverName = name,
                    email = email.trim(),
                    // 用户没勾「记住密码」时留空：下次只能重新输入，令牌仍会保存。
                    password = if (remember) passwordRaw else "",
                    accessToken = session.accessToken,
                    clientToken = session.clientToken,
                    name = session.name,
                    uuid = session.uuid,
                )
                val existing = thirdPartyStore.load()
                val merged = (listOf(account) + existing.filterNot { it.server == server && it.email.equals(account.email, true) })
                    .take(ThirdPartyAccountStore.LIMIT)
                val error = thirdPartyStore.save(merged, account.id)
                postIfAlive {
                    thirdPartyLoggingIn.value = false
                    store.localMode = false
                    refreshThirdParty()
                    if (error != null) notice("已登录，但没能保存", "$error\n\n本次可用，下次打开需要重新登录。")
                    else PclToastHost.push("已登录：${account.name}", PclToastTheme.Green)
                    // 登录完接着启动（PCL2 的登录就在启动流程里，登录成功即继续）。
                    onSuccess?.invoke(account)
                }
            } catch (e: Throwable) {
                if (e is InterruptedException) Thread.currentThread().interrupt()
                val text = if (e is YggdrasilException) e.message else YggdrasilAuth.explain(e)
                postIfAlive {
                    thirdPartyLoggingIn.value = false
                    redraw()
                    notice("第三方登录失败", text ?: "登录失败，请稍后重试。")
                }
            }
        }
    }

    /**
     * 第三方登录并继续启动。
     *
     * 对齐 PCL2：`McLaunchStart` 把登录放在启动流程的 `McLoginLoader` 里，
     * 点「启动游戏」时才拿页面上的邮箱密码去登录，登录成功即继续启动。
     *
     * 登录过程显示在**启动进度页**的「当前步骤」里（PCL2 的 `LabLaunchingStage`），
     * 而不是弹一个对话框把进度页盖住。
     */
    private fun startThirdPartyAndLaunch(server: String, email: String, password: String, remember: Boolean) {
        if (launchJob?.isCompleted == false) return
        val profile = book.active ?: run { openEngine(EngineActivity.PAGE_ENGINE); return }
        val settings = VersionSettings.read(this, profile.version)
        if (!settings.login.thirdParty) {
            launchGame()
            return
        }
        tab = Tab.HOME
        redraw()
        launchingName = profile.name
        launchingHint = pickLaunchTip()
        launchingAccount = settings.authName.trim().ifEmpty { "第三方登录" }
        launching.value = LaunchProgress(phase = LaunchPhase.ACCOUNT, detail = "登录")
        val job = launchScope.launch(start = CoroutineStart.LAZY) {
            // 局部标记：不能靠 pendingProfileChoice 判断，因为它是在 postIfAlive 里赋值的，
            // finally 可能先于那次投递执行，会把进度页错误地收掉。
            var waitingForProfileChoice = false
            try {
                // ---- 账号：登录阶段显示在进度页的「当前步骤」里。
                val account = withContext(Dispatchers.IO) {
                    loginThirdPartyForLaunch(server, email, password, remember)
                }
                // ---- 接着走正式的启动步骤（同一个协程，进度页不会被中途关掉）。
                runLaunchSteps(profile, account, null, null, store.displayName)
            } catch (e: CancellationException) {
                throw e
            } catch (e: MultipleProfilesException) {
                // 多角色：**保持在启动页**上弹选择框（PCL2 的登录本来就在启动流程里，
                // 选角色只是流程中的一步，不该退回登录页）。选完继续。
                waitingForProfileChoice = true
                postIfAlive {
                    pendingProfileChoice = e
                    pendingProfileContext = PendingThirdPartyLaunch(server, email, password, remember, profile)
                }
            } catch (e: Exception) {
                postIfAlive {
                    launching.value = null
                    notice("第三方登录失败", YggdrasilAuth.explain(e))
                }
            } finally {
                // 等待用户选角色时不能收掉进度页——那时流程还没结束。
                if (!waitingForProfileChoice) launching.value = null
            }
        }
        launchJob = job
        job.start()
    }

    /** 选完角色后收尾：保存账号并继续启动。 */
    private fun finishThirdPartyLaunch(
        choice: MultipleProfilesException,
        picked: YggdrasilProfile,
        context: PendingThirdPartyLaunch,
    ) {
        fileIo.execute {
            val session = runCatching { YggdrasilAuth.loginWithProfile(choice, picked) }
                .getOrElse { error ->
                    postIfAlive {
                        launching.value = null
                        notice("选择角色失败", YggdrasilAuth.explain(error))
                    }
                    return@execute
                }
            val account = runCatching {
                saveThirdPartyAccount(session, context.server, context.email, context.password, context.remember)
            }
            postIfAlive {
                account.onSuccess { saved ->
                    launchScope.launch {
                        launchingName = context.profile.name
                        launchingHint = pickLaunchTip()
                        launchingAccount = saved.serverName
                        launching.value = LaunchProgress(phase = LaunchPhase.ACCOUNT, detail = "登录")
                        try {
                            runLaunchSteps(context.profile, saved, null, null, store.displayName)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            notice("启动准备失败", redactGameDiagnostics(e.message ?: "启动准备失败。"))
                        } finally {
                            launching.value = null
                        }
                    }
                }.onFailure {
                    launching.value = null
                    notice("第三方登录失败", YggdrasilAuth.explain(it))
                }
            }
        }
    }

    /**
     * 启动流程里的第三方登录：认证 → 保存账号 → 返回可用会话。
     *
     * 只做认证与落盘，不碰界面状态；界面由调用方在主线程更新。
     */
    private fun loginThirdPartyForLaunch(serverRaw: String, email: String, passwordRaw: String,
                                         remember: Boolean): ThirdPartyAccount {
        val server = YggdrasilAuth.normalize(serverRaw)
            ?: throw YggdrasilException("认证服务器地址无效。请到「版本设置 → 服务器」填写完整的 Yggdrasil 地址。")
        val session = YggdrasilAuth.login(server, email, passwordRaw)
        return saveThirdPartyAccount(session, server, email, passwordRaw, remember)
    }

    /** 把一次成功的认证落盘，返回保存后的账号。 */
    private fun saveThirdPartyAccount(session: YggdrasilSession, server: String, email: String,
                                      passwordRaw: String, remember: Boolean): ThirdPartyAccount {
        // 服务器名称来自当前版本的「服务器」设置；没填就用地址本身。
        val configuredName = book.active?.let { p ->
            runCatching { VersionSettings.read(this, p.version).authName }.getOrDefault("")
        }.orEmpty().trim()
        val account = ThirdPartyAccount(
            id = java.util.UUID.randomUUID().toString(),
            server = server,
            serverName = configuredName.ifEmpty { server },
            email = email.trim(),
            // 用户没勾「记住密码」时留空：下次只能重新输入，令牌仍会保存。
            password = if (remember) passwordRaw else "",
            accessToken = session.accessToken,
            clientToken = session.clientToken,
            name = session.name,
            uuid = session.uuid,
        )
        val existing = thirdPartyStore.load()
        val merged = (listOf(account) + existing.filterNot { it.server == server && it.email.equals(account.email, true) })
            .take(ThirdPartyAccountStore.LIMIT)
        val error = thirdPartyStore.save(merged, account.id)
        postIfAlive {
            store.localMode = false
            refreshThirdParty()
            if (error != null) notice("已登录，但没能保存", "$error\n\n本次可用，下次打开需要重新登录。")
            else PclToastHost.push("已登录：${account.name}", PclToastTheme.Green)
        }
        return account
    }

    /**
     * 启动前校验第三方令牌；被服务端拒绝时用保存的密码重新登录。
     *
     * @return 刷新成功时返回更新后的账号（已落盘），令牌仍有效时返回原账号；
     *         需要重新输密码时抛 [YggdrasilException]，由调用方转成提示。
     */
    private fun renewThirdParty(saved: ThirdPartyAccount): ThirdPartyAccount? {
        val store = thirdPartyStore
        // 1. 令牌还有效就直接用。
        val valid = runCatching { YggdrasilAuth.validate(saved.server, saved.accessToken, saved.clientToken) }
            .getOrElse { return saved } // 网络问题不阻断启动，让游戏自己去握手。
        if (valid) return saved
        // 2. 令牌被拒：先用 refresh 换新令牌。
        val refreshed = runCatching { YggdrasilAuth.refresh(saved.server, saved.accessToken, saved.clientToken) }
            .getOrNull()
        val session = refreshed ?: run {
            // 3. refresh 也不行，只能退回邮箱 + 密码；没存密码就只能让用户重来。
            if (saved.password.isEmpty()) {
                throw YggdrasilException("登录状态已失效，需要重新输入密码。请到首页重新登录后再启动。")
            }
            YggdrasilAuth.login(saved.server, saved.email, saved.password)
        }
        val updated = saved.copy(
            accessToken = session.accessToken,
            clientToken = session.clientToken,
            name = session.name.ifEmpty { saved.name },
            uuid = session.uuid.ifEmpty { saved.uuid },
        )
        val all = store.load().map { if (it.id == updated.id) updated else it }
        store.save(all, store.activeId ?: updated.id)
        return updated
    }

    // ---------------------------------------------------------------- 正版登录

    /** 从加密存储重读账号表（只取摘要，令牌留在存储里）。 */
    private fun refreshAccounts() {
        fileIo.execute {
            val all = accounts.load()
            val summaries = MicrosoftAccountStore.summaries(all)
            val active = accounts.activeId?.takeIf { id -> all.any { it.id == id } } ?: all.firstOrNull()?.id
            val error = accounts.lastError
            postIfAlive {
                microsoftAccounts = summaries
                microsoftActiveId = active
                // 从没登录过正版、也没亲手选过登录方式：默认落在「离线」。
                // 否则老用户按「启动游戏」会先被弹一个正版登录框，白白挡住原有启动路径。
                if (!store.localModeChosen && all.isEmpty()) store.localMode = true
                if (error != null) PclToastHost.push(error, PclToastTheme.Red)
                redraw()
            }
        }
    }

    /**
     * 设备码登录。整个流程在单线程池里跑（有轮询等待，不能占 UI 线程），
     * 进度通过 [microsoftLogin] 反映到界面。
     */
    private fun startMicrosoftLogin() {
        if (microsoftLogin.value != null) return
        if (!MicrosoftAuth.isConfigured) {
            notice(
                "无法登录",
                "此构建没有配置微软客户端 ID，正版登录不可用。\n\n" +
                    "请把 Azure 应用注册的客户端 ID 写入工程根目录的 .oauth_client_id.txt" +
                    "（或设置环境变量 OAUTH_CLIENT_ID）后重新构建。",
            )
            return
        }
        val attempt = ++microsoftAttempt
        fun updateLogin(block: () -> Unit) {
            postIfAlive { if (attempt == microsoftAttempt) block() }
        }
        microsoftLogin.value = MicrosoftLoginStep.DEVICE_CODE
        redraw()
        fileIo.execute {
            try {
                val code = MicrosoftAuth.fetchDeviceCode()
                if (attempt != microsoftAttempt) return@execute
                updateLogin {
                    microsoftVerificationUrl = code.verificationUrl
                    deviceCodeCopied = copyLoginCode(code.userCode)
                    microsoftDeviceCode.value = code.userCode
                    microsoftLogin.value = MicrosoftLoginStep.WAIT_AUTHORIZE
                    redraw()
                    openUrlInternal(code.verificationUrl)
                }
                val token = MicrosoftAuth.pollToken(code) { attempt != microsoftAttempt }
                updateLogin {
                    // 令牌已拿到：设备码没用了，立刻从界面与内存里清掉。
                    microsoftDeviceCode.value = null
                    microsoftVerificationUrl = null
                    microsoftLogin.value = MicrosoftLoginStep.XBL
                    redraw()
                }
                val account = MicrosoftAuth.authenticate(token.accessToken, token.refreshToken) { step ->
                    updateLogin { microsoftLogin.value = step; redraw() }
                }
                if (attempt != microsoftAttempt) return@execute
                updateLogin { microsoftLogin.value = MicrosoftLoginStep.SAVING; redraw() }
                val saved = accounts.load().filterNot { it.uuid == account.uuid || it.id == account.id }
                // 同一账号重复登录时替换旧记录，位置保持在最前。
                val saveError = accounts.save((listOf(account) + saved).take(MicrosoftAccountStore.LIMIT), account.id)
                updateLogin {
                    microsoftLogin.value = null
                    microsoftDeviceCode.value = null
                    // 主动登录成功 = 明确选择了正版方式，这个值会落盘，
                    // 以后 refreshAccounts 就不会再把没登录过的用户默认切成离线。
                    store.localMode = false
                    refreshAccounts()
                    when {
                        // 登录本身已经成功（令牌都拿到了），只是没能存下来 —— 如实说明，别让用户以为登录失败。
                        saveError != null -> notice(
                            "已登录，但没能保存",
                            "${account.name} 的登录已经成功，但启动器无法把凭据保存到本机，下次打开需要重新登录。\n\n$saveError",
                        )
                        else -> PclToastHost.push("已登录：${account.name}", PclToastTheme.Green)
                    }
                }
            } catch (e: Throwable) {
                if (e is InterruptedException) Thread.currentThread().interrupt()
                val cancelled = attempt != microsoftAttempt || (e is MicrosoftLoginException &&
                    e.reason == MicrosoftLoginException.Reason.CANCELLED)
                val text = if (cancelled) null else MicrosoftAuth.explain(e)
                updateLogin {
                    microsoftLogin.value = null
                    microsoftDeviceCode.value = null
                    microsoftVerificationUrl = null
                    redraw()
                    when {
                        cancelled -> PclToastHost.push("已取消登录", PclToastTheme.Blue)
                        text != null -> notice("登录失败", text)
                    }
                }
            }
        }
    }

    private fun copyLoginCode(code: String): Boolean {
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return false
        return try {
            clipboard.setPrimaryClip(ClipData.newPlainText("设备代码", code))
            true
        } catch (_: SecurityException) {
            false
        }
    }

    private fun cancelMicrosoftLoginInternal() {
        if (microsoftLogin.value == null) return
        microsoftAttempt++
        microsoftVerificationUrl = null
        microsoftLogin.value = null
        microsoftDeviceCode.value = null
        redraw()
    }

    private fun openUrlInternal(url: String) {
        OpenConfirmation.link(this, "微软账号登录", url) {
            notice("无法打开浏览器", "请手动打开下面的地址并输入设备代码：\n\n$url")
        }
    }

    /** 先校验所选账号，再补全基础文件；全部准备完成才启动游戏。 */
    private fun launchGame(server: String? = null, pendingThirdParty: ThirdPartyAccount? = null, world: String? = null) {
        // [continuing] 为 true 表示这是「登录完成后接着启动」：此时外层登录协程还在跑，
        // launchJob 未完成，不能被「已在启动中」的检查挡回去。
        val continuing = pendingThirdParty != null
        if (!continuing && launchJob?.isCompleted == false) return
        val profile = book.active ?: run { openEngine(EngineActivity.PAGE_ENGINE); return }
        val settings = VersionSettings.read(this, profile.version)
        val rule = settings.login
        if (profile.version == RustGame.VERSION) {
            if (server != null && !VersionOptions.validServer(server)) return notice("无法连接", "服务器地址或端口无效。")
            if (RustInstallSession.active != null) return notice("正在安装", "请等待右下角下载任务完成。")
            if (!rule.thirdParty) {
                if (RustPlayer.useMicrosoft(rule, store.localMode) && microsoftActiveId == null) startMicrosoftLogin()
                else startActivity(RustLaunchActivity.intent(this, server, settings.autoServer, world))
                return
            }
        }
        // 第三方登录：走 Yggdrasil 账号，不再混用正版/离线。
        // 刚登录完就启动时，账号还没进摘要列表，所以由 [pendingThirdParty] 带进来。
        var thirdParty: ThirdPartyAccount? = pendingThirdParty
        if (thirdParty == null && rule.thirdParty) {
            // 从加密存储取完整账号（含令牌），摘要里没有令牌。
            val id = thirdPartyActiveId
            if (id != null) thirdParty = thirdPartyStore.load().firstOrNull { it.id == id }
        }
        if (profile.version == RustGame.VERSION && thirdParty?.server != YggdrasilAuth.normalize(settings.authServer)) {
            thirdParty = null
        }
        val offline = if (rule.thirdParty) {
            thirdParty == null
        } else {
            rule == LoginRule.OFFLINE_ONLY || (rule != LoginRule.MICROSOFT_ONLY && store.localMode)
        }
        val accountId = if (rule.thirdParty || offline) null else microsoftActiveId
        if (rule.thirdParty && thirdParty == null && (profile.version == RustGame.VERSION || thirdPartyAccounts.isEmpty())) {
            tab = Tab.HOME
            redraw()
            notice("需要第三方账号", "「${profile.name}」要求第三方登录，但还没有登录账号。\n\n" +
                "请先在首页填写认证服务器的邮箱与密码登录" +
                (if (settings.authRegister.isNotBlank()) "，或点「注册账号」在服务器网站注册。" else "。"))
            return
        }
        if (!rule.thirdParty && !offline && accountId == null) {
            tab = Tab.HOME
            redraw()
            startMicrosoftLogin()
            return
        }
        val displayName = store.displayName
        tab = Tab.HOME
        redraw()
        launchingName = profile.name
        launchingHint = pickLaunchTip()
        launchingAccount = when {
            thirdParty != null -> thirdParty.serverName
            accountId != null -> "正版验证"
            else -> "验证方式"
        }
        launching.value = LaunchProgress(phase = LaunchPhase.ACCOUNT, detail = "初始化")
        val job = launchScope.launch(start = CoroutineStart.LAZY) {
            try {
                runLaunchSteps(profile, thirdParty, accountId, server, displayName, world)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 账号类失败（正版令牌失效、第三方令牌失效）单独归类，给「去登录」入口。
                val accountError = e is MicrosoftLoginException || e is YggdrasilException
                val message = if (accountError) {
                    if (e is YggdrasilException) e.message else MicrosoftAuth.explain(e)
                } else {
                    redactGameDiagnostics(e.message ?: "启动准备失败。")
                }
                PclMsgBox.Builder(this@MainActivity).setTitle(if (accountError) "账号验证失败" else "游戏文件检查失败")
                    .setMessage(message)
                    .setNegativeButton("关闭", null)
                    .setPositiveButton(if (accountError) "去登录" else "去下载") { _, _ ->
                        if (accountError) startMicrosoftLogin() else actions.navigate(Tab.DOWNLOAD)
                    }.show()
            } finally {
                launching.value = null
            }
        }
        launchJob = job
        job.start()
    }

    /**
     * 启动流程的正式步骤：校验账号 → 补全游戏文件 → 启动游戏。
     *
     * 抽出来是为了让「第三方登录 → 继续启动」能在**同一个协程**里连着跑：
     * 否则登录协程结束时会把进度页关掉，后面启动的进度就看不到了。
     */
    private suspend fun runLaunchSteps(
        profile: UiProfile,
        thirdParty: ThirdPartyAccount?,
        accountId: String?,
        server: String?,
        displayName: String,
        world: String? = null,
    ) {
        if (profile.version == RustGame.VERSION) {
            check(RustInstallSession.active == null) { "请等待 Rust 版安装完成。" }
            val selected = checkNotNull(thirdParty) { "请先登录皮肤站账号。" }
            val options = VersionSettings.read(this@MainActivity, profile.version)
            check(options.login.thirdParty && selected.server == YggdrasilAuth.normalize(options.authServer)) {
                "认证服务器已变化，请重新选择账号。"
            }
            withContext(Dispatchers.IO) {
                check(thirdPartyStore.load().any { it.id == selected.id }) { "账号未保存，请重新登录皮肤站。" }
                renewThirdParty(selected)
                thirdPartyStore.activeId = selected.id
            }
            startActivity(RustLaunchActivity.intent(this@MainActivity, server, options.autoServer, world))
            return
        }
        if (accountId != null) {
            launching.value = LaunchProgress(LaunchPhase.ACCOUNT, "登录")
            runInterruptible(Dispatchers.IO) { GameSession.ensure(this@MainActivity, accountId) }
        }
        // 第三方账号：先问服务端令牌还有效吗；失效就用保存的密码重登一次。
        if (thirdParty != null) {
            launching.value = LaunchProgress(LaunchPhase.ACCOUNT, "登录")
            // 抛 YggdrasilException 表示必须重新输密码，由调用方转成提示。
            withContext(Dispatchers.IO) { renewThirdParty(thirdParty) }
        }
        launching.value = LaunchProgress(LaunchPhase.FILES, "检查游戏完整性", step = 1, totalSteps = 3)
        if (!VersionSettings.read(this@MainActivity, profile.version).applyTo(LaunchSettings.read(this@MainActivity)).skipCheck) {
            LaunchPreparation.checkAndRepair(this@MainActivity, profile.version) {
                launching.value = it.copy(step = 1, totalSteps = 3)
            }
        } else {
            withContext(Dispatchers.IO) { GameLayout.resolve(GameLayout.root(this@MainActivity), profile.version) }
        }
        launching.value = LaunchProgress(LaunchPhase.LAUNCH, "启动游戏", step = 3, totalSteps = 3)
        val memory = withContext(Dispatchers.IO) { LaunchSettings.memoryFor(this@MainActivity, profile.memoryMiB) }
        currentCoroutineContext().ensureActive()
        PclMusic.onGameStart(this@MainActivity)
        val game = if (thirdParty != null) GameActivity.thirdPartyIntent(
            this@MainActivity, profile.version, memory, displayName, server, thirdParty.id,
        ) else GameActivity.intent(this@MainActivity, profile.version, memory, displayName, server, accountId)
        if (world != null) game.putExtra(WorldQuickPlay.EXTRA, world)
        startActivity(game)
    }

    private fun cancelLaunch() {
        if (launching.value == null) return
        launchJob?.cancel()
        launching.value = null
        PclToastHost.push("已取消启动！", PclToastTheme.Blue)
    }

    /** 已确认 logcat 出现 native fatal signal 后生成诊断；单纯进程被杀不调用。 */
    private fun reportNativeGameCrash(pid: Int, signal: String, logcat: String) {
        reportGameCrash("游戏异常退出", "游戏进程发生 native fatal signal。\n${signal.take(240)}", logcat)
    }

    private fun reportGameCrash(title: String, details: String, nativeOutput: String = "") {
        postIfAlive { PclToastHost.push("检测到 Minecraft 出现错误，错误分析已开始……", PclToastTheme.Red) }
        val log = GameDirs.launchLog(this)
        val full = if (log.length() > GameLogFormat.LOCAL_BYTES) FullGameOutput(log, nativeOutput) else null
        val output = runCatching { GameLogFormat.preview(log) }.getOrDefault("")
        PluginEvents.emit("game.crashed")
        val safeDetails = redactGameDiagnostics(details)
        val safeOutput = redactGameDiagnostics(listOf(output, nativeOutput).filter { it.isNotBlank() }.joinToString("\n\n"))
        val report = GameErrorReport(describeGameError(title, safeDetails, safeOutput), safeOutput, full)
        postIfAlive {
            viewingGameOutput = false
            gameError = report
        }
    }

    private fun openEngine(page: String) {
        val p = book.active
        startActivity(Intent(this, EngineActivity::class.java).putExtra("page", page)
            .putExtra("profileName", p?.name).putExtra("versionId", p?.version).putExtra("memoryMiB", p?.let { LaunchSettings.memoryFor(this, it.memoryMiB) } ?: 512))
    }

    private fun readLastProbe(): String? {
        val id = getSharedPreferences("engine_screen", MODE_PRIVATE).getString("run", null)?.takeIf(ProbeEvidence::validId) ?: return null
        val dir = ProbeEvidence.directory(noBackupFilesDir, id)
        val receipt = ProbeEvidence.read(dir, "java-result")?.let { ProbeEvidence.validResult(id, it) }
        val exit = ProbeEvidence.read(dir, "exit")?.trim()?.toIntOrNull()
        return when {
            receipt != null && exit == 0 -> "Java 自检通过 · $receipt"
            receipt != null && exit == null -> "已收到 Java 回执，尚未确认 JLI 正常返回。"
            receipt != null -> "Java 已运行，但 JLI 未正常返回（返回值 $exit）。"
            exit != null -> "自检未通过：没有匹配的 Java 回执（返回值 $exit）。"
            else -> "尚未收到本次 Java 自检的回执。打开内置引擎查看详情。"
        }
    }

    private fun redraw() {
        val status = when (engineReady) { true -> "本机运行时已安装"; false -> "未检测到就绪的运行时"; null -> "正在检查运行时…" }
        desk.value = DeskState(tab, book.profiles, book.activeId, store.uiScale, store.homePanelOnRight, status, store.runtime?.summary,
            Build.SUPPORTED_ABIS.firstOrNull() ?: "未知 ABI", servers.entries, store.localMode, store.displayName, lastProbe,
            gameDir = gameRoot.path, installed = installed, editingId = editingId,
            versionBack = versionBack, launchLog = launchLog, offlineNames = store.offlineNames, versionToken = versionToken,
            microsoftAccounts = microsoftAccounts, microsoftActiveId = microsoftActiveId,
            thirdParty = ThirdPartyUiState(
                accounts = thirdPartyAccounts,
                activeId = thirdPartyActiveId,
                loggingIn = thirdPartyLoggingIn.value,
            ),
            microsoftLogin = microsoftLogin.value, microsoftDeviceCode = microsoftDeviceCode.value)
    }

    private fun refreshInstalled() { redraw(); fileIo.execute { loadInstalled() } }

    /** 在后台线程读各版本的 json 概要与最近一次启动日志尾部。 */
    private fun loadInstalled() {
        val root = GameLayout.root(this)
        val rustReady = RustGame.ready(RustGame.home(this))
        val infos = book.profiles.map { it.version }.distinct().filterNot { it == RustGame.VERSION }
            .associateWith { InstalledInfo.read(root, it) } +
            (RustGame.VERSION to InstalledInfo(RustGame.VERSION, rustReady, "26.3", null, null))
        val log = runCatching {
            GameDirs.launchLog(this).takeIf { it.isFile && it.length() > 0 }?.let { f ->
                java.io.RandomAccessFile(f, "r").use { raf ->
                    val start = (raf.length() - 6000).coerceAtLeast(0); raf.seek(start)
                    val bytes = ByteArray((raf.length() - start).toInt()); raf.readFully(bytes)
                    String(bytes, Charsets.UTF_8).lines().filter { it.isNotBlank() }.takeLast(30).joinToString("\n")
                }
            }
        }.getOrNull()
        postIfAlive {
            installed = infos
            launchLog = log
            if (rustReady && !store.rustRemoved && book.profiles.none { it.version == RustGame.VERSION }) {
                update(book.withRust(select = false))
            } else redraw()
        }
    }

    /** 安装完成的版本自动成为一个版本配置并设为当前；同版本已有配置时只切换过去。 */
    private fun registerInstalled(version: String) {
        book.profiles.firstOrNull { it.version == version }?.let { update(book.select(it.id)); return }
        var name = version.take(40)
        var n = 2
        while (book.profiles.any { it.name.equals(name, ignoreCase = true) }) name = "${version.take(36)} (${n++})"
        val profile = UiProfile(java.util.UUID.randomUUID().toString(), name, version, 2048)
        val error = book.validationError(profile)
        if (error != null) { notice("版本已安装", "「$version」已下载完成，但未能添加配置：$error"); return }
        update(book.put(profile).select(profile.id))
    }

    private fun update(next: ProfileBook) {
        val newVersions = next.profiles.any { it.version !in installed }
        val changed = next.activeId != book.activeId
        book = next; store.saveBook(next); redraw()
        if (changed) PluginEvents.emit("version.changed")
        if (newVersions) fileIo.execute { loadInstalled() }
    }
    private fun leaveVersion(id: String) { if (editingId == id) { editingId = null; if (tab == Tab.VERSION) tab = versionBack } }

    private fun renameForm(p: UiProfile) {
        val form = Form(FORM_RENAME, p.id)
        val field = form.field("实例名（只改列表里的显示名，不改版本文件夹）", p.name, InputType.TYPE_CLASS_TEXT, 40, p.version)
        form.show("修改实例名") {
            val next = p.copy(name = field.text.toString())
            val error = book.validationError(next)
            if (error == null) { update(book.put(next)); true } else invalid(field, error)
        }
    }

    private fun describeForm(p: UiProfile) {
        val form = Form(FORM_DESCRIBE, p.id)
        val current = VersionSettings.read(this, p.version)
        val field = form.field("实例描述（显示在版本列表的第二行）", current.description, InputType.TYPE_CLASS_TEXT, 80, "留空则显示游戏与加载器版本")
        form.show("修改实例描述") {
            VersionSettings.write(this, p.version, VersionSettings.read(this, p.version).copy(description = field.text.toString().trim()))
            versionToken++; redraw(); true
        }
    }
    private fun updateServers(next: ServerBook) { servers = next; store.servers = next; redraw() }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).roundToInt()
    private fun notice(title: String, text: String) { PclMsgBox.Builder(this).setTitle(title).setMessage(text).setPositiveButton("确定", null).show() }
    private fun invalid(field: EditText, message: String): Boolean {
        field.requestFocus()
        (field.tag as? TextView)?.apply { text = message; visibility = View.VISIBLE } ?: run { field.error = message }
        return false
    }

    private inner class Form(val kind: String, val profileId: String? = null) {
        val inputs = mutableListOf<EditText>()
        private val body = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        /** PCL MyMsgInput：正文 + MyTextBox，校验失败时下方红字。 */
        fun field(label: String, value: String, type: Int, max: Int, example: String): EditText {
            val ctx = this@MainActivity
            val caption = PclMsgForm.label(ctx, label)
            body.addView(caption, PclMsgForm.labelParams(ctx))
            val input = EditText(ctx).apply {
                inputType = type; setSingleLine(); id = View.generateViewId(); hint = example
                filters = arrayOf(InputFilter.LengthFilter(max)); setText(value)
                PclMsgForm.style(this)
            }
            caption.labelFor = input.id; body.addView(input, PclMsgForm.inputParams(ctx)); inputs += input
            val err = PclMsgForm.error(input)
            body.addView(err, PclMsgForm.errorParams(ctx)); input.tag = err
            return input
        }
        fun show(title: String, onDismiss: () -> Unit = {}, positive: String = "保存", save: () -> Boolean) {
            editor = this
            val dialog = PclMsgBox.Builder(this@MainActivity).setTitle(title)
                .setView(ScrollView(this@MainActivity).apply { addView(body) }).setNegativeButton("取消", null).setPositiveButton(positive, null).create()
            dialog.setOnDismissListener { if (editor === this) editor = null; onDismiss() }
            dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            dialog.show()
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener { if (save()) dialog.dismiss() }
        }
    }

    private fun editConfiguration(p: UiProfile?, draft: List<String> = emptyList(), id: String = p?.id ?: UUID.randomUUID().toString()) {
        val form = Form(FORM_PROFILE, id)
        val name = form.field("配置名称", draft.getOrNull(0) ?: p?.name.orEmpty(), InputType.TYPE_CLASS_TEXT, 40, "例如：我的生存世界")
        val version = form.field("游戏版本 ID", draft.getOrNull(1) ?: p?.version ?: "1.21.1", NO_SUGGEST, 80, "例如：1.21.1")
        val memory = form.field("版本独立内存（MiB）", draft.getOrNull(2) ?: (p?.memoryMiB ?: 0).toString(), InputType.TYPE_CLASS_NUMBER, 5, "0 = 跟随「设置 → 启动」；或 256–16384")
        form.show(if (book.profiles.any { it.id == id }) "版本设置" else "新建版本配置") {
            val next = UiProfile(id, name.text.toString(), version.text.toString(), memory.text.toString().toIntOrNull() ?: -1)
            val error = book.validationError(next)
            if (error == null) { update(book.put(next)); true }
            else invalid(when { error.startsWith("版本") -> version; error.startsWith("内存") -> memory; else -> name }, error)
        }
    }

    private fun serverForm(draft: List<String> = emptyList()) {
        val form = Form(FORM_SERVER)
        val name = form.field("服务器名称", draft.getOrNull(0).orEmpty(), InputType.TYPE_CLASS_TEXT, 40, "例如：好友的服务器")
        val address = form.field("域名或 IP（可带端口）", draft.getOrNull(1).orEmpty(), NO_SUGGEST, 320, "例如：play.example.org:25565")
        form.show("添加服务器地址") {
            try { updateServers(servers.add(name.text.toString(), address.text.toString())); true }
            catch (e: IllegalArgumentException) {
                val reason = e.message ?: "地址格式无效。"
                invalid(if (reason.startsWith("昵称")) name else address, reason)
            }
        }
    }

    private fun displayForm(draft: String? = null) {
        val form = Form(FORM_DISPLAY)
        val field = form.field("仅用于界面显示，不是登录凭证", draft ?: store.displayName, InputType.TYPE_CLASS_TEXT, 32, DEFAULT_DISPLAY_NAME)
        form.show("本地显示名") {
            val name = cleanDisplayName(field.text.toString())
            if (name == null) invalid(field, "请输入 1–32 个字符，不含控制符。")
            else { store.displayName = name; redraw(); true }
        }
    }

    @Suppress("DEPRECATION")
    private fun pick(request: Int) {
        val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        try { startActivityForResult(picker, request) }
        catch (_: ActivityNotFoundException) { notice("无法选择文件", "系统没有可用的文档选择器。") }
    }
    @Deprecated("系统文档选择器的返回结果")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode !in setOf(PICK_RUNTIME, PICK_PROFILES, PICK_MODPACK) || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) { notice("文件无法读取", "请通过系统文档选择器选择文件。"); return }
        fileIo.execute {
            try {
                val stream = contentResolver.openInputStream(uri) ?: throw IOException("无法打开所选文件。")
                if (requestCode == PICK_RUNTIME) {
                    val result = stream.use { ReleaseReader.bounded(it)?.let(ReleaseReader::inspect) }
                    postIfAlive {
                        if (result == null) notice("不是有效的 Java release 文件", "需要 JAVA_VERSION 和 OS_ARCH 两个字段，文件不得超过 64 KiB；原有记录未更改。")
                        else { store.runtime = result; redraw(); notice("已读取 Java 元数据", "${result.summary}\n\n未安装或执行该运行时。") }
                    }
                } else if (requestCode == PICK_PROFILES) {
                    val list = stream.use(ProfileImport::read)
                    postIfAlive { chooseImported(list) }
                } else {
                    if (ModpackSession.running || InstallSession.running) throw IOException("已有安装任务正在进行，请完成后再导入。")
                    val copied = File(cacheDir, "modpack-import-${UUID.randomUUID()}.zip")
                    try {
                    stream.use { input -> copied.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024); var total = 0L
                        while (true) {
                            val count = input.read(buffer); if (count < 0) break
                            total += count
                            if (total > 512L * 1024 * 1024) throw IOException("整合包文件超过 512 MiB。")
                            output.write(buffer, 0, count)
                        }
                    } }
                    if (copied.length() == 0L) { copied.delete(); throw IOException("整合包文件为空。") }
                    if (ModpackSession.running || InstallSession.running) { copied.delete(); throw IOException("已有安装任务正在进行。") }
                    val parsed = ModpackArchive.parse(copied)
                    postIfAlive {
                        if (parsed.format != ParsedModpack.Format.MODRINTH && parsed.format != ParsedModpack.Format.CURSEFORGE) {
                            copied.delete(); notice("暂不支持此整合包格式", "目前可导入 Modrinth mrpack 与 CurseForge manifest 整合包。")
                        } else if (ModpackSession.running || InstallSession.running) {
                            copied.delete(); notice("文件未导入", "已有安装任务正在进行。")
                        } else {
                            ModpackSession.start(this, ModpackRequest(null, source = SystemSetup.ensureLoaded(this).gameDownloadSource.toDownloadSource(), localArchive = copied, displayName = parsed.name))
                        }
                    }
                    } catch (e: Exception) {
                        copied.delete()
                        throw e
                    }
                }
            } catch (e: Exception) { postIfAlive { notice("文件未导入", e.message ?: "文件无法读取或格式不正确。") } }
        }
    }
    private fun postIfAlive(block: () -> Unit) { runOnUiThread { if (!isFinishing && !isDestroyed) block() } }
    private fun chooseImported(list: List<UiProfile>) {
        if (list.isEmpty()) { notice("没有可导入的配置", "请选择包含有效 lastVersionId 的 launcher_profiles.json 文件。"); return }
        PclMsgBox.Builder(this).setTitle("选择配置 · 只读导入")
            .setItems(list.map { "${it.name}  ·  ${it.version}" }.toTypedArray()) { _, i -> editConfiguration(list[i]) }
            .setNegativeButton("取消", null).show()
    }

    private companion object {
        const val FORM_PROFILE = "profile"; const val FORM_SERVER = "server"; const val FORM_DISPLAY = "display"
        const val FORM_RENAME = "rename"; const val FORM_DESCRIBE = "describe"; const val FORM_MODPACK = "modpack"
        const val PICK_RUNTIME = 61; const val PICK_PROFILES = 62; const val PICK_MODPACK = 63
        const val NO_SUGGEST = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }
}
