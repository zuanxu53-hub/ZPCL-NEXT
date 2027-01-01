package dev.zpcl.nextlab

import org.junit.Assert.*
import org.junit.Test

class Java17TagCompatTest {
    @Test fun limitedToReportedGameRuntime() {
        val jre = "jre17-arm64-ab455cd282c1"
        assertTrue(EmbeddedJvm.needsJava17TagCompat(36, "V2506A", jre, true))
        assertFalse(EmbeddedJvm.needsJava17TagCompat(36, "V2506A", jre, false))
        assertFalse(EmbeddedJvm.needsJava17TagCompat(35, "V2506A", jre, true))
        assertFalse(EmbeddedJvm.needsJava17TagCompat(36, "other", jre, true))
        assertFalse(EmbeddedJvm.needsJava17TagCompat(36, "V2506A", "jre21-arm64", true))
        assertFalse(EmbeddedJvm.needsJava17TagCompat(36, "V2506A", "jre17-arm64-replaced", true))
    }
}
