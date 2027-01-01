// SPDX-License-Identifier: GPL-3.0-or-later
package org.lwjgl.glfw;

import java.util.concurrent.ConcurrentHashMap;

// Android owns composition in ImeBridge. Only committed text enters the GLFW
// char stream. Keep the game's per-window IME state separate from cursor grab.
final class AndroidIme {
    private static final ConcurrentHashMap<Long, AndroidIme> windows = new ConcurrentHashMap<>();
    private static AndroidIme state(long w) { return windows.computeIfAbsent(w, k -> new AndroidIme()); }
    private GLFWIMEStatusCallback status;
    private GLFWPreeditCallback preedit;
    private boolean enabled;
    private int[] caret;

    static boolean glfwPlatformSupported(int platform) {
        return platform == GLFW.glfwGetPlatform();
    }
    static GLFWIMEStatusCallback glfwSetIMEStatusCallback(long w, GLFWIMEStatusCallbackI cb) {
        AndroidIme s = state(w);
        GLFWIMEStatusCallback old = s.status;
        s.status = cb == null ? null : new GLFWIMEStatusCallback(cb);
        return old;
    }
    static GLFWPreeditCallback glfwSetPreeditCallback(long w, GLFWPreeditCallbackI cb) {
        AndroidIme s = state(w);
        GLFWPreeditCallback old = s.preedit;
        s.preedit = cb == null ? null : new GLFWPreeditCallback(cb);
        return old;
    }
    static void glfwSetPreeditCursorRectangle(long w, int x, int y, int width, int height) {
        state(w).caret = new int[] {x, y, width, height};
    }
    static int get(long w) { return state(w).enabled ? 1 : 0; }
    static void set(long w, int value) {
        AndroidIme s = state(w);
        if (s.enabled == (value != 0)) return;
        s.enabled = value != 0;
        if (s.status != null) s.status.invoke(w);
    }
    static void destroy(long w) { windows.remove(w); }
}
