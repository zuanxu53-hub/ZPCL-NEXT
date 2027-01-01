// SPDX-License-Identifier: GPL-3.0-or-later
package org.lwjgl.glfw;

@FunctionalInterface
public interface GLFWPreeditCallbackI {
    void invoke(long window, int count, long text, int blocks, long sizes, int focused, int caret);
}
