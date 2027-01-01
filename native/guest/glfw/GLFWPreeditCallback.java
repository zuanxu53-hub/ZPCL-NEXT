// SPDX-License-Identifier: GPL-3.0-or-later
package org.lwjgl.glfw;

public final class GLFWPreeditCallback implements GLFWPreeditCallbackI {
    private final GLFWPreeditCallbackI delegate;
    GLFWPreeditCallback(GLFWPreeditCallbackI delegate) { this.delegate = delegate; }
    @Override public void invoke(long window, int count, long text, int blocks, long sizes, int focused, int caret) {
        delegate.invoke(window, count, text, blocks, sizes, focused, caret);
    }
}
