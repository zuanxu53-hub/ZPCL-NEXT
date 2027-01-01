# ZPCL NEXT 插件开发手册 · API 6

[API 6 动态界面入口](V6.md) 介绍顶栏、设置侧栏和首页组件。可导入 Waypoints-V6.zplug 试用，源码在 demo-v6。旧版插件仍然可用。

## API 5 开发资料

**从 [V5 快速入门](V5.md) 开始。** 导入 Toolkit-V5.zplug 即可试用游戏工具箱。V5 同时兼容下方旧协议示例。

## API 4.1 兼容说明

## 游戏启动联动

在「设置 → 其他 → 插件管理」导入 OpenBili.zplug，同意安装并启用。每次新启动 Java 或 Rust 游戏时，启动器先询问是否打开哔哩哔哩首页。确认后系统会使用关联应用或浏览器，取消则留在游戏中。切换应用可能暂停游戏。返回游戏、恢复已有窗口和 Rust 安装预处理不会触发。停用或卸载即可关闭。

参考 demo-bilibili。清单保留 "api":4，添加 "links":["https://www.bilibili.com/"] 和 "onGameStart":0。后者是从零开始的链接序号，仅支持清单中已声明的 HTTPS 地址。安装时会显示请求打开的网址。多个插件声明时，每次仅询问按插件 ID 排序的第一个启用项。窗口在启动后 10 秒仍无焦点时放弃询问。V4.0 无法导入含 onGameStart 的包。

V4.1 增加以下网页接口，使用前请检查对应方法是否存在。

- ZPCL.links 提供声明的网址列表。ZPCL.openLink(0) 请求打开第一个链接，用户可确认外部打开或内嵌阅读。
- ZPCL.resize(460,310) 按 dp 调整小窗，最小 320 × 180，尺寸受屏幕限制。
- ZPCL.fullscreen() 恢复全屏。ZPCL.close() 关闭插件页。
- 这些操作仅在插件窗口获得焦点时响应。游戏启动联动无需先打开插件页。


## 图形种子地图

在「设置 → 其他 → 插件管理」启用插件，导入 SeedMap-Web.zplug。可在插件工具里试用，也可以从 Java 或 Rust 游戏内悬浮球的概览页点击「种子地图 · 查看地图」。输入整数种子和 X、Z 坐标，选择图层后点「生成地图」。点标记读坐标，拖动平移，双指缩放。小窗模式拖动标题移动，关闭返回游戏。打开页面可能让游戏暂停。

地图使用本地算法估算主世界结构位置，不读取世界文件，不联网。Java 1.21 与 Rust 26.3 各保存最近一次生成时的输入。图中结构标记是候选点，尚未校验生物群系或地形。需要支持 BigInt 和 Pointer Events 的系统 WebView。

## 编写独立网页插件

复制 demo-v4，改用自己的 id。入口固定为 index.html，内联 CSS、JavaScript 和数据图片，支持 Canvas。用 Node 22 或更新版本执行以下命令。

    node pack.mjs demo-v4 map.zplug private-key.pem

开发调试可省略私钥，在启动器开启开发者模式后导入。正式分发请妥善保管同一签名私钥。示例插件使用一次性签名。清单至多 8 KiB，HTML 至多 128 KiB。V4 的 permissions 为空，commands 仅可选择 plugins.tools 和 game.menu。不要混入 V1–V3 的 main.js、事件、服务或设置。

打开网页插件时，用户确认后才会运行 HTML 文件。页面初始化后触发一次 zpclready。请在页面加载期间注册监听器。示例代码如下。

    window.addEventListener('zpclready', () => {
      const {command, game, state, save} = window.ZPCL
      document.querySelector('button').onclick = () => save({last:game})
    })

game 取 java、rust 或 null（插件工具），command 对应命令 id。state 为插件专属 JSON 对象，初始为空。save 异步覆盖保存，大小上限 16 KiB，嵌套上限 24 层。短时间连续写入会合并，请在用户确认时保存。大整数请保存成字符串。卸载将清除记录。

本地页限制网络、文件访问和跳转。若需提供网页，请在 plugin.json 顶层添加可选的 "links" 数组，例如 ["https://example.org/help"]。至多 5 个 HTTPS 地址，无账号密码，仅默认端口。用户从标题栏「网页」选择地址并确认，可用浏览器打开，或在独立的无脚本阅读页内嵌查看。阅读页不提供插件消息通道，依赖脚本的网站请用浏览器。不要在网址中放密钥。网页插件运行在系统 WebView 中，请只安装可信插件。

以下脚本接口与打包示例适用于 API 1–3。

## 体验两个 V3 插件

在「设置 → 其他 → 插件管理」导入 journal-v3.zplug，再导入 journal-reader.zplug。安装前核对权限和公钥指纹。两个示例使用一次性演示密钥，开发自己的版本时请更换 ID 和签名，并修改读取方的公钥指纹。

1. 在管理页下方的插件工具打开「游玩手账」。第一次安装从零开始，启动一次 Java 或 Rust 游戏，再返回启动器查看统计。时长按游戏 Activity 与宿主服务的连接时间估算，包含加载和菜单时间，未结束的会话不计入累计时长。
2. 在默认首页打开「游玩手账」查看该实例的截图、资源包和光影包文件统计。在游戏内通过悬浮球的概览右栏查看启动次数。
3. 在插件管理页打开「查看手账读数」。读取方通过提供方的 ID 和签名指纹读取最近发布的启动次数。停用手账后再打开，读数会变为不可用。

示例公钥 SHA-256 指纹

- 游玩手账 d011f226c0a8e5f02c70bcac59de894f0b4c46bd58dae44d140bd34af7e055c8
- 手账读数 cf5f1ce0fe27699e82997ac61f456688dd54a96b2a777c4aaba363f787edb4ae

## 自动运行与共享数据

清单设为 `"api":3`，保留 V2 的 entry、permissions 和 1 至 5 个命令。新增的 `plugins.tools` 入口位于插件管理页下方，无需选中实例。每次事件或点击都创建一个新运行环境。下面的例子在游戏启动时自动计数，用户打开工具时读取计数。

```json
{
  "api":3, "entry":"main.js", "id":"org.example.counter", "name":"启动计数",
  "version":"1.0", "permissions":[], "events":["game.started"],
  "commands":[{"id":"show","title":"查看计数","position":"plugins.tools"}]
}
```

```js
export function activate(api) {
  api.on("game.started", async ctx => {
    const count = await ctx.shared.get("count") || 0
    await ctx.shared.set("count", count + 1)
    ctx.log(ctx.game + " started")
  })
  api.registerCommand("show", async ctx => {
    const count = await ctx.shared.get("count") || 0
    ctx.ui.render([{type:"text",label:"累计启动 " + count + " 次"}])
  })
}
```

| events 值 | 触发时机 |
| --- | --- |
| launcher.started | 主进程首次初始化事件系统 |
| game.started / game.exited | 游戏绑定 / 解除绑定，ctx.game 为 java 或 rust |
| game.crashed | 启动器生成游戏错误报告时，仅通知事件，不提供日志 |
| download.finished | 启动器消费成功下载结果时 |
| timer.minute | 启动器进程存活并获调度时，约每分钟一次 |

事件在后台队列中串行执行，队列上限 64。进程终止、系统休眠或队列满时事件可能丢失，无补发保证。ctx.trigger 包含 name 和 at（分发时间，毫秒）。自动事件不提供 UI、实例存储、网络及游戏操作。可使用 ctx.settings、ctx.shared、ctx.services 和 ctx.log。连错三次会停用插件。

- `ctx.shared.get/set` 用法与 storage 相同，跨本插件的所有实例、入口和事件共享。上限 8 KiB。
- 清单声明 `"provides":true` 后，调用 `ctx.services.publish({sessions:1})` 在命令成功时公开一份不超过 4 KiB 的 JSON 对象。其他插件可读取，请勿加入个人数据。新快照会替换旧快照。升级后需重新发布。
- 在 `imports` 中按提供方 ID 声明公钥 SHA-256 小写指纹，最多 4 个。通过 `ctx.services.read(id)` 读取已启用且签名匹配的提供方快照。未发布、已停用或签名不符返回 undefined。详见 demo-reader。不会调用对方代码。
- 清单的 `files` 可填 screenshots、resourcepacks、shaderpacks、schematics 组成的数组。实例入口用 `await ctx.files.list("screenshots")` 读取最多 100 个顶层普通文件的 name 和 size（字节）。隐藏文件和符号链接不列出。没有文件正文或写权限。
- 仅需联网的工具可声明一个固定地址，例如 `"endpoint":"https://example.org/status.json"`。当用户点击该插件的 plugins.tools 命令或其面板按钮时，宿主自动执行一次 GET。用 `await ctx.http.get()` 读取本次缓存的 {status,text}。地址仅支持规范 HTTPS 公网域名、默认端口和简单路径，不含查询、凭据、重定向或脚本参数。仅直连公网 IPv4，超时 6 秒。仅成功响应提供正文，最多 32 KiB，网络错误或超限返回状态 0。其他入口无法请求。
- 开发者模式下可使用「重载上次选择的包」重新读取本次页面选择的文件，仍需确认更新。用 `ctx.log(text)` 记录最后一条短消息，在管理页点「刷新运行记录」。请勿记录敏感信息。

## 打包与测试

单文件继续用 `node pack.mjs demo-v3 my.zplug`。运行 `node simulate-v3.mjs` 在本地检查示例。多文件项目可在 SDK 根目录安装可选的 esbuild，开发时按需合并纯 JS 依赖。Android 上不提供 Node.js 内置模块、原生扩展或远程加载。

```sh
npm install --no-save esbuild@0.25.12
node pack.mjs demo-reader reader.zplug --bundle
node pack.mjs demo-reader signed.zplug /path/to/private-key.pem --bundle
```

## API 2 兼容指南

## 先体验实例助手

安装支持 API 2 的 ZPCL NEXT，在「设置 → 其他 → 插件管理」导入 instance-kit.zplug，核对入口、权限和签名，再点「同意并安装」。签名示例无需开启开发者模式。这个示例使用一次性演示签名，公钥 SHA-256 指纹为 f229bd9f471aa1b4b1217f1d499b76b8467e19283344766386db149bd81d1df0。

- 选择已安装的实例，在默认首页打开「实例助手」，或在版本设置的概览打开「实例报告」。自定义网页首页保留原布局。
- 在存档页点「最近游玩」，点世界名后核对实例和存档，再决定是否启动。
- 在模组管理中点「筛选模组」，输入名称并勾选「只看已启用」。在插件管理的「插件设置」中修改默认关键词、启用状态过滤和最近存档数量。
- 进入 Java 或 Rust 游戏，在悬浮球的游戏概览右栏打开「实例助手 · 随手计数」。两种游戏分开计数。
- 要重打包示例，请换一个插件 ID。一次性签名不会保存私钥，不能用于覆盖已安装的示例包。

## 写一个 V2 命令

复制 demo-v2 文件夹，修改 plugin.json 和 main.js。下面的例子只读取实例信息。首次点击显示面板，再点「记录一次」时会带回表单值和按钮 ID。

```json
{
  "api": 2, "id": "org.example.checkin", "name": "游玩记录", "version": "1.0.0",
  "entry": "main.js", "permissions": ["instance.read"],
  "settings": [{"type":"input","id":"prefix","label":"标题","value":"游玩记录"}],
  "commands": [{"id":"open","title":"记录一次","position":"home.cards"}]
}
```

```js
/** @param {import("../api").ExtensionApi} api */
export function activate(api) {
  api.registerCommand("open", async ctx => {
    const info = await ctx.instance.get()
    let n = Number(await ctx.storage.get("count")) || 0
    if (ctx.event?.action === "add") await ctx.storage.set("count", ++n)
    ctx.ui.render([
      {type:"heading",label:(ctx.settings.prefix.trim() || "游玩记录").slice(0,40)},
      {type:"text",label:info.name + " · " + n + " 次"},
      {type:"button",id:"add",label:"记录一次"}
    ])
  })
}
```

Node.js 22 及以上无需安装依赖。把目录名换成自己的，在 SDK 根目录执行 `node pack.mjs my-plugin my-plugin.zplug`。在插件管理开启开发者模式导入未签名包。签名发布、资源限制与 V1 相同。

## 入口、事件与权限

清单声明 1 至 5 个命令，每个命令使用独立 ID，可注册同一个函数。每次点击都在新的 QuickJS 环境调用具名导出 `activate(api)`，再分发当前命令。插件安装、页面展示、恢复后台时不会执行脚本。命令状态通过 `ctx.storage` 保存。V1 插件继续使用原有具名导出。

| position | 用户入口 | 可用上下文 |
| --- | --- | --- |
| home.cards | 默认首页的插件工具 | 当前选中实例 |
| version.overview.actions | 版本设置 → 概览 | 正在编辑的实例 |
| version.saves.actions | 存档快捷操作 | 正在编辑的实例 |
| version.mods.actions | 模组管理快捷操作 | 正在编辑的实例，Java 需要模组加载器 |
| crash.actions | 游戏错误对话框 | 仅诊断摘要，存储单独隔离 |
| game.menu | 悬浮球 → 游戏概览右栏 | ctx.game 为 java 或 rust，数据按游戏类型隔离 |

- `ctx.position` 是当前入口。首次打开时 `ctx.event` 为 null。每次点面板按钮会重新调用原命令，`ctx.event.action` 为按钮 ID，`ctx.event.values` 为该面板全部输入字段的值。再次 render 可替换面板，不调用即关闭。一次命令最多显示最后一个面板。成功提交启动后关闭面板。
- `ctx.settings` 为只读插件设置，用户在插件管理中修改，所有入口共用。相同 ID 更新保留类型兼容的值，卸载会清空。不要在表单中输入密码或令牌。
- `await ctx.instance.get()` 需 instance.read，返回 name、version、memoryMiB 和 edition。内存为实例配置值，不代表运行时实际占用。
- `await ctx.mods.list()` 需 mods.read，最多 500 项。每项含 name、enabled 和 kind。Java 返回去除 .disabled 后缀的文件名，kind 为 java。Rust 返回模组 ID，kind 为 content 或 native。此接口只读。
- `await ctx.crash.summary()` 需 crash.read 和 crash.actions 入口，仅返回启动器错误说明经过凭据过滤后的前 4096 个字符。不会提供完整输出。诊断信息仍可能含用户名等个人信息。
- 实例、存档、模组权限仅在四个实例入口生效。游戏内与崩溃页均无法请求启动。权限按整个插件申请，具体数据按入口提供。未授权调用会被拒绝。
- `ctx.worlds`、`ctx.storage`、`ctx.ui.toast` 见下方 V1 接口表。游戏内的命令经启动器进程验证，面板留在右栏。主界面使用启动器原生对话框。

## 界面字段

`ctx.ui.render(items)` 接收 1 至 40 项的数组，整次输出含存储在内上限 32 KiB。禁止嵌套、HTML 和外部脚本。清单的 settings 可省略，若填写需 1 至 12 个输入字段。每个 id 以英文字母开头，只含字母、数字和下划线，最多 32 字符且在同一表单内唯一。

| type | 字段 | 用途 |
| --- | --- | --- |
| heading | label | 分组标题 |
| text | label | 正文，支持换行，最多 1024 字符 |
| button | id、label | 触发事件 |
| toggle | id、label、可选 value | 开关，默认 false |
| input | id、label、可选 value | 单行文本，最多 128 字符，默认空 |
| select | id、label、options、可选 value | 2 至 24 个不同字符串选项，默认首项 |

除正文外的 label 和每个选项上限 40 字符。settings 仅支持 toggle、input、select。类型声明在 api.d.ts。执行 `node simulate-v2.mjs` 可用本地模拟数据运行 SDK 示例，验证事件、筛选、存档顺序变化和计数。模拟器在 Node.js 直接运行示例，只应用于自己信任的代码。随包 bootstrap.js 供模拟器使用，打包时不会加入插件。

## V1 兼容示例


安装支持插件的 ZPCL NEXT，在「设置 → 其他 → 插件管理」点「导入插件」，选择随附的 world-picker.zplug，核对权限后安装。在「版本设置 → 存档」点「随机选存档」。有多个世界时，示例会避开上次确认的世界。点击取消不会发起游戏启动。

示例采用一次性演示签名。公钥 SHA-256 指纹为 2beec2e885106b1725b8a4427cf7b58c55f252d10da6d02a898ecef8e09b86ac。签名用于核对来源和更新，无法保证插件行为安全。请从可信来源导入插件。

## 编写自己的命令

1. 将 demo 复制为 my-plugin。用 UTF-8 编辑 plugin.json，修改 id、name、version 和 commands。请为自己的插件选用新 ID，否则签名不同的本地包无法覆盖示例。
2. main.js 使用 ES 模块语法。每个命令的 id 对应一个具名导出函数。每次点击有一个新运行环境，请主动保存需要保留的 JSON 状态。
3. 在开发包根目录用 Node.js 22 或更新版本执行下方命令。打包器不执行插件代码，无需 npm install。

```sh
node pack.mjs my-plugin my-plugin.zplug
```

在插件管理中开启「开发者模式」，导入未签名文件。改动后重新打包，导入相同 ID 的包并确认更新即可，无需重编 APK。关闭开发者模式会暂停所有未签名插件。卸载将清空这个插件的数据。请在发布前修改示例 ID。

例如，只用 worlds.read 就能编写一个统计当前实例内近七天活跃世界的工具。把命令 ID 改为 recent，按钮名改为「本周存档」，清单 permissions 只保留 worlds.read。

```js
/** @param {import("../api").Context} ctx */
export async function recent(ctx) {
  const threshold = Date.now() - 7 * 86400000
  const worlds = await ctx.worlds.list()
  const count = worlds.filter(w => w.modified >= threshold).length
  await ctx.ui.toast("近七天修改过 " + count + " 个世界")
}
```

## 文件与权限

- V1 清单 API 版本填数字 1，entry 填 main.js。插件 id 用小写点分标识，如 org.example.myplugin。commands 支持 1 至 5 个不重复的命令，position 目前只支持 version.saves.actions。名称和按钮文字分别最多 32 和 22 个字符。
- .zplug 是平铺的 ZIP 容器。当前只接受 plugin.json（8 KiB）、main.js（128 KiB）和成对的签名文件 public.der、signature.bin。包总大小上限 256 KiB。
- 插件只能接收当前实例的数据。界面保留确认权。插件不得假设用户拥有某个版本或登录状态，也不能把用户确认当作游戏已经加载成功。
- 不提供文件路径、账号凭据、联网、Shell、DOM、Node.js、外部模块和计时器接口。TypeScript 可先编译并打包为单个 ES 模块。api.d.ts 仅供开发时引用，不放进插件包。

| 调用 | 权限和语义 |
| --- | --- |
| await ctx.worlds.list() | 需要 worlds.read。返回当前实例最近修改的最多 500 个可用存档，每项含 id、name 和 modified。时间为 level.dat 修改时间，单位为 Unix 毫秒。存档重命名可能改变 ID。 |
| await ctx.worlds.requestPlay(id) | 还需 worlds.requestPlay。每次命令至多请求一次。用户确认后返回 true，取消返回 false。命令正常结束且权限仍有效后才会提交启动。 |
| await ctx.storage.get(key) | 读取插件和实例独立的 JSON 状态。没有这个键时返回 undefined。 |
| await ctx.storage.set(key, value) | 暂存 JSON 数据，命令成功后提交。每个实例合计 16 KiB。 |
| await ctx.ui.toast(text) | 命令完成后显示最后一条短消息，最多 160 个字符，启动器自动附上插件名。 |

## 发布

使用自己保管的 RSA 私钥签名。支持 2048、3072、4096 位 PEM 私钥。用相同密钥签署后续版本，向用户公布打包器打印的公钥指纹。私钥请保存在项目外的受保护目录，勿分发或提交。开发包转签名发布时请先卸载同 ID 的未签名版本，或使用独立测试 ID。

```sh
node pack.mjs my-plugin release.zplug /path/to/private-key.pem
```

打包器使用 SHA256withRSA 签署原始 plugin.json 字节、一个零字节和原始 main.js 字节的拼接。public.der 是公钥的 SPKI 表示。包内没有私钥。--one-time-demo 只用于一次性测试，不适合作为发布流程。

## 调试

- 运行 node simulate.mjs 在本机测试随附随机选档示例的选择逻辑。此程序直接在 Node.js 导入 demo/main.js，勿用于不受信任的代码。它验证了示例的特定行为，没有模拟 Android 的进程隔离。
- 请使用 QuickJS 可执行的普通 JS，确保异步任务能在一次命令中完成。单次脚本运行预算约 1.5 秒，确认等待时间另计。QuickJS 内存上限 12 MiB，确认框最多等待 80 秒。持续运行、过深嵌套或超大返回值会导致失败。
- 最近失败原因会显示在插件管理中。连续失败三次自动停用，可在修复后重新导入或手动启用。可关闭「启用插件」一次暂停全部插件。
- V1 只开放 Java 与 Rust 的存档页快捷操作。V1 和 V2 不提供联网接口。所有版本均不提供动态 DEX 加载或插件市场。

