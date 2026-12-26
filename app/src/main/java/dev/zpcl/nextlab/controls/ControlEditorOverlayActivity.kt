package dev.zpcl.nextlab.controls

/**
 * 从游戏里打开的控件编辑器：透明窗口、跑在 `:game` 进程，直接叠在 GameActivity 上，
 * 背景就是正在运行的游戏画面（GameActivity 只 onPause 不 onStop，Surface 继续渲染）。
 * 布局写进同一个 [ControlStore] 文件，返回游戏时 GameActivity.onResume 重新读取。
 */
class ControlEditorOverlayActivity : ControlEditorActivity() {
    override val overlay get() = true
}
