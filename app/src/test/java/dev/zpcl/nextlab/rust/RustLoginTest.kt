// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import org.junit.Assert.*
import org.junit.Test

class RustLoginTest {
    @Test fun loginRulesOverrideGlobalMode() {
        for (local in listOf(false, true)) {
            assertEquals(!local, RustPlayer.useMicrosoft(LoginRule.BOTH, local))
            assertTrue(RustPlayer.useMicrosoft(LoginRule.MICROSOFT_ONLY, local))
            assertFalse(RustPlayer.useMicrosoft(LoginRule.OFFLINE_ONLY, local))
            assertFalse(RustPlayer.useMicrosoft(LoginRule.AUTHLIB, local))
        }
    }

    @Test fun switchingSkinServersDoesNotReuseAnotherSitesAccount() {
        val a = ThirdPartySummary("a", "a", "one", "a", server = "https://a.example/")
        val b = ThirdPartySummary("b", "b", "two", "b", server = "https://b.example")
        val state = ThirdPartyUiState(listOf(a, b), a.id)
        assertEquals(a, state.forServer("https://a.example").active)
        assertNull(state.forServer(b.server).activeId)
        assertEquals(listOf(b), state.forServer(b.server).accounts)
        assertTrue(state.forServer(null).accounts.isEmpty())
    }
}
