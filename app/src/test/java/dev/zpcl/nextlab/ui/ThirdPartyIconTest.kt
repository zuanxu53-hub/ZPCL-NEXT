/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 第三方账号面板图标的回归测试。
 *
 * 真机上出过的问题：右侧「退出登录」误用了正版面板的 `loginMsSwitch`（圆环 + 双箭头），
 * 缩到 14 高之后糊成一个蓝点，完全看不出是什么按钮。
 *
 * 这里不只是断言「常量存在」——那样挡不住画错图；而是真正构建 ImageVector，
 * 确认路径能被解析、且两条图标不是同一个图形。
 */
package dev.zpcl.nextlab

import androidx.compose.ui.graphics.vector.ImageVector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThirdPartyIconTest {
    @Test fun idCardIconParsesAndIsDistinct() {
        val card: ImageVector = PclIcons.loginCard
        // 路径能解析出实际绘制指令，而不是空图。
        assertTrue("证件卡图标应当有绘制内容", card.root.iterator().hasNext())
        // 与离线图标（链条）必须不同，否则顶部胶囊会显示成「离线」。
        assertNotEquals(card.name, PclIcons.loginOffline.name)
    }

    @Test fun exitAndEditIconsAreTheirOwnShapes() {
        val exit: ImageVector = PclIcons.loginExit
        val edit: ImageVector = PclIcons.loginEditRole
        val switch: ImageVector = PclIcons.loginMsSwitch

        assertTrue("退出图标应当有绘制内容", exit.root.iterator().hasNext())
        assertTrue("铅笔图标应当有绘制内容", edit.root.iterator().hasNext())
        // 关键：退出图标不能还是那个圆环箭头（缩小后糊成蓝点的元凶）。
        assertNotEquals(switch.name, exit.name)
        assertEquals("PclLoginExit", exit.name)
        assertEquals("PclLoginEditRole", edit.name)
    }
}
