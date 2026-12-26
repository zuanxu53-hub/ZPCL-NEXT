package dev.zpcl.nextlab

import android.annotation.SuppressLint
import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager

/**
 * 游戏输入框 ↔ Android 输入法。26.3 打开聊天、告示牌时会调 SDL_StartTextInput（sdl_bridge.c 记下来），
 * 这里轮询到就弹出输入法；输入法提交的文字变成 SDL_EVENT_TEXT_INPUT，退格/回车变成 SDL 按键。
 * 自己是一个 1×1 的透明 View，只为拿到 InputConnection。
 */
@SuppressLint("ViewConstructor")
class ImeBridge(context: Context) : View(context) {
    private val imm = context.getSystemService(InputMethodManager::class.java)
    /** 文字与按键发给谁：26.3 起 SDL，老版本 GLFW。 */
    internal var input: GameInput = SdlGameInput
    var shown = false
        private set

    init { isFocusable = true; isFocusableInTouchMode = true }

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(out: EditorInfo): InputConnection {
        out.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        out.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_DONE
        return object : BaseInputConnection(this, false) {
            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
                if (text.isNotEmpty()) input.text(text.toString())
                return true
            }
            override fun deleteSurroundingText(before: Int, after: Int): Boolean {
                repeat(before.coerceIn(0, 64)) { tap(42, 0x08) }
                repeat(after.coerceIn(0, 64)) { tap(76, 0x7F) }
                return true
            }
            override fun performEditorAction(action: Int): Boolean { tap(PojavInput.SCAN_RETURN, PojavInput.KEY_RETURN); return true }
            override fun sendKeyEvent(e: KeyEvent): Boolean {
                if (e.action != KeyEvent.ACTION_DOWN) return true
                when (e.keyCode) {
                    KeyEvent.KEYCODE_DEL -> tap(42, 0x08)
                    KeyEvent.KEYCODE_FORWARD_DEL -> tap(76, 0x7F)
                    KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> tap(PojavInput.SCAN_RETURN, PojavInput.KEY_RETURN)
                    KeyEvent.KEYCODE_DPAD_LEFT -> tap(80, 0x40000050)
                    KeyEvent.KEYCODE_DPAD_RIGHT -> tap(79, 0x4000004F)
                    else -> e.unicodeChar.takeIf { it > 0 }?.let { input.text(String(Character.toChars(it))) }
                }
                return true
            }
        }
    }

    private fun tap(scan: Int, key: Int) {
        input.key(scan, key, 0, true); input.key(scan, key, 0, false)
    }

    fun show() {
        shown = true
        requestFocus()
        imm?.restartInput(this)
        imm?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
    }

    fun hide() {
        shown = false
        imm?.hideSoftInputFromWindow(windowToken, 0)
    }

    fun toggle() = if (shown) hide() else show()
}
