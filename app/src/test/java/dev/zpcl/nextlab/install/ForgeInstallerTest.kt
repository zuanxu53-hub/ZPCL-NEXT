package dev.zpcl.nextlab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForgeInstallerTest {
    @Test fun installerUrlIncludesOptionalLegacyBranchClassifier() {
        assertEquals(
            "https://maven.minecraftforge.net/net/minecraftforge/forge/1.9-12.16.1.1938-1.9.0/forge-1.9-12.16.1.1938-1.9.0-installer.jar",
            ForgeInstaller.installerUrl(VanillaLoader.Forge, "1.9", "12.16.1.1938", "1.9.0"),
        )
        // 现代版本或没有分支 classifier 的版本维持原 Maven 坐标。
        assertEquals(
            "https://maven.minecraftforge.net/net/minecraftforge/forge/1.12.2-14.23.5.2859/forge-1.12.2-14.23.5.2859-installer.jar",
            ForgeInstaller.installerUrl(VanillaLoader.Forge, "1.12.2", "14.23.5.2859"),
        )
        // 不接受会注入路径的 classifier。
        assertEquals(
            "https://maven.minecraftforge.net/net/minecraftforge/forge/1.9-12.16.1.1938/forge-1.9-12.16.1.1938-installer.jar",
            ForgeInstaller.installerUrl(VanillaLoader.Forge, "1.9", "12.16.1.1938", "../evil"),
        )
    }

    @Test fun mirrorMetadataProvidesBranchAndInstallerSha1() {
        val json = """[
          {"mcversion":"1.9","version":"12.16.1.1938","branch":"1.9.0","files":[
            {"category":"installer","format":"jar","hash":"d553d460ac3e8c326aaaaab0216a927fc155e623"},
            {"category":"universal","format":"jar","hash":"7a9d9417406b22f255ff1785d1ee0ac7d674a1a0"}
          ]},
          {"mcversion":"1.9","version":"12.16.1.1934","files":[
            {"category":"installer","format":"jar","hash":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}
          ]}
        ]"""
        val actual = ForgeInstaller.parseForgeArtifactInfo(json, "1.9", "12.16.1.1938")
        assertEquals("1.9.0", actual?.branch)
        assertEquals("d553d460ac3e8c326aaaaab0216a927fc155e623", actual?.installerSha1)
    }

    @Test fun metadataParserDoesNotConfuseAdjacentBuildOrAcceptBadHash() {
        val json = """[
          {"mcversion":"1.9","version":"12.16.1.1934","branch":"1.9.0","files":[{"category":"installer","format":"jar","hash":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}]},
          {"mcversion":"1.9","version":"12.16.1.1938","branch":"1.9.0","files":[{"category":"installer","format":"jar","hash":"not-a-sha1"}]}
        ]"""
        val actual = ForgeInstaller.parseForgeArtifactInfo(json, "1.9", "12.16.1.1938")
        assertEquals("1.9.0", actual?.branch)
        assertNull(actual?.installerSha1)
        assertNull(ForgeInstaller.parseForgeArtifactInfo(json, "1.9", "12.16.1.9999"))
    }
}
