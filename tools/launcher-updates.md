# ZPCL NEXT 启动器更新

入口在「更多 → 关于与鸣谢 → 启动器更新」。自动检查默认关闭，开启后启动时检查，每天最多成功检查一次。自动检查不会下载或安装 APK。

## 发布要求

1. 修改 app/build.gradle.kts 中的 versionName 和 versionCode。版本号使用数字格式，例如 0.20.0，版本代码必须高于已发出的安装包。
2. 使用相同的应用 ID 和签名证书构建 ARM64 正式 APK。调试签名与正式签名无法相互覆盖。
3. 在 https://github.com/zuanxu53-hub/ZPCL-NEXT/releases 发布正式 Release，标签与 versionName 一致，可加 v 前缀。在发布正文填写更新说明。
4. 上传一个正式 ARM64 安装包，例如 ZPCL-Next-0.20.0-arm64.apk。确认 GitHub 返回的资产含有 size 和 sha256 格式的 digest。不要把调试包作为正式更新发布。
5. 在旧版同签名应用中手动检查，验证下载、取消、校验、系统安装和更新后数据保留。

客户端读取 GitHub 的 releases/latest，不读取旧版 ZPCL Launcher 的更新清单。草稿和预发布不参与更新。用户可以在系统安装界面取消。签名不一致时请保留原应用，避免丢失本地存档。
