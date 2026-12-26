package dev.zpcl.nextlab

internal fun preflight(book: ProfileBook, runtime: RuntimeRelease?, supportedAbis: List<String>, installed: Boolean): List<String> = buildList {
    val p = book.active
    add(if (p == null) "版本：尚未选择配置。可到版本页新建或导入。" else "版本：${p.name} · ${p.version}，内存 ${if (p.memoryMiB == 0) "跟随「设置 → 启动」" else "${p.memoryMiB} MiB"}。")
    add(if (installed) "运行时：私有目录已有本应用验证并安装的运行时文件。" else "运行时：尚未安装。启动时需先准备运行时。")
    if (runtime != null) add(if (runtime.matchesAny(supportedAbis)) "手动检查的描述文件：${runtime.summary}，架构相符；不是已启动的证明。" else "手动检查的描述文件：${runtime.summary}，与设备架构不匹配。")
    if (p?.version == "1.21.1") add("版本兼容性：Minecraft 1.21.1 需要 Java 21；此包已内置 Java 21，首次使用时自动解压。")
    add("启动路径：本应用的 :game 进程；无需安装外部启动器。引擎自检与进入 Minecraft 是两项独立验证。")
}
