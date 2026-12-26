package org.libsdl.app;

/** SDL 3.4.14 输入法契约（见 SDLActivity 的说明）。文字输入由 ZPCL 的输入层直接投递 SDL 事件。 */
public final class SDLInputConnection {
    private SDLInputConnection() {}

    public static native void nativeCommitText(String text, int newCursorPosition);
    public static native void nativeGenerateScancodeForUnichar(char c);
}
