package dev.zpcl.nextlab

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ProbeEvidenceTest {
    @Test fun guestResultRequiresThisSessionAndRealVmFields() {
        val id = ProbeEvidence.newId()
        val data = "$id\n17.0.9\nOpenJDK 64-Bit Server VM\naarch64\n"
        assertEquals("Java 17.0.9 · OpenJDK 64-Bit Server VM · aarch64", ProbeEvidence.validResult(id, data))
        assertNull(ProbeEvidence.validResult(ProbeEvidence.newId(), data)); assertNull(ProbeEvidence.validResult(id, data + "extra"))
        assertNull(ProbeEvidence.validResult(id, "$id\n17\n\naarch64")); assertNull(ProbeEvidence.validResult(id, "$id\n17\nVM\na\u0000b"))
        assertNull(ProbeEvidence.validResult(id, data.replace("aarch64", "amd64")))
        assertNull(ProbeEvidence.validResult(id, data.replace("17.0.9", "21.0.4")))
        assertNull(ProbeEvidence.validResult(id, data.replace("OpenJDK 64-Bit Server VM", "Dalvik")))
        assertNull(ProbeEvidence.validResult(id, data.replace("OpenJDK 64-Bit Server VM", "OpenJDK Server VM")))
    }
    @Test fun probeAlwaysLaunchesItsOwnGuestInTheRequestedSessionWithoutArgvZero() {
        val id = ProbeEvidence.newId()
        val dir = ProbeEvidence.directory(File("private folder").absoluteFile, id)
        val args = ProbeEvidence.guestArguments(dir, id)
        assertEquals(listOf("-cp", File(dir, "next-probe.jar").absolutePath, "dev.zpcl.probe.Check", dir.absolutePath, id), args.takeLast(5))
        assertFalse("java" in args)
        assertTrue(runCatching { ProbeEvidence.guestArguments(dir, ProbeEvidence.newId()) }.isFailure)
        assertTrue(runCatching { ProbeEvidence.guestArguments(File(dir.parentFile.parentFile, id), id) }.isFailure)
    }
    @Test fun invalidRunIdsCannotSelectPaths() {
        for (id in listOf("", "../private", "A".repeat(32), "0".repeat(31))) {
            assertFalse(ProbeEvidence.validId(id)); assertTrue(runCatching { ProbeEvidence.directory(File("."), id) }.isFailure)
        }
    }
}
