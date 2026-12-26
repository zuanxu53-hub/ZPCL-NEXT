package dev.zpcl.nextlab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class GameExitStateTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun configurationUsesLaunchHeapAndVersionRendererAndSurvivesLongOutput() {
        val global = LaunchOptions(memoryMiB = 1024, renderer = Renderer.GL4ES,
            jvmArgs = "-Dpassword=private", gameArgs = "--username private", resolutionPercent = 75)
        val options = VersionOptions(renderer = Renderer.MOBILEGLUES.name).applyTo(global)
        val lines = GameLogFormat.configuration("Test Device", "Android 15", "arm64",
            LaunchSettings.Ram(8192, 3000), "26.3", 3072, options)
        assertTrue(lines.first().startsWith("Device: Test Device"))
        val header = lines.joinToString("\n") { GameLogFormat.event(it, "INFO") }
        assertTrue(header.contains("5192 MiB available"))
        assertTrue(header.contains("-Xmx3072M"))
        assertTrue(header.contains("MobileGlues (libmobileglues.so)"))
        assertTrue(header.contains("75%"))
        assertFalse(header.contains("private"))
        val preview = GameLogFormat.displayOutput(header + "\n" + "game output\n".repeat(5000) + "Crash")
        assertTrue(preview.startsWith(header))
        assertTrue(preview.endsWith("Crash"))
        assertTrue(preview.length <= 28_000)
    }

    @Test fun launcherFailureUsesShortReasonWithoutUiInstructions() {
        val error = java.io.IOException("缺少 libjli.so。请重新安装运行库。\n日志路径")
        assertEquals("Game launch failed (IOException): 缺少 libjli.so", GameLogFormat.failure("Game launch", error))
        val long = java.io.IOException("错误".repeat(28) + "private-value-123" + "信息".repeat(60))
        val line = GameLogFormat.failure("Game launch", long, listOf("private-value-123"))
        assertTrue(line.endsWith("…"))
        assertFalse(line.contains("private"))
        assertEquals("Graphics failed (IOException): EGL_BAD_CONFIG 0x3005",
            GameLogFormat.failure("Graphics", java.io.IOException("EGL_BAD_CONFIG 0x3005")))
    }

    @Test fun zeroFromEitherSourceClearsMarkerWithoutDiagnostics() {
        val marker = File(folder.root, "game.pid")
        val store = GameExitStore(marker)
        for (source in GameExitSource.entries) {
            store.markRunning(42)
            val result = GameExitState.failure(source, 0) { error("No diagnostics for code 0") }
            assertNull(result)
            store.finish(42, result)
            assertFalse(marker.exists())
            assertNull(store.takeFailure())
            assertNull(store.takeDeadGame { false })
        }
    }

    @Test fun nonZeroFromEitherSourceIsDeliveredOnceEvenBeforeGameProcessDies() {
        val marker = File(folder.root, "game.pid")
        val writer = GameExitStore(marker)
        val reader = GameExitStore(marker)
        for ((source, code) in listOf(GameExitSource.JVM_RETURN to 1, GameExitSource.JVM_EXIT to -1)) {
            writer.markRunning(42)
            val result = GameExitState.failure(source, code) { "\n\n本次崩溃原因" }
            writer.finish(42, result)
            assertNull(reader.takeDeadGame { false })
            val failure = checkNotNull(reader.takeFailure())
            assertTrue(failure.details.contains("退出代码 $code"))
            assertTrue(failure.details.endsWith("本次崩溃原因"))
            assertNull(reader.takeFailure())
            assertNull(reader.takeDeadGame { false })
        }
    }

    @Test fun vanishedGameWithoutFailureIsConsumedSilently() {
        val marker = File(folder.root, "game.pid").apply { writeText("42\n") }
        val store = GameExitStore(marker)
        assertNull(store.takeFailure())
        assertNull(store.takeDeadGame { true })
        assertEquals(42, store.takeDeadGame { false }) // caller only clears stale PID; no failure record exists
        assertFalse(marker.exists())
        assertNull(store.takeFailure())
        assertNull(store.takeDeadGame { false })
    }

    @Test fun processRemovalWithoutNativeSignalIsNotAClaimedCrash() {
        assertFalse(hasNativeFatalSignal("游戏进程意外结束。\n12:00:00 I ActivityManager: Process killed"))
        assertFalse(hasNativeFatalSignal(""))
        assertTrue(hasNativeFatalSignal("12:00:00 F libc: Fatal signal 6 (SIGABRT)"))
        assertTrue(hasNativeFatalSignal("Abort message: 'terminating'"))
    }

    @Test fun actualNonZeroJvmExitStillWritesAndDeliversFailure() {
        val marker = File(folder.root, "game.pid")
        val store = GameExitStore(marker)
        store.markRunning(42)
        store.finish(42, GameExitState.failure(GameExitSource.JVM_EXIT, 1) { "crash diagnostics" })
        assertTrue(checkNotNull(store.takeFailure()).details.contains("退出代码 1"))
    }

    @Test fun startupFailureCanBeReportedWithoutAMarker() {
        val store = GameExitStore(File(folder.root, "game.pid"))
        val failure = GameFailure("启动失败", "无法绑定游戏窗口")
        store.finish(42, failure)
        assertEquals(failure, store.takeFailure())
    }

    @Test fun racingExitPathsHandleOnlyOneResult() {
        val exit = GameExitState()
        val count = AtomicInteger()
        val workers = List(8) { thread { exit.complete { count.incrementAndGet() } } }
        workers.forEach { it.join() }
        assertEquals(1, count.get())
    }

    @Test fun redactsKnownTokensAndPrintedCredentialFields() {
        val raw = """Fabric: known-test-token, --accessToken=another-test-token --xuid 123456789 --clientId test-id {"refresh_token":"test-refresh"} Authorization: Bearer test-bearer"""
        val safe = redactGameDiagnostics(raw, listOf("known-test-token"))
        for (secret in listOf("known-test-token", "another-test-token", "123456789", "test-id", "test-refresh", "test-bearer")) {
            assertFalse(safe, secret in safe)
        }
        assertTrue("Fabric:" in safe)
    }
}
