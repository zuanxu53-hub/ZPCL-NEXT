package dev.zpcl.nextlab

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@org.robolectric.annotation.Config(sdk = [35])
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class RustStartupLogTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun publicationRequiresCompleteStableFilesEvenWithoutLog() {
        val home = temp.newFolder()
        val gate = RustPublication()
        fun put(name: String, value: String) = java.io.File(home, "resources/$name").apply {
            parentFile!!.mkdirs()
            writeText(value)
        }
        put("sunrise-resources.json", "{}")
        put("sunrise-prepare.json", """{"output_version":9}""")
        assertFalse(gate.ready(home, 5000))
        put("assets/minecraft/sounds.json", "{}")
        assertFalse(gate.ready(home, 6000))
        put("sunrise-resources.json", """{"data":1}""")
        assertFalse(gate.ready(home, 9100))
        assertTrue(gate.ready(home, 12100))
        RustGame.scheduleGeneration(home, invalidDigest = true)
        assertFalse(gate.ready(home, 15100))
    }

    @Test fun parallelismAndProgressLabelsAreBounded() {
        assertEquals(1, RustPreparation.jobs(8, 7000, true))
        assertEquals(1, RustPreparation.jobs(8, 1300, false))
        assertEquals(2, RustPreparation.jobs(6, 3500, false))
        assertEquals(3, RustPreparation.jobs(8, 7000, false))
        assertEquals("正在整理声音文件", RustPreparation.phase("Adding sounds"))
        assertNull(RustPreparation.phase("private account name"))
    }

    @Test fun revealAcceptsTwoGameFramesEvenWithoutLog() {
        val gate = RustRevealGate()
        val console = IntArray(576) { if (it % 10 == 0) 0xffffff else 0 }
        assertFalse(RustRevealGate.gameImage(console))
        assertFalse(RustRevealGate.gameImage(IntArray(576) { 0xf0f0f0 }))
        val panorama = IntArray(576) { if (it % 2 == 0) 0x778833 else 0xaabbcc }
        val visible = RustRevealGate.gameImage(panorama)
        assertTrue(visible)
        gate.frame(visible)
        assertFalse(gate.ready(1500, false, false, -1))
        gate.frame(false)
        gate.frame(visible)
        assertFalse(gate.ready(2600, false, false, -1))
        gate.frame(visible)
        assertTrue(gate.ready(3200, false, false, -1))
    }

    @Test fun revealWaitsPastBootConsoleAndBoundsMissingHandoff() {
        val gate = RustRevealGate()
        assertFalse(gate.ready(1000, false, false, 1000))
        assertFalse(gate.ready(2000, false, true, 1000))
        assertFalse(gate.ready(4999, false, true, 1000))
        assertTrue(gate.ready(5000, false, true, 1000))
        assertTrue(RustRevealGate().ready(500, true, false, -1))
        assertFalse(RustRevealGate().ready(30000, false, false, -1))
        assertTrue(RustRevealGate().ready(21000, false, false, 1000))
    }

    @Test fun startupWaitsForCurrentGameHandoff() {
        val file = temp.newFile()
        file.writeText("Sunrise: startup handoff 80 ms")
        val log = RustStartupLog(file)
        log.poll()
        assertFalse(log.handoff)
        file.writeText("Sunrise: loading screen shown after 200 ms\n")
        log.poll()
        assertFalse(log.handoff)
        file.appendText("Sunrise: world renderer ready after 400 ms\nSunrise: startup hand")
        log.poll()
        assertTrue(log.renderer)
        assertFalse(log.handoff)
        file.appendText("off 35 ms\n")
        log.poll()
        assertTrue(log.handoff)
    }

    @Test fun preparationFailureDoesNotRevealGame() {
        val file = temp.newFile()
        val log = RustStartupLog(file)
        file.writeText("Sunrise: the game files were not prepared: network error")
        log.poll()
        assertNotNull(log.failure)
        assertFalse(log.resourcesDone)
        assertFalse(log.handoff)
    }

    @Test fun resourceCompletionAcrossReadsAndSanitizedLogTail() {
        val file = temp.newFile()
        val log = RustStartupLog(file)
        file.writeText("Sunrise: preparing: sounds\naccessToken=test-value\nSunrise: the game files were pre")
        log.poll()
        assertFalse(log.resourcesDone)
        assertFalse(log.tail.contains("test-value"))
        assertTrue(log.tail.contains("sounds"))
        file.appendText("pared in 31 s\n")
        log.poll()
        assertTrue(log.resourcesDone)
        assertFalse(log.handoff)
        assertTrue(log.tail.contains("prepared in 31 s"))
        file.appendText((1..120).joinToString("\n",postfix = "\n") { "line $it" })
        log.poll()
        assertTrue(log.tail.lines().size <= 80)
        assertTrue(log.tail.endsWith("line 120"))
    }

    @Test fun manifestAloneCannotEnableLaunch() {
        val home = temp.newFolder()
        val resources = java.io.File(home,"resources").apply { mkdirs() }
        java.io.File(resources, "sunrise-resources.json").writeText("{}")
        assertFalse(RustGame.ready(home))
        val sounds = java.io.File(resources, "assets/minecraft/sounds.json")
        sounds.parentFile!!.mkdirs()
        sounds.writeText("{}")
        assertFalse(RustGame.ready(home))
        RustGame.readyMarker(home).writeText("26.3")
        assertFalse(RustGame.ready(home))
        val stamp = java.io.File(resources,"sunrise-prepare.json")
        for (value in listOf("invalid", """{"output_version":8}""", """{"output_version":"9"}""")) {
            stamp.writeText(value)
            assertFalse(RustGame.ready(home))
        }
        stamp.writeText("""{"output_version":9}""")
        assertTrue(RustGame.ready(home))
        assertFalse(RustGame.needsGeneration(home))
        assertTrue(runCatching { RustGame.scheduleGeneration(home) }.isFailure)
        assertTrue(RustGame.ready(home))
        sounds.writeText("")
        assertFalse(RustGame.ready(home))
    }

    @Test fun incompleteCacheForcesGenerationBeforeLaunch() {
        val home = temp.newFolder()
        val resources = java.io.File(home, "resources").apply { mkdirs() }
        val manifest = java.io.File(resources,"sunrise-resources.json").apply { writeText("{}") }
        java.io.File(resources,"sunrise-prepare.json").writeText("""{"output_version":9}""")
        RustGame.readyMarker(home).writeText("26.3")
        assertTrue(RustGame.needsGeneration(home))
        RustGame.scheduleGeneration(home)
        assertFalse(manifest.exists())
        assertFalse(RustGame.readyMarker(home).exists())
        assertTrue(java.io.File(resources,"sunrise-resources.json.stale").isFile)
    }

    @Test fun conversionRemainsActiveAfterFileTransfer() {
        val downloading = RustTransfer(42, done = 4, total = 5)
        assertEquals(1, downloading.remaining)
        val converting = downloading.copy(done = 5, stage = "转换游戏资源")
        assertEquals(1f, converting.fileFraction, 0f)
        assertEquals(0, converting.remaining)
        assertEquals(42, converting.id)
        assertNotNull(converting.stage)
    }

    @Test fun previousConversionCannotCompleteNewTask() {
        val file = temp.newFile()
        file.writeText("Sunrise: the game files were prepared in 30 s\n")
        val log = RustStartupLog(file)
        log.poll()
        assertFalse(log.resourcesDone)
        file.writeText("Sunrise: preparing: sounds\n")
        log.poll()
        assertFalse(log.resourcesDone)
        file.appendText("Sunrise: the game files were prepared in 42 s\n")
        log.poll()
        assertTrue(log.resourcesDone)
    }

    @Test fun arm64JavaCrashIsNotReportedAsNetworkFailure() {
        val file = temp.newFile()
        val log = RustStartupLog(file)
        file.writeText("Sunrise: resources: No such file or directory\n")
        log.poll()
        assertNull(log.failure)
        file.appendText("Sunrise: the game files were not prepared: Java 25 is needed " +
            "libstarling_java.so -version failed (signal: 6 (SIGABRT))\n" +
            "# Internal Error (assembler_aarch64.hpp:246)\n# Field too big for insn\n")
        log.poll()
        assertTrue(log.failure.orEmpty().contains("ARM64"))
        assertTrue(log.failure.orEmpty().contains("Java 25"))
        assertFalse(log.failure.orEmpty().contains("网络"))
    }
}
