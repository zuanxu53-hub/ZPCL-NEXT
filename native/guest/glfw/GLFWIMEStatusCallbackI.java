// SPDX-License-Identifier: GPL-3.0-or-later
package org.lwjgl.glfw;

@FunctionalInterface
public interface GLFWIMEStatusCallbackI {
    void invoke(long window);
}
