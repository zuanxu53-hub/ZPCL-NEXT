// SPDX-License-Identifier: GPL-3.0-or-later
package org.lwjgl.glfw;

public final class GLFWIMEStatusCallback implements GLFWIMEStatusCallbackI {
    private final GLFWIMEStatusCallbackI delegate;
    GLFWIMEStatusCallback(GLFWIMEStatusCallbackI delegate) { this.delegate = delegate; }
    @Override public void invoke(long window) {
        delegate.invoke(window);
    }
}
