// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.net.LocalSocket
import android.net.LocalSocketAddress
import java.io.File
import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** 两种键位共用应用私有的图形控制端点，只有 ZPCL 键位会启动输入线程。 */
internal class RustGameInput(private val endpoint: File, private val unavailable: () -> Unit) : GameInput, AutoCloseable {
    companion object {
        fun endpoint(home: File) = File(home, "next-input.sock")

        fun removeStaleSocket(home: File) {
            val socket = endpoint(home)
            if (socket.exists() && android.system.OsConstants.S_ISSOCK(android.system.Os.lstat(socket.path).st_mode)) {
                java.nio.file.Files.deleteIfExists(socket.toPath())
            }
        }

        fun configure(home: File, enabled: Boolean, server: String? = null, world: String? = null): File {
            val endpoint = endpoint(home)
            val args = File(home, "sunrise-args.txt")
            val marker = "# ZPCL touch input"
            val lines = if (args.isFile) args.readLines().toMutableList() else mutableListOf()
            val i = lines.indexOf(marker)
            if (i >= 0 && lines.getOrNull(i+1) == "--control-socket" && lines.getOrNull(i+2) == endpoint.path) {
                lines.subList(i,i+3).clear()
            }
            val targetMarker = "# ZPCL quick join"
            val j = lines.indexOf(targetMarker)
            if (j >= 0 && lines.size >= j + 3 && lines[j + 1] in listOf("--server", WorldQuickPlay.FLAG))
                lines.subList(j, j + 3).clear()
            if (enabled && world != null) {
                WorldQuickPlay.checkName(world, rust = true)
                lines.addAll(listOf(targetMarker, WorldQuickPlay.FLAG, world))
            } else if (enabled && !server.isNullOrBlank()) {
                require(VersionOptions.validServer(server) && server.none { it.isISOControl() })
                lines.addAll(listOf(targetMarker,"--server",server.trim()))
            }
            if (enabled) lines.addAll(listOf(marker,"--control-socket",endpoint.path))
            if (enabled || i >= 0 || j >= 0) {
                val temp = File(home, "next-input.tmp")
                temp.writeText(lines.joinToString("\n", postfix = "\n"))
                java.nio.file.Files.move(temp.toPath(), args.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }
            return endpoint
        }

        fun keyName(scan: Int): String? = when (scan) {
            in 4..29 -> ('a' + (scan - 4)).toString()
            in 30..38 -> (scan - 29).toString()
            39 -> "0"
            40 -> "enter"
            41 -> "esc"
            42 -> "backspace"
            43 -> "tab"
            44 -> "space"
            56 -> "slash"
            in 58..69 -> "f${scan-57}"
            75 -> "pageup"
            78 -> "pagedown"
            in 79..82 -> listOf("right","left","down","up")[scan-79]
            224,228 -> "ctrl"
            225,229 -> "shift"
            227,231 -> "super"
            else -> null
        }
    }

    var live = RustLiveSettings()
    private val queue = ArrayBlockingQueue<String>(128)
    @Volatile private var closed = false
    @Volatile private var socket: LocalSocket? = null
    @Volatile var titleScreen = true
        private set
    @Volatile private var playing = false
    @Volatile private var selected = 1
    private val screen = Regex(""""screen"\s*:\s*"([^"]+)"""")
    private val slot = Regex(""""selected"\s*:\s*(\d)""")
    private val worker = thread(name = "Rust touch input", isDaemon = true) {
        var failures = 0
        while (!closed) {
            try {
                LocalSocket().use { client ->
                    socket = client
                    client.connect(LocalSocketAddress(endpoint.path, LocalSocketAddress.Namespace.FILESYSTEM))
                    client.soTimeout = 3000
                    val reader = client.inputStream.bufferedReader()
                    val output = client.outputStream
                    var nextStatus = 0L
                    if (failures > 0) queue.offer("release")
                    while (!closed) {
                        val now = android.os.SystemClock.uptimeMillis()
                        val command = if (now >= nextStatus) "status"
                            else queue.poll(nextStatus - now, TimeUnit.MILLISECONDS) ?: "status"
                        output.write((command + "\n").toByteArray())
                        val reply = reader.readLine() ?: throw IOException()
                        if (command == "status") {
                            val current = screen.find(reply)?.groupValues?.get(1)
                            titleScreen = current == "title"
                            playing = current == "playing"
                            slot.find(reply)?.groupValues?.get(1)?.toIntOrNull()?.let { selected = it }
                            nextStatus = android.os.SystemClock.uptimeMillis() + 300
                            failures = 0
                        }
                    }
                }
            } catch (_: InterruptedException) { break }
            catch (_: IOException) {
                queue.clear()
                if (++failures == 12 && !closed) unavailable()
                if (!closed) android.os.SystemClock.sleep(400)
            } finally { socket = null }
        }
    }

    private fun send(command: String) {
        if (closed) return
        if (!queue.offer(command)) {
            queue.clear()
            queue.offer("release")
        }
    }
    override fun close() {
        closed = true
        worker.interrupt()
        runCatching { socket?.close() }
    }
    override fun key(scancode: Int, keycode: Int, mods: Int, down: Boolean) {
        val key = keyName(live.scan(scancode)) ?: return
        send("key $key " + if (down) "down" else "up")
    }
    override fun mouseButton(button: Int, down: Boolean, x: Float, y: Float, glfwMods: Int) {
        val name = when(button) { 1 -> "left"; 2 -> "middle"; 3 -> "right"; else -> return }
        send("mouse $name " + if (down) "down" else "up")
    }
    fun selectSlot(slot: Int) {
        if (!playing || slot !in 1..9) return
        selected = slot
        send("hotbar $selected")
    }
    override fun wheel(x: Float, y: Float) {
        if (!playing || y == 0f) return
        selectSlot((selected - 1 - y.toInt()).mod(9) + 1)
    }
    override fun mouseMove(x: Float, y: Float, dx: Float, dy: Float) {
        if (playing && (dx != 0f || dy != 0f)) send("turn ${dx*0.15f*live.gainX} ${dy*0.15f*live.gainY}")
    }
    override fun text(s: String) = send("type " + s.filterNot { it.isISOControl() })
    override fun hardwareKey(scan: Int, code: Int, mods: Int, down: Boolean, repeat: Boolean, raw: Int) =
        key(scan, code, mods, down)
    override fun grabbed() = if (playing) 1 else 0
    override fun gameSize(out: IntArray) = false
    override fun takeWarp(out: FloatArray) = false
    override fun cursorShape() = 0
    override fun textInputActive() = -1
}
