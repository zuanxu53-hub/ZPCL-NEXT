package dev.zpcl.nextlab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentRangesTest {
    @Test fun rangesAreContiguousAndCoverAllBytes() {
        val ranges = GameDownloader.segmentRanges(10, 3)
        assertEquals(listOf(0L..2L, 3L..5L, 6L..9L), ranges)
        assertEquals(10L, ranges.sumOf { it.last - it.first + 1 })
    }

    @Test fun dynamicSplitAlwaysCoversTheOriginalRangeWithoutOverlap() {
        val original = 0L until (32L * 1024 * 1024)
        var pending = mutableListOf(original)
        val completed = mutableListOf<LongRange>()
        while (pending.isNotEmpty()) {
            val largest = pending.maxBy { it.last - it.first + 1 }
            pending.remove(largest)
            val halves = GameDownloader.splitRange(largest)
            if (halves == null) completed += largest
            else {
                // 模拟 PCL2：一半分给刚空闲的 worker，另一半留在队列。
                completed += halves.first
                pending += halves.second
            }
        }
        val sorted = completed.sortedBy { it.first }
        assertEquals(original.first, sorted.first().first)
        assertEquals(original.last, sorted.last().last)
        for (i in 1 until sorted.size) assertEquals(sorted[i - 1].last + 1, sorted[i].first)
        assertEquals(original.count().toLong(), sorted.sumOf { it.last - it.first + 1 })
    }

    @Test fun dynamicSplitStopsAtSmallTail() {
        assertEquals(null, GameDownloader.splitRange(0L until (3L * 1024 * 1024)))
        val halves = GameDownloader.splitRange(0L until (8L * 1024 * 1024))
        assertEquals(4L * 1024 * 1024, halves!!.first.last - halves.first.first + 1)
        assertEquals(4L * 1024 * 1024, halves.second.last - halves.second.first + 1)
    }

    @Test fun segmentPlanCapsWorkersAndCoversExactLength() {
        val total = 33L * 1024 * 1024 + 123
        val plan = GameDownloader.segmentPlan(total, parallel = 4)
        assertEquals(4, plan.workerCount)
        assertEquals(0L, plan.initialRanges.first().first)
        assertEquals(total - 1, plan.initialRanges.last().last)
        assertEquals(total, plan.initialRanges.sumOf { it.last - it.first + 1 })
        for (i in 1 until plan.initialRanges.size) {
            assertEquals(plan.initialRanges[i - 1].last + 1, plan.initialRanges[i].first)
        }
    }

    @Test fun segmentPlanClampsConfiguredThreadCount() {
        assertEquals(SystemSetup.MAX_THREADS, GameDownloader.segmentPlan(100_000_000L, 999).workerCount)
        assertEquals(SystemSetup.MIN_THREADS, GameDownloader.segmentPlan(100_000_000L, 0).workerCount)
    }

    @Test fun knownUnreliableRangeHostsAreExcludedLikePcl() {
        assertFalse(GameDownloader.supportsSegmentedHost("https://bmclapi2.bangbang93.com/assets/aa"))
        assertFalse(GameDownloader.supportsSegmentedHost("https://github.com/org/repo/file.jar"))
        assertFalse(GameDownloader.supportsSegmentedHost("https://objects.githubusercontent.com/file"))
        assertTrue(GameDownloader.supportsSegmentedHost("https://piston-data.mojang.com/file.jar"))
    }
}
