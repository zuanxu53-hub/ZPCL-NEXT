// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.zpcl.nextlab.pcltheme.pclPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** Retain labels and fingerprints only. The activity rechecks the archive when opened. */
internal object PluginSlots {
    val revision = MutableStateFlow(0L)
    fun refresh() = revision.update { it + 1 }

    data class Entry(val id: String, val name: String, val command: PluginCommand,
                     val hash: String, val summary: String) {
        fun open(context: Context) = PluginWebActivity.open(context, id + "/" + command.id,
            hash, null, PluginScene(command.slot))
    }

    private var cached: Triple<String,Long,List<Entry>>? = null
    @Synchronized fun load(context: Context, generation: Long): List<Entry> {
        val root = context.applicationContext.filesDir.absolutePath
        cached?.let { if (it.first == root && it.second == generation) return it.third }
        val store = PluginStore(context)
        val entries = if (!store.enabled) emptyList() else store.list()
            .filter { it.api >= 6 && store.active(it) }.flatMap { plugin ->
                val digest = plugin.webDigest()
                plugin.commands.filter { it.slot.dynamic && store.visible(plugin,it) }.map {
                    Entry(plugin.id,plugin.name,it,digest,store.summary(plugin,it))
                }
            }
        cached = Triple(root,generation,entries)
        return entries
    }
}

@Composable
internal fun DynamicPluginSlots(slot: PluginSlot) {
    val context = LocalContext.current
    val generation by PluginSlots.revision.collectAsState()
    val entries by produceState(emptyList<PluginSlots.Entry>(),slot,generation,context) {
        value = withContext(Dispatchers.IO) { PluginSlots.load(context,generation).filter { it.command.slot == slot } }
    }
    if (slot == PluginSlot.SETUP && entries.isNotEmpty()) PclSideGroup("插件")
    for (entry in entries) key(entry.id,entry.command.id) {
        val label = entry.command.title
        when (slot) {
            PluginSlot.NAV -> PclPillButton(label,checked=false,logo=PclIcons.setupPlugin,
                modifier=Modifier.semantics { contentDescription = "插件导航 · " + entry.name + " · " + label }) {
                entry.open(context)
            }
            PluginSlot.SETUP -> PclSideRow(SideEntry(label,PclIcons.setupPlugin),selected=false) {
                entry.open(context)
            }
            PluginSlot.WIDGET -> PclCard(title=label,modifier=Modifier.fillMaxWidth(),
                contentPadding=PaddingValues(start=20.dp,top=40.dp,end=20.dp,bottom=15.dp),
                titleAccessory={ PclTextAction("打开",Modifier.padding(end=8.dp,top=2.dp)) { entry.open(context) } }) {
                if (entry.summary.isNotBlank()) PclText(entry.summary)
                PclText("插件 · " + entry.name,fontSize=12,color=pclPalette.gray2)
            }
            else -> Unit
        }
    }
}

// Load once per opening so enabling a plugin does not interrupt the import dialog.
@Composable
internal fun PluginStartupDialogs() {
    val context = LocalContext.current
    val prompts by produceState(emptyList<Pair<String, StartupPrompt>>(), context) {
        value = withContext(Dispatchers.IO) {
            val store = PluginStore(context)
            if (!store.enabled) emptyList() else store.list().filter(store::active).mapNotNull { plugin ->
                plugin.startupPrompt?.let { plugin.name to it }
            }
        }
    }
    var index by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    var step by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(1) }
    val (name, prompt) = prompts.getOrNull(index) ?: return
    key(index, step) {
        PclMsgDialog(title = prompt.title, onDismiss = {
            index++
            step = 1
        }, buttons = { msg ->
            val advance = {
                val current = index
                val next = step + 1
                msg.close {
                    if (next <= prompt.count) {
                        index = current
                        step = next
                    }
                }
            }
            PclMsgButton(prompt.left, onClick = advance)
            PclMsgButton(prompt.right, PclColorState.Highlight, onClick = advance)
        }) { PclMsgText("$name  ·  $step / ${prompt.count}") }
    }
}
