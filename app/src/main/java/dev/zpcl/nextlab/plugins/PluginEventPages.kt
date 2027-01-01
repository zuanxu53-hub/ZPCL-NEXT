// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class EventPage(val key: String, val hash: String, val trigger: String)

@Composable
internal fun PluginEventPages() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val closed = remember { Channel<Unit>(Channel.CONFLATED) }
    val page = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        closed.trySend(Unit)
    }
    LaunchedEffect(context, lifecycle) {
        val store = PluginStore(context)
        val events = Channel<String>(16)
        events.trySend("launcher.started")
        launch {
            PluginEvents.live.collect { (event, _) ->
                if (event != "launcher.started" && event != "timer.minute") events.trySend(event)
            }
        }
        for (event in events) {
            val pages = withContext(Dispatchers.IO) { store.pagesFor(event) }
            for (entry in pages) {
                lifecycle.currentStateFlow.first { it == Lifecycle.State.RESUMED }
                val intent = Intent(context, PluginWebActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION)
                    .putExtra("key", entry.key)
                    .putExtra("hash", entry.hash)
                    .putExtra("trigger", entry.trigger)
                page.launch(intent)
                closed.receive()
            }
        }
    }
}
