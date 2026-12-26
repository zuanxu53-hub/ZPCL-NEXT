/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 悬停态开关。
 */
package dev.zpcl.nextlab

import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember

/**
 * 取代 `collectIsHoveredAsState()`：触屏启动器不显示悬停底色。
 *
 * PCL 原版是桌面程序，指向即亮底；搬到手机上后，模拟器、投屏工具、蓝牙鼠标都会注入 hover 事件，
 * 光标停在哪一行，那一行就一直挂着 color7 底和 color6 描边，看起来像“按钮后面多了一块背景”。
 * 按下反馈（pressed）照常保留。
 */
@Composable
@Suppress("UnusedReceiverParameter")
internal fun InteractionSource.pclHoveredAsState(): State<Boolean> = remember { mutableStateOf(false) }
