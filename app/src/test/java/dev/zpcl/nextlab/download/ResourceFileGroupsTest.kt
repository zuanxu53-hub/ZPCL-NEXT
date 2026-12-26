package dev.zpcl.nextlab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResourceFileGroupsTest {
    @Test fun manyVersionsCollapseToMajorMinorFamiliesAndSnapshotGroup() {
        val files = (1..10).map { CatalogFile("v$it.jar", listOf("1.20.$it")) } +
            CatalogFile("snapshot.jar", listOf("25w14a"))
        val choices = resourceVersionChoices(files)
        assertEquals("1.20.x", choices.first())
        assertTrue("快照版" in choices)
        val visible = groupResourceFiles(files, "1.20.x")
        assertEquals(10, visible.sumOf { it.files.size })
        assertTrue(visible.none { it.version == "25w14a" })
    }

    @Test fun fewVersionsStaySpecificAndFilesWithoutVersionsRemainVisible() {
        val files = listOf(CatalogFile("one.jar", listOf("1.20.1")), CatalogFile("any.jar", emptyList()))
        assertEquals(listOf("1.20.1"), resourceVersionChoices(files))
        val groups = groupResourceFiles(files)
        assertEquals("1.20.1", groups.first().version)
        assertNullVersion(groups.last().version)
        assertEquals("any.jar", groups.last().files.single().name)
    }

    private fun assertNullVersion(value: String?) = assertEquals(null, value)
}
