package dev.zpcl.nextlab

import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class DownloadSpeedTest {
    @Test fun failedRangeOnlyRequestsRemainingBytes() = runBlocking {
        val requests = mutableListOf<Pair<String, Long>>()
        GameDownloader.transferRange(100, 199, listOf("mirror", "origin")) { source, offset, advance ->
            requests.add(source to offset)
            if (source == "mirror") {
                advance(73)
                throw IOException("connection lost")
            }
            advance(200 - offset)
        }
        assertEquals(listOf("mirror" to 100L, "origin" to 173L), requests)
    }

    @Test fun repeatedFailureIsBounded() {
        var calls = 0
        assertThrows(IOException::class.java) {
            runBlocking {
                GameDownloader.transferRange(0, 9, listOf("origin")) { _, _, _ ->
                    calls++
                    throw IOException("failed")
                }
            }
        }
        assertEquals(2, calls)
    }

    @Test fun queueRefillsWithoutWaitingForSlowTask() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val active = AtomicInteger()
        val visited = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()
        withTimeout(5000) {
            GameDownloader.runQueue(100, 2) { id ->
                assertTrue(active.incrementAndGet() <= 2)
                assertTrue(visited.add(id))
                if (id == 0) gate.await()
                if (id == 99) gate.complete(Unit)
                active.decrementAndGet()
            }
        }
        assertEquals(100, visited.size)
    }

    @Test fun dualHashCacheSkipsNetworkAndCountsFiles() {
        val dir = java.nio.file.Files.createTempDirectory("download-cache").toFile()
        try {
            val tasks = (1..50).map { i ->
                val file = File(dir, "$i").apply { writeText("abc") }
                DownloadTask(file, "invalid", "a9993e364706816aba3e25717850c26c9cd0d89d", 3L,
                    sha512 = "ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f")
            }
            val p = DownloadProgress()
            runBlocking { GameDownloader.fetchAll(tasks, DownloadSource.Auto, p, 3) }
            assertEquals(50, p.doneFiles.get())
            assertEquals(0L, p.totalBytes.get())
            assertEquals(0L, p.bytes.get())
            assertFalse(GameDownloader.satisfied(tasks.first().copy(sha512 = "0".repeat(128))))
        } finally { dir.deleteRecursively() }
    }
}
