package dev.zpcl.nextlab

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MicrosoftCapesTest {
    @Test fun listsOwnedCapesInProfileOrderAndKeepsActiveSelection() {
        val profile = JsonParser.parseString("""{
            "skins": [{"id":"skin-id","state":"ACTIVE"}],
            "capes": [
                {"id":"first","alias":"Migrator","state":"INACTIVE"},
                {"id":"second","alias":"New Cape","state":"ACTIVE"}
            ]
        }""").asJsonObject
        val capes = MicrosoftCapes.parse(profile)
        assertEquals(listOf("迁移者披风", "New Cape"), capes.map { it.name })
        assertEquals("second", capes.single { it.active }.id)
    }

    @Test fun emptyCapeListAllowsTheNoCapeOption() {
        val profile = JsonParser.parseString("""{"capes":[]}""").asJsonObject
        assertTrue(MicrosoftCapes.parse(profile).isEmpty())
    }
}
