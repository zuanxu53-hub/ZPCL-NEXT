package dev.zpcl.nextlab

import org.junit.Assert.*
import org.junit.Test

class DeskTest {
    private fun profile(id: String = "a", name: String = "生存") = UiProfile(id, name, "1.21.1", 1024)
    private fun release(vararg lines: String) = ReleaseReader.kotlinInspect(lines.joinToString("\r\n").toByteArray())
    private fun imported(raw: String) = ProfileImport.read(raw.byteInputStream())

    @Test fun neoForgeOfficialKeepsOnlyExactMinecraftSeriesAndSortsNumericBuilds() {
        val catalog = VanillaLoaderCatalog
        fun values(game: String): List<String> {
            val endpoint = checkNotNull(catalog.endpoint(VanillaLoader.NeoForge, game, VanillaLoaderSource.Auto))
            assertEquals("maven.neoforged.net", endpoint.uri.host)
            assertEquals("/api/maven/versions/releases/net/neoforged/neoforge", endpoint.uri.path)
            return catalog.decode(endpoint, CatalogJson.read("""{"versions":[
                "26.3.0.9-beta","26.3.0.118","26.3.0.76","26.3.0.118","26.3.1.130","26.30.0.132",
                "26.3.0.0-alpha.10+snapshot-2","26.3.0.0-alpha.9+snapshot-2","26.3.0.0-alpha.40+snapshot-1",
                "21.0.167","21.1.268","20.2.93"
            ]}""".byteInputStream()))
        }
        assertEquals(listOf("26.3.0.118", "26.3.0.76", "26.3.0.9-beta"), values("26.3"))
        assertEquals(listOf("26.3.1.130"), values("26.3.1"))
        assertEquals(listOf("26.3.0.0-alpha.10+snapshot-2", "26.3.0.0-alpha.9+snapshot-2"), values("26.3-snapshot-2"))
        assertEquals(listOf("21.0.167"), values("1.21"))
        assertEquals(listOf("20.2.93"), values("1.20.2"))
        assertEquals("稳定版", catalog.neoForgeVersionInfo("26.3.0.118"))
        assertEquals("测试版", catalog.neoForgeVersionInfo("26.3.0.75-beta"))
        assertNull(catalog.endpoint(VanillaLoader.NeoForge, "1.19.4", VanillaLoaderSource.Official))
        assertNull(catalog.endpoint(VanillaLoader.NeoForge, "26.3/../evil", VanillaLoaderSource.Auto))
    }

    @Test fun neoForgeMirrorExtractsOnlyVersionDirectoriesAndHandlesLegacyArtifact() {
        val catalog = VanillaLoaderCatalog
        val endpoint = checkNotNull(catalog.endpoint(VanillaLoader.NeoForge, "1.20.1", VanillaLoaderSource.Mirror))
        assertEquals("bmclapi2.bangbang93.com", endpoint.uri.host)
        assertEquals("/neoforge/meta/api/maven/details/releases/net/neoforged/forge", endpoint.uri.path)
        val fixture = CatalogJson.read("""{"files":[{"name":"1.20.1-47.1.105","type":"DIRECTORY"},
            {"name":"1.20.1-47.1.9","type":"DIRECTORY"},{"name":"1.20.1-47.1.82","type":"DIRECTORY"},
            {"name":"1.20.1-47.1.210","type":"FILE"},{"name":"20.2.10","type":"DIRECTORY"}]}""".byteInputStream())
        assertEquals(listOf("1.20.1-47.1.105", "1.20.1-47.1.9"), catalog.decode(endpoint, fixture))
        assertEquals("稳定版", catalog.neoForgeVersionInfo("1.20.1-47.1.105"))
    }

    @Test fun titleBarHasFiveDestinationsAndVersionPickerBelongsToHome() {
        assertEquals(listOf("启动", "下载", "联机", "设置", "更多"), Tab.titleTabs.map { it.title })
        assertEquals(Tab.HOME, Tab.INSTANCES.primary)
        for (tab in Tab.titleTabs) assertEquals(tab, tab.primary)
        for (tab in Tab.entries) assertEquals(tab, Tab.restore(tab.name))
        assertEquals(Tab.HOME, Tab.restore(null)); assertEquals(Tab.HOME, Tab.restore("unknown"))
    }
    @Test fun uiScaleMatchesClassicAutoSeventyFiveAndPresets() {
        assertEquals(0.75f, PclUiScale.Auto.factor, 0.0001f)
        assertEquals(listOf(0, 50, 75, 100, 110, 125, 150), PclUiScale.entries.map { it.percent })
        for (preset in PclUiScale.entries) assertEquals(preset, PclUiScale.restore(preset.percent))
        assertEquals(PclUiScale.Auto, PclUiScale.restore(999))
        assertEquals(1.25f, PclUiScale.OneQuarter.factor, 0.0001f)
    }
    @Test fun classicIconFitPreservesAspectRatioAndCapsWideIcons() {
        assertEquals(18f to 18f, pclIconFit(800f, 800f, 24f, 18f))
        assertEquals(24f to 12f, pclIconFit(800f, 400f, 24f, 18f))
        assertEquals(9f to 18f, pclIconFit(400f, 800f, 24f, 18f))
    }
    @Test fun classicVectorsParseAndUseTightViewports() {
        val icons = with(PclIcons) {
            listOf(titleLogo, close, minimize, back, navHome, navDownload, navLink, navSetup, navOther,
                instanceOverview, instanceMod, instanceExport, openFolder, selectCreateFolder,
                selectAddExistFolder, dlGame, dlResourcePack, dlShader, otherHelp, otherAbout,
                otherTools, otherFeedback, otherVote, setupLaunch, setupUi, search, loginMicrosoft,
                loginOffline, personFill, check, cardSwap, setupPlugin)
        }
        assertEquals(32, icons.map { it.name }.toSet().size)
        for (icon in icons) {
            assertTrue(icon.name, icon.viewportWidth.isFinite() && icon.viewportWidth > 0f)
            assertTrue(icon.name, icon.viewportHeight.isFinite() && icon.viewportHeight > 0f)
        }
        val added = with(PclIcons) { listOf(favorite, favoriteFill, trash, gear, wrench, globe, photo, server, addCircle) }
        for (icon in added) assertTrue(icon.name, icon.viewportWidth in 100f..1000f && icon.viewportHeight in 100f..1000f)
        assertEquals(15f, PclIcons.minimize.viewportWidth, 0.01f)
        assertEquals(2f, PclIcons.minimize.viewportHeight, 0.01f)
        assertEquals(802.304f, PclIcons.instanceMod.viewportHeight, 0.1f)
        assertNotEquals(PclIcons.instanceMod.name, PclIcons.setupPlugin.name)
        assertSame(PclIcons.dlGame, PclIcons.dlDataPack)
    }
    @Test fun versionPickerSearchesLocalNamesAndVersionIds() {
        val rows = listOf(profile(), profile("b", "Snapshot Run").copy(version = "26w04a"))
        assertEquals(rows, filterDeskProfiles(rows, "  "))
        assertEquals(listOf(rows[0]), filterDeskProfiles(rows, "生存"))
        assertEquals(listOf(rows[1]), filterDeskProfiles(rows, " snapshot "))
        assertEquals(listOf(rows[1]), filterDeskProfiles(rows, "26W04A"))
        assertTrue(filterDeskProfiles(rows, "missing").isEmpty())
    }
    @Test fun localNameIsPlainDisplayText() {
        assertEquals("玩家 A", cleanDisplayName(" 玩家 A "))
        assertEquals("a".repeat(32), cleanDisplayName("a".repeat(32)))
        for (bad in listOf("", "   ", "a".repeat(33), "用户\u202e", "a\nb")) assertNull(cleanDisplayName(bad))
    }
    @Test fun serverListRoundTripsWithoutConnectingAndCanRemoveByAddress() {
        val first = ServerBook().add("  朋友  ", "Play.Example.org:02556")
        val next = first.add("测试", "[2001:DB8::1]:25565")
        assertEquals(listOf(SavedServer("朋友", "play.example.org:2556"), SavedServer("测试", "[2001:db8::1]:25565")), ServerBook.decode(next.encode()).entries)
        assertEquals(first.entries, next.remove("[2001:db8::1]:25565").entries)
        assertTrue(ServerBook.decode(null).entries.isEmpty())
        assertTrue(runCatching { first.add("重复", "PLAY.EXAMPLE.ORG:2556") }.isFailure)
    }
    @Test fun malformedAddressOrCorruptAddressBookIsNotShownAsValid() {
        for (bad in listOf("https://example.org", "name@host", "host:0", "host:65536", "host:", "256.0.0.1", "foo\nbar", "[wrong]:12")) {
            assertTrue(bad, runCatching { ServerBook().add("地址", bad) }.isFailure)
        }
        for (bad in listOf("{}", "[{}]", "[{\"nickname\":1,\"address\":\"test\"}]")) assertTrue(runCatching { ServerBook.decode(bad) }.isFailure)
    }
    @Test fun firstProfileBecomesActiveAndEditingDoesNotDuplicate() {
        val b = ProfileBook().put(profile()).put(profile().copy(name = "探索", memoryMiB = 1536))
        assertEquals("探索", b.active?.name); assertEquals(1536, b.active?.memoryMiB); assertEquals(1, b.profiles.size)
    }
    @Test fun switchingAndRemovingDoesNotLeaveStaleSelection() {
        val b = ProfileBook().put(profile()).put(profile("b", "冒险")).select("b")
        assertEquals("b", b.activeId); assertEquals("a", b.remove("b").activeId)
        assertNull(b.remove("b").remove("a").activeId); assertEquals(b, b.select("unknown"))
    }
    @Test fun invalidSettingsAndDuplicateNamesAreRejected() {
        val b = ProfileBook().put(profile()); val p = profile("b", "新建")
        for (x in listOf(p.copy(version = "../world"), p.copy(memoryMiB = 5), p.copy(name = "  "), p.copy(name = "生存"), p.copy(version = ""))) assertNotNull(b.validationError(x))
        assertNull(b.validationError(p.copy(version = "26w01a", memoryMiB = 4096)))
    }
    @Test fun acceptsOpenJdkFieldsRegardlessOfOrderAndLineEnding() {
        assertEquals(RuntimeRelease("17.0.11+9", "aarch64"), release("# OpenJDK", "OS_ARCH=\"aarch64\"", "JAVA_VERSION=\"17.0.11+9\"", "OTHER=value"))
    }
    @Test fun rejectsNonMetadataAndTruncatedOrRepeatedFields() {
        for (bad in listOf("", "JAVA_VERSION=\"17\"", "JAVA_VERSION=17\nOS_ARCH=", "JAVA_VERSION=17\nJAVA_VERSION=21\nOS_ARCH=x86", "JAVA_VERSION=17\nOS_ARCH=x86\u0000", "JAVA_VERSION=\"17\nOS_ARCH=x86", "JAVA_VERSION=17;other\nOS_ARCH=x86")) assertNull(ReleaseReader.kotlinInspect(bad.toByteArray()))
    }
    @Test fun shippingReleaseReaderUsesTheSameContractAsTheKotlinParser() {
        val valid = "OS_ARCH=arm64\rJAVA_VERSION=21.0.6+7\r".toByteArray()
        assertEquals(RuntimeRelease("21.0.6+7", "arm64"), ReleaseReader.inspect(valid))
        for (bad in listOf(byteArrayOf(0xff.toByte()), "OS_ARCH=arm64\nJAVA_VERSION=17\nOS_ARCH=x86".toByteArray())) {
            assertNull(ReleaseReader.inspect(bad))
        }
    }
    @Test fun enforcesExactDocumentSizeLimit() {
        assertEquals(65536, ReleaseReader.bounded(ByteArray(65536).inputStream())?.size)
        assertNull(ReleaseReader.bounded(ByteArray(65537).inputStream()))
        assertNull(ReleaseReader.kotlinInspect(ByteArray(65537)))
    }
    @Test fun reportsAbiMatchForAllSupportedAbisWithoutClaimingRunnable() {
        assertTrue(RuntimeRelease("17", "aarch64").matchesAny(listOf("arm64-v8a", "armeabi-v7a")))
        assertTrue(RuntimeRelease("8", "i686").matchesAny(listOf("x86_64", "x86")))
        assertFalse(RuntimeRelease("21", "amd64").matchesAny(listOf("arm64-v8a")))
        val checks = preflight(ProfileBook(), RuntimeRelease("21", "amd64"), listOf("arm64-v8a"), true).joinToString()
        assertTrue(checks.contains("不匹配")); assertTrue(checks.contains(":game")); assertTrue(checks.contains("验证并安装"))
    }
    @Test fun embeddedEngineDoesNotTreatMetadataOrProfilesAsAnInstalledRuntime() {
        val checks = preflight(ProfileBook(), null, emptyList(), false).joinToString()
        assertTrue(checks.contains("尚未选择")); assertTrue(checks.contains("尚未安装")); assertTrue(checks.contains("无需安装外部启动器"))
    }
    @Test fun onlyImportsHarmlessProfileMetadata() {
        val profiles = imported("""{"authenticationDatabase":{"ignore":{"accessToken":"NOT_A_REAL_TOKEN"}},"profiles":{"p1":{"name":"测试","lastVersionId":"1.21.1","gameDir":"/no","javaArgs":"-Xmx9G"},"custom":{"lastVersionId":"latest-release"},"bad":{"name":"坏","lastVersionId":"../other"}}}""")
        assertEquals(listOf("测试", "custom"), profiles.map { it.name }); assertEquals("latest-release", profiles.last().version)
        assertTrue(profiles.all { it.memoryMiB == 1024 && it.id.isNotBlank() }); assertNotEquals(profiles[0].id, profiles[1].id)
    }
    @Test fun refusesUnsupportedProfileDocuments() {
        for (bad in listOf("{}", "{\"profiles\":[]}", "{\"profiles\":{},\"profiles\":{}}", "{\"profiles\":{}} trailing", "[1]", "x".repeat(ProfileImport.LIMIT+1))) {
            assertTrue(runCatching { imported(bad) }.isFailure)
        }
    }
}
