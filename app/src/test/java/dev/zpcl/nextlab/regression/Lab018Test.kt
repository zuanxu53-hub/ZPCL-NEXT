package dev.zpcl.nextlab

import org.junit.Assert.*
import org.junit.Test

class Lab018Test {
    private fun p(id: String, src: CatalogSource) = CatalogProject(id, id, "", 0, "https://x/$id", src)
    private fun page(src: CatalogSource, vararg ids: String, next: Int? = 20) =
        CatalogPage(ids.map { p(it, src) }, ids.size * 10, next)

    @Test fun mergeInterleavesAllSources() {
        val m = mergeCatalogPages(listOf(
            Result.success(page(CatalogSource.MODRINTH, "a1", "a2", "a3")),
            Result.success(page(CatalogSource.CURSEFORGE_MIRROR, "b1", "b2", next = null)),
        ), 0)
        assertEquals(listOf("a1", "b1", "a2", "b2", "a3"), m.projects.map { it.id })
        assertEquals(50, m.total)
        assertEquals(20, m.nextOffset)
        assertNull(m.notice)
    }

    @Test fun partialFailureKeepsResultsWithNotice() {
        val m = mergeCatalogPages(listOf(
            Result.failure(OnlineCatalogException("超时")),
            Result.success(page(CatalogSource.MODRINTH, "a1", next = null)),
        ), 0)
        assertEquals(listOf("a1"), m.projects.map { it.id })
        assertNull(m.nextOffset)
        assertTrue(m.notice!!.contains("超时"))
    }

    @Test fun allFailuresThrow() {
        val e = runCatching {
            mergeCatalogPages(listOf(Result.failure<CatalogPage>(OnlineCatalogException("断网"))), 0)
        }.exceptionOrNull()
        assertTrue(e is OnlineCatalogException)
        assertEquals("断网", e!!.message)
    }
}
