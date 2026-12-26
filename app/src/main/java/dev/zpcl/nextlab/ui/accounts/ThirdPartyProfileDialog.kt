/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 第三方账号多角色选择框。
 *
 * Yggdrasil 的 authenticate 在账号有多个角色时不返回 selectedProfile，
 * 只给 availableProfiles；这时让用户选一个，选定后再绑定。
 * 与正版面板的「选择披风」同一个样式（PclMsgDialog + PclRadioBox）。
 */
package dev.zpcl.nextlab

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun ThirdPartyProfileDialog(
    profiles: List<YggdrasilProfile>,
    onDismiss: () -> Unit,
    onChoose: (YggdrasilProfile) -> Unit,
) {
    var selected by remember(profiles) { mutableStateOf(profiles.firstOrNull()) }
    PclMsgDialog(title = "选择角色", onDismiss = onDismiss, classicTextLayout = true, buttons = { msg ->
        PclWardrobeDialogButton("确定", PclColorState.Highlight) {
            val pick = selected
            if (pick != null) msg.close { onChoose(pick) } else msg.close()
        }
        PclWardrobeDialogButton("取消") { msg.close() }
    }) {
        Column(Modifier.fillMaxWidth().padding(start = 7.dp, end = 15.dp, bottom = 8.dp).selectableGroup()) {
            for (profile in profiles) {
                PclRadioBox(profile.name, profile == selected, Modifier.fillMaxWidth()) { selected = profile }
            }
        }
    }
}
