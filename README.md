# ZPCL NEXT

面向 Android 手机和平板的开源 Minecraft Java 版启动器

在手机上安装游戏和模组  为每个版本单独管理存档与操作布局

**ZPCL NEXT 采用 [GNU GPLv3](LICENSE) 或更高版本开源**

[快速开始](#快速开始)　[功能指南](#功能指南)　[编译指南](#编译指南)　[从 ZPCL 迁移游戏](#从-zpcl-迁移游戏)　[启动问题排查](#启动问题排查)　[项目来源与鸣谢](#项目来源与鸣谢)

## 快速开始

| 系统 | 处理器架构 | 内置 Java 版本 |
| --- | --- | --- |
| Android 8 及以上 | ARM64 | Java 8　17　21　25 |

首次启动前请为运行环境和游戏文件预留足够的存储空间

1. 打开 **下载** 页面并选择 Minecraft 版本
2. 玩原版可以直接点击 **开始下载**  
   玩模组请先选择与模组兼容的游戏版本和加载器
3. 安装完成后回到首页并点击 **版本选择**
4. 选中刚安装的版本并选择登录方式后点击 **启动游戏**

## 与 PCL 的关系

PCL 是 Plain Craft Launcher 的简称  
感谢龙腾猫跃和社区贡献者共同开发 PCL 2

ZPCL NEXT 沿用了 ZPCL 的经典界面  
页面布局和交互设计参考了 PCL 2  
界面中的方块图标来自 PCL 项目

ZPCL NEXT 由 ZPCL 团队独立开发和维护  并非 PCL 官方产品  
使用中遇到的问题请向 [ZPCL NEXT 项目](https://github.com/zuanxu53-hub/ZPCL-NEXT/issues) 反馈

## 功能指南

点击下方分类展开使用说明

<details>
<summary><strong>游戏下载与版本管理</strong></summary>

### 游戏下载与任务管理

下载页面按正式版和预览版以及远古版和愚人节版分类  
想体验新特性时可以展开预览版  
想重温早期版本时可以展开远古版

在设置中可以分别选择游戏内容下载源和资源平台下载源  
也可以根据网络情况调整最大下载线程数

点击右下角的下载按钮可以查看当前任务和下载进度  
如果选错了版本可以在任务列表中取消安装

### Rust 版体验

下载页面另有基于 Starling 的 Rust 版入口  
安装完成后可以在版本列表中选择 Rust 版启动  
启动器会检查本地游戏资源和触控文件  
如果文件缺失可以在版本设置中使用补全文件

下文的 Java 环境和模组加载器设置适用于 Java 版

### 版本与存档管理

在版本选择页面可以按名称搜索实例  
常用的实例可以加入收藏夹  
你也可以修改实例名称和描述并为它们选择不同的图标和分类

在版本设置的概览中可以查看游戏版本和启动次数  
也可以直接打开实例文件夹和存档文件夹

你可以为每个游戏版本单独设置内存和 Java 运行环境  
开启版本隔离后每个版本都有独立的存档和模组目录

存档页面支持从本地导入世界  
截图页面可以查看当前实例保存的游戏画面

如果你想在原有生存世界里尝试新的模组组合  
建议先备份世界再把副本放入新版本的存档目录

</details>

<details>
<summary><strong>模组与资源包管理</strong></summary>

### 模组与整合包

支持安装 Forge 和 NeoForge 以及 Fabric 和 Quilt  
同一个游戏实例只能从这四种加载器中选择一种  
OptiFine 可以单独安装或与兼容的 Forge 版本一起安装

支持管理模组和资源包以及光影包  
支持导入和导出 Modrinth 与 CurseForge 格式的整合包

### 资源搜索与安装

在下载页面可以搜索 Modrinth 和 CurseForge 上的资源  
先选择游戏版本和模组加载器再按标签筛选搜索结果  
打开资源详情可以查看可用文件和必要的前置资源  
下载时选择要安装到的游戏实例

如果已经有本地文件  
可以进入对应实例的版本设置  
在 Mod 管理页面从文件安装模组  
在资源包和光影包页面导入对应的压缩包

使用光影前需要先安装兼容的光影加载器  
例如 Iris 或 Oculus 或 OptiFine  
导入光影包后还需要在游戏的光影设置中启用

建筑玩家可以在投影原理图页面管理建筑文件  
在游戏中使用原理图还需要安装对应的模组  
例如 Litematica 或 WorldEdit

### 制作与分享整合包

在版本设置中打开导出页面  
填写整合包名称和版本并选择导出格式  
在导出内容列表中勾选想要分享的文件  
可以把单人世界和投影原理图以及数据包一起打包

经常更新整合包时可以保存导出配置  
下次读取配置后再选择本次需要附带的存档和快捷栏  
这两项每次导出都需要手动勾选

分享前请检查存档和配置中的个人信息  
并确认包内资源允许再次分发

</details>

<details>
<summary><strong>账号与多人联机</strong></summary>

### 账号与服务器

支持微软正版登录和第三方认证登录  
也可以使用离线模式进入单人世界

微软账号支持设备码登录和多账号切换  
在皮肤与披风菜单中可以上传皮肤和保存当前皮肤  
也可以切换账号已拥有的披风或取消佩戴

离线角色可以使用本地皮肤  
并选择 Steve 或 Alex 手臂模型

第三方服务器可以在版本设置中指定认证服务器和注册链接  
也可以使用 LittleSkin 预设

你可以保存常用的服务器地址并查看服务器状态  
加入服务器前请确认登录方式符合服务器的认证要求

如果一个实例专门用来玩某个服务器  
可以在该实例的启动选项中设置自动进入服务器

### 陶瓦联机

打开联机页面并启用陶瓦联机  
填写玩家名并粘贴好友发来的大厅编号  
点击加入房间后等待连接完成

连接成功后可以查看房间成员和复制服务器地址  
进入游戏后打开多人游戏页面寻找好友的房间  
如果连接超时请先确认房主已经开启大厅

</details>

<details>
<summary><strong>Java 设置与图形性能</strong></summary>

### Java 与内存管理

在设置的 Java 页面可以查看已安装的运行环境  
支持自动选择合适的 Java 版本  
也支持手动指定运行环境和从本地导入运行库

内存分配可以使用自动配置  
也可以参考页面显示的设备内存占用手动调整  
大型整合包可以单独设置游戏内存  
其他实例仍然沿用全局配置

高级启动选项支持自定义 JVM 参数和游戏参数  
也可以为指定实例设置独立的游戏路径

### 图形与性能

启动设置提供 GL4ES 和 MobileGlues 以及 Kopper Zink 等渲染器  
实际可用选项取决于设备和游戏版本  
在支持的设备上可以选择系统 Vulkan 驱动或 Turnip 驱动

分辨率可以跟随屏幕原生尺寸  
也可以按屏幕百分比缩放  
如果游戏画面卡顿可以先降低渲染分辨率再观察流畅度

还可以调整全屏显示和持续性能模式  
使用 Zink 时可以设置垂直同步  
遇到声音断续时可以尝试调整音频缓冲

不同实例可以分别指定渲染器和驱动  
方便为旧版游戏和新版整合包保留不同的图形设置

</details>

<details>
<summary><strong>触屏操作与外接设备</strong></summary>

### 触屏与外设

你可以在控件编辑器中调整屏幕按键的位置和大小  
也可以为不同玩法保存多套布局  
启动器还支持键盘和鼠标以及手柄输入

在控制管理页面可以新建和复制布局  
也可以导入已有布局并为每个实例指定默认布局  
例如为生存模式保留快捷栏按键  
为创造模式增加飞行和建筑常用按键

### 虚拟鼠标与手势

可以切换触控板式操作和虚拟鼠标控制模式  
分别调整鼠标指针移动速度和游戏视角灵敏度  
也可以更换指针外观或隐藏虚拟鼠标

手势设置支持分别指定点击和长按触发的操作  
长按延迟可以根据操作习惯调整  
使用实体键盘时还可以绑定呼出输入法的按键

### 陀螺仪与手柄

支持陀螺仪的设备可以通过转动手机微调视角  
可以调整灵敏度和采样率以及平滑程度  
也可以分别反转横向和纵向控制

手柄设置支持创建多套按键映射  
同一个按键可以在游戏内和菜单内执行不同操作  
例如在游戏中用于跳跃  
在菜单中用于鼠标点击

摇杆可以分别设置指针灵敏度和视角灵敏度  
如果松开摇杆后视角仍在移动可以尝试增大死区

</details>

<details>
<summary><strong>游戏菜单与界面设置</strong></summary>

### 游戏内悬浮菜单

游戏运行时可以通过悬浮球打开菜单  
在这里可以编辑键位和呼出输入法  
也可以查看游戏日志并复制日志内容

悬浮球支持调整不透明度  
在设置中还可以选择是否显示内存占用

### 界面与个性化

在个性化页面可以调整主题色调和饱和度以及亮度  
可以修改界面缩放并把启动面板放在左侧或右侧  
标题栏可以使用自定义文字或图片

背景图片支持调整显示方式和不透明度以及模糊程度  
导入背景音乐后可以调节音量和切换曲目  
支持随机播放和打开启动器时自动播放

自定义主页可以从本地文件载入  
也可以填写主页下载地址  
功能隐藏设置可以收起不常用的导航入口和设置页面

</details>

## 从 ZPCL 迁移游戏

**迁移入口在旧版 ZPCL 中**

1. 安装支持迁移的 ZPCL 和 ZPCL NEXT 并退出游戏
2. 在旧版 ZPCL 的版本选择页面点击 **迁移到 ZPCL NEXT**
3. 勾选需要的版本后点击 **迁移**  
   也可以点击 **全选迁移** 复制当前目录中的全部版本
4. 打开 ZPCL NEXT 并为导入的版本开启版本隔离
5. 进入游戏确认存档可以正常读取后再考虑清理原文件

启动器会自动定位目标目录并保留原文件  
同名版本会创建独立副本  
多个版本共用的存档会分别复制到各自的版本目录

## 启动问题排查

<details>
<summary><strong>游戏文件缺失</strong></summary>

如果启动时提示游戏文件缺失  
请打开对应实例的版本设置  
在概览中点击补全文件  
完成后可以使用测试游戏检查能否正常启动

</details>

<details>
<summary><strong>安装模组后无法启动</strong></summary>

如果安装模组后无法启动游戏  
先检查游戏版本和加载器是否与模组要求一致  
再检查是否缺少前置模组

</details>

<details>
<summary><strong>游戏异常退出</strong></summary>

游戏异常退出时可以查看错误提示和游戏输出  
遇到模组不兼容时可以根据提示检查相关模组  
需要他人协助时可以导出错误报告或分享日志链接

</details>

<details>
<summary><strong>使用 AI 分析日志</strong></summary>

启动器还提供可选的 AI 日志分析  
可以在设置中选择服务通道和模型并配置服务地址  
确认分析后会将脱敏后的完整游戏日志发送给所选服务  
如果不希望上传日志可以只查看本地输出

</details>

<details>
<summary><strong>分享日志前的注意事项</strong></summary>

持有日志分享链接的人可以查看日志内容  
请在分享前检查个人信息并只将链接发给信任的人

</details>

<details>
<summary><strong>提交问题反馈</strong></summary>

如果仍然无法启动  
请在反馈时附上设备型号和 Android 版本  
同时提供游戏版本和加载器版本以及去除个人信息后的启动日志

</details>

## 编译指南

以下步骤使用 Windows PowerShell 构建 ARM64 调试版 APK

### 准备环境

安装 Git 和 JDK 17 以及 Python 3.12  
通过 Android Studio 的 SDK Manager 安装下列组件  
在 SDK Tools 页面勾选 Show Package Details 可以选择指定版本

| 组件 | 版本 |
| --- | --- |
| Android SDK Platform | 37.0 |
| Android SDK Build Tools | 36.0.0 |
| NDK Side by side | 27.3.13750724 |
| CMake | 3.22.1 |

项目自带 Gradle Wrapper 会自动下载 Gradle 9.5.0

### 获取源码

```powershell
git clone https://github.com/zuanxu53-hub/ZPCL-NEXT.git
cd ZPCL-NEXT
```

以下命令都在项目根目录执行  
请将示例路径改为本机的 JDK 和 Android SDK 安装目录

```powershell
$env:JAVA_HOME = "D:\java17"
$env:ANDROID_HOME = "D:\android-sdk"
& "$env:JAVA_HOME\bin\java.exe" -version
python --version
```

### 准备游戏运行环境

首次编译前运行下列命令  
更新源码后如果运行环境版本有变化也需要重新运行

```powershell
python tools/prepare_dependencies.py
```

脚本会从 GitHub 下载 Starling 组件和 Android 版 Java 8　17　21　25  
校验文件后生成打包所需的资源  
等待脚本成功结束后再运行 Gradle

### 配置微软登录

只使用离线登录可以跳过这一步

如需微软登录请在项目根目录创建 `.oauth_client_id.txt`  
文件中只填写自己的微软应用客户端 ID  
也可以设置环境变量 `OAUTH_CLIENT_ID`  
环境变量优先于本地文件

### 构建与测试

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest --console=plain
```

看到 `BUILD SUCCESSFUL` 后可以在以下位置找到调试安装包

```text
app/build/outputs/apk/debug/app-debug.apk
```

<details>
<summary><strong>编译失败时如何排查</strong></summary>

- 找不到 Android SDK 时请检查当前终端的 `ANDROID_HOME` 是否指向 SDK 根目录
- 找不到 NDK 或 CMake 时请在 SDK Manager 中核对上表中的完整版本号
- 缺少 Java 运行环境或 Starling 组件时请检查依赖脚本是否成功执行
- 文件校验失败时请将报错中指定的文件移到项目目录外再重新运行依赖脚本
- 未配置微软客户端 ID 的提示不会阻止编译

</details>

## 项目来源与鸣谢

感谢所有为这些项目贡献代码和素材的开发者与社区成员  
特别感谢 **Starling 团队** 为 Rust 版在 Android 上运行所做的移植与适配

展开各分类可查看随包组件和按需下载的内容以及设计参考与在线服务

<details>
<summary><strong>界面设计与素材</strong></summary>

- **Plain Craft Launcher 2**  
  感谢龙腾猫跃和 PCL 社区贡献者  
  经典页面的布局与交互参考了 PCL 2  
  部分矢量图标路径和方块贴图以及加载器图标取自 PCL 项目

- **ZPCL Launcher**  
  版本管理和下载页面参考了 ZPCL 的经典界面  
  离线角色使用的 Steve 和 Alex 默认皮肤素材来自 ZPCL 仓库

- **Google Material Symbols**  
  设置侧栏的鼠标和手柄以及终端和面板图标来自该项目

- **Minecraft 与 Mojang Studios**  
  提供游戏本体和版本信息以及游戏资源  
  Steve 和 Alex 等游戏形象来自 Minecraft

</details>

<details>
<summary><strong>游戏启动与 Java 环境</strong></summary>

- **PojavLauncher**  
  感谢 PojavLauncherTeam 提供的移动端 Java 启动桥和图形窗口及输入适配代码  
  部分游戏原生库和 LWJGL 兼容层也来自该项目

- **Fold Craft Launcher 与 ZalithLauncher**  
  启动流程和原生库加载方式参考了这两个项目的公开实现  
  ZPCL NEXT 独立实现了版本管理和游戏启动逻辑

- **OpenJDK**  
  提供 Java 8 和 Java 17 以及 Java 21 和 Java 25 的运行环境  
  感谢 Oracle 和 OpenJDK 社区贡献者

- **AngelAuraMC**  
  随包 Java 运行环境来自 angelauramc openjdk build 项目  
  该项目沿用了 PojavLauncher 系列的 Android 构建方案并用于 Amethyst 启动器

- **FreeType 和 libpng 以及 zlib**  
  提供字体处理和图像读取以及压缩支持  
  每套 Java 运行环境还保留了各自的第三方声明

- **XZ for Java**  
  感谢 Tukaani 项目提供运行库导入所需的解压支持

</details>

<details>
<summary><strong>游戏窗口与原生组件</strong></summary>

- **LWJGL 3 和 GLFW**  
  连接 Java 游戏与图形接口及窗口输入系统  
  部分版本使用 PojavLauncher 提供的 LWJGL 2 兼容层

- **SDL 3**  
  为使用 SDL 的新版游戏提供窗口和输入接口  
  启动器负责将游戏画面和操作连接到 Android 窗口

- **OpenAL Soft**  
  为游戏提供音频播放和空间音效支持

- **JNA 与 libffi**  
  支持 Java 调用原生库  
  启动器为不同的游戏版本准备了相应的 JNA 原生组件

- **stb 和 tinyfiledialogs 以及 NanoVG**  
  为 LWJGL 提供图像处理和文件对话框以及矢量绘制支持

- **ByteHook 与 ShadowHook**  
  感谢字节跳动开源的原生调用拦截工具  
  启动器使用 ByteHook 处理游戏进程中的退出调用

</details>

<details>
<summary><strong>渲染器与显卡驱动</strong></summary>

- **GL4ES**  
  通过 OpenGL ES 支持游戏使用的桌面 OpenGL 接口

- **NG GL4ES**  
  感谢 BZLZHH 及贡献者  
  启动器中的 Krypton Wrapper 基于该项目构建

- **MobileGL 与 MobileGlues**  
  感谢 MobileGL Dev 团队提供的两种移动端图形实现  
  它们在启动器中对应不同的渲染器选项

- **Mesa 3D**  
  相关组件包括 OSMesa 和 Zink 以及 Freedreno 和 Panfrost  
  Turnip 为兼容的 Adreno 设备提供 Vulkan 驱动选项

- **Kopper Zink 与 VirGLRenderer**  
  感谢 ZalithLauncher 2 项目提供的 Kopper Zink 和 Mesa 以及 VirGLRenderer 构建产物

- **shaderc 与 glslang**  
  提供着色器编译支持  
  感谢 Google 和 Khronos Group 及相关贡献者

- **SPIRV Headers 和 SPIRV Tools**  
  SPIRV Cross 和 SPIRV Reflect  
  这些组件用于着色器中间表示的定义和处理以及转换和反射

- **Vulkan Memory Allocator 和 Vulkan Utility Libraries**  
  为图形组件提供内存管理和 Vulkan 辅助工具

- **xxHash 和 Asio 以及 ska flat hash map**  
  这些项目由 MobileGL 上游组件使用

</details>

<details>
<summary><strong>账号与皮肤</strong></summary>

- **Microsoft Identity 和 Xbox Live 以及 Minecraft Services**  
  提供微软设备码登录和游戏所有权验证以及角色资料和皮肤服务

- **authlib injector**  
  感谢 yushijinhun 及贡献者  
  离线自定义皮肤使用该项目连接启动器在本机运行的认证服务

- **Yggdrasil 与 LittleSkin**  
  第三方登录支持兼容 Yggdrasil 协议的认证服务  
  启动器提供 LittleSkin 服务器预设

</details>

<details>
<summary><strong>游戏内容与社区服务</strong></summary>

- **Minecraft Forge 和 NeoForge**  
  Fabric Loader 和 Fabric API 以及 Quilt Loader  
  启动器支持按所选游戏版本获取并安装对应组件

- **OptiFine**  
  按用户选择下载安装包并在设备上执行安装

- **Modrinth 与 CurseForge**  
  提供社区资源和项目文件以及整合包格式

- **BMCLAPI**  
  感谢 bangbang93 提供的 Minecraft 下载镜像服务

- **MCIM**  
  感谢 z0z0r4 和 MCIM 社区提供的资源镜像及图标服务

- **MC 百科**  
  为模组和整合包提供中文索引及百科详情入口

- **GitHub 与 jsDelivr**  
  为部分开源组件和触控资源提供文件分发服务

</details>

<details>
<summary><strong>联机与故障分析</strong></summary>

- **Terracotta 陶瓦联机**  
  感谢 burningtnt 和陶瓦项目贡献者  
  Android 联机组件及接口来自 ZPCL Launcher 集成的陶瓦模块

- **EasyTier**  
  为陶瓦联机提供设备组网支持  
  感谢 Glavo 提供的陶瓦节点列表服务

- **枫迹日志**  
  提供可选的游戏日志上传和分享服务

- **Pollinations 与 Kilo**  
  为可选的 AI 游戏日志分析提供在线服务  
  用户也可以自行配置兼容的服务端点

</details>

<details>
<summary><strong>Rust 版与 Starling</strong></summary>

- **Starling**  
  特别感谢 Starling 开发团队和所有社区贡献者  
  感谢你们为 Rust 版在 Android 上运行所做的移植和适配工作

ZPCL NEXT 的 Rust 版使用了 Starling 发布的 Android 原生组件和资源包  
包括 Sunrise 游戏运行组件和模组运行环境以及 Starling Visuals

- **Mojang Bedrock Samples**  
  Rust 版的部分触控按钮贴图在设备上按需获取

以下项目由 Starling 上游的导入记录和第三方声明列出  
其中包括代码来源和移植参考以及素材来源  
具体使用范围以 Starling 对应版本的声明为准

- **Sunrise 和 Sunrise Android 以及 Sunrise Launcher**  
  Horizon 和 Horizon Android 以及 Horizon Mixins  
  提供游戏运行和 Android 移植相关的上游实现

- **cap std 与 cap fs ext**  
  用于限制模组能够访问的文件范围

- **winit 和 android activity 以及 ndk context**  
  为窗口管理和 Android 环境适配提供支持

- **wgpu 和 wgpu hal 以及 Naga**  
  DirectX Shader Compiler 和 AMD FidelityFX SDK  
  涉及图形接口和着色器处理以及帧生成技术

- **libadrenotools 和 liblinkernsbypass**  
  涉及 Android 图形驱动加载

- **mimalloc 和 libmimalloc sys 以及 mimalloc rust**  
  涉及原生内存分配

- **JOML 和 fdlibm 以及 Intel libm**  
  涉及数学运算和图形计算

- **GeckoLib 和 Just Enough Items**  
  Create 和 Catnip 以及 Ponder 和 Flywheel  
  Iris 和 Sunrise Iris Compatibility Mod  
  CIT Resewn 和 CIT Resewn Continuation  
  FusionExamples 和 BlueMap  
  这些项目出现在上游的模组实现和兼容性说明中  
  这份名单不代表启动器会为 Java 版自动安装这些模组

- **Pixelify Sans 和 Pixelarticons**  
  Hugeicons 和 Simple Icons  
  涉及上游界面字体和图标素材

</details>

<details>
<summary><strong>Android 开发与测试</strong></summary>

- **Kotlin 和 Kotlin Coroutines 以及 Kotlin Serialization**  
  提供应用开发语言和异步任务处理以及序列化支持

- **AndroidX 与 Jetpack Compose**  
  界面使用 Compose UI 和 Foundation 以及 Animation 和 Material 3 构建  
  应用还使用 Activity 和 Lifecycle 以及 ViewModel 和 SavedState 等组件

- **OkHttp 和 Okio**  
  感谢 Square 提供的网络请求与数据读写组件

- **Gson**  
  感谢 Google 提供的 JSON 数据处理组件

- **Guava ListenableFuture 和 JetBrains Annotations 以及 JSpecify**  
  为依赖库提供异步接口和类型注解

- **Gradle 和 Android Gradle Plugin**  
  Android SDK 和 Android NDK  
  CMake 和 LLVM 以及 libcxx  
  用于构建启动器和原生组件

- **JUnit 和 Robolectric 以及 Compose UI Test**  
  用于本地单元测试和 Android 界面测试

</details>

## 开源许可

ZPCL NEXT 自有代码采用 [GNU 通用公共许可证第三版](LICENSE) 或更高版本开源  
各上游项目的代码和素材保留各自的版权与许可条款

在启动器的 **更多** 页面打开 **关于与鸣谢**  
选择 **组件来源与许可证** 即可查看随包组件的来源和许可说明

[原生组件与版本记录](native/)　[Java 运行环境声明](native/runtime/notices/)　[Starling 第三方声明](native/starling/assets/starling-notices/)
