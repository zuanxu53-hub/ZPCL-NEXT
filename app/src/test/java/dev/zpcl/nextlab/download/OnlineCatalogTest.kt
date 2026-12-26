package dev.zpcl.nextlab

import com.google.gson.JsonElement
import java.net.URI
import java.net.URLDecoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class OnlineCatalogTest {
    private val api = OnlineCatalogApi
    private val mod = CatalogQuery(CatalogCategory.MOD, CatalogSource.MODRINTH)
    private val cf = mod.copy(source = CatalogSource.CURSEFORGE_MIRROR)
    private val manifest = """
        {"latest":{"release":"26.1","snapshot":"26.2-snapshot-1"},"versions":[
          {"id":"26.2-snapshot-1","type":"snapshot","releaseTime":"2026-04-07T00:00:00+00:00"},
          {"id":"26w14a","type":"snapshot","releaseTime":"2026-04-01T00:00:00+00:00"},
          {"id":"26.1","type":"release","releaseTime":"2026-03-24T00:00:00+00:00"},
          {"id":"b1.7.3","type":"old_beta","releaseTime":"2011-07-08T00:00:00+00:00"}
        ]}
    """.trimIndent()

    @Test fun versionsKeepManifestOrderAndClassifyKnownAprilFoolsBeforeUpstreamType() {
        val result = api.manifest(json(manifest))
        assertEquals("26.1", result.release)
        assertEquals("26.2-snapshot-1", result.snapshot)
        assertEquals(listOf(VersionKind.SNAPSHOT, VersionKind.APRIL_FOOLS, VersionKind.RELEASE, VersionKind.LEGACY),
            result.versions.map { it.kind })
        assertEquals("2026-04-07T00:00:00+00:00", result.versions.first().releaseTime)
        for (id in listOf("26w14a", "25w14craftmine", "24w14potato", "23w13a_or_b", "22w13oneBlockAtATime",
            "20w14infinite", "20w14∞", "3D Shareware v1.34", "1.RV-Pre1", "15w14a", "2.0_blue", "2.0_red", "2.0_purple")) {
            assertEquals(id, VersionKind.APRIL_FOOLS, api.versionKind(id, "release"))
        }
        assertEquals(VersionKind.LEGACY, api.versionKind("a1.2.6", "old_alpha"))
        assertEquals(VersionKind.SNAPSHOT, api.versionKind("26w14b", "snapshot"))
        assertEquals(VersionKind.OTHER, api.versionKind("unknown", "unknown"))
    }

    @Test fun manifestUsesMirrorOnlyOnFailureAndNeverSwallowsCancellation() {
        runBlocking {
            val primary = api.mojangManifest
            val fallback = api.fallbackManifest
            val bmcl = api.bmclManifest
            assertEquals("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json", primary.toString())
            assertEquals("https://launchermeta.mojang.com/mc/game/version_manifest_v2.json", fallback.toString())
            assertEquals("https://bmclapi2.bangbang93.com/mc/game/version_manifest_v2.json", bmcl.toString())
            val calls = mutableListOf<URI>()
            assertEquals("26.1", api.versions { uri, decode -> calls.add(uri); decode(json(manifest)) }.release)
            assertEquals(listOf(primary), calls)
            calls.clear()
            assertEquals("26.1", api.versions { uri, decode ->
                calls.add(uri)
                decode(json(if (uri == primary) "{}" else manifest))
            }.release)
            assertEquals(listOf(primary, fallback), calls)
            calls.clear()
            assertEquals("26.1", api.versions { uri, decode ->
                calls.add(uri)
                decode(json(if (uri == bmcl) manifest else "{}"))
            }.release)
            assertEquals(listOf(primary, fallback, bmcl), calls)
            calls.clear()
            val cancelled = CancellationException("取消")
            try {
                api.versions { uri, _ -> calls.add(uri); throw cancelled }
                fail("应传播取消异常")
            } catch (e: CancellationException) {
                assertSame(cancelled, e)
            }
            assertEquals(listOf(primary), calls)
        }
    }

    @Test fun modrinthFileListFallsBackBothDirectionsAndReportsBothFailures() = runBlocking {
        val project = CatalogProject("Ab1234CD", "示例", "", 0, "https://modrinth.com/project/Ab1234CD", CatalogSource.MODRINTH)
        val calls = mutableListOf<Pair<String, CatalogSource>>()
        val result = OnlineCatalog.filesWithFallback(project, mod) { uri, source ->
            calls += uri.host to source
            if (source == CatalogSource.MODRINTH) throw OnlineCatalogException("DNS 失败")
            listOf(CatalogFile("pack.mrpack", emptyList()))
        }
        assertEquals("pack.mrpack", result.single().name)
        assertEquals(listOf("api.modrinth.com" to CatalogSource.MODRINTH,
            "mod.mcimirror.top" to CatalogSource.MODRINTH_MIRROR), calls)

        calls.clear()
        OnlineCatalog.filesWithFallback(project.copy(source = CatalogSource.MODRINTH_MIRROR),
            mod.copy(source = CatalogSource.MODRINTH_MIRROR)) { uri, source ->
            calls += uri.host to source
            if (source == CatalogSource.MODRINTH_MIRROR) throw OnlineCatalogException("连接超时")
            listOf(CatalogFile("pack.mrpack", emptyList()))
        }
        assertEquals(listOf("mod.mcimirror.top" to CatalogSource.MODRINTH_MIRROR,
            "api.modrinth.com" to CatalogSource.MODRINTH), calls)

        val error = assertThrows(OnlineCatalogException::class.java) {
            runBlocking {
                OnlineCatalog.filesWithFallback(project, mod) { uri, _ ->
                    throw OnlineCatalogException("不可达：${uri.host}")
                }
            }
        }
        assertTrue(error.message.orEmpty().contains("api.modrinth.com"))
        assertTrue(error.message.orEmpty().contains("mod.mcimirror.top"))
    }

    @Test fun modrinthSearchEncodesQueryExactlyOnceAndUsesAndFacets() {
        val keyword = "冒险 +&=#*%"
        val query = mod.copy(keyword = keyword, gameVersion = "20w14∞", tag = "worldgen",
            loader = CatalogLoader.NEOFORGE, sort = CatalogSort.DOWNLOADS)
        val uri = api.searchUri(query, 40)
        assertEquals("api.modrinth.com", uri.host)
        assertEquals("/v2/search", uri.path)
        assertNull(uri.rawFragment)
        assertTrue(uri.rawQuery.contains("%20%2B%26%3D%23%2A%25"))
        assertEquals(mapOf("query" to keyword, "offset" to "40", "limit" to "20", "index" to "downloads",
            "facets" to """[["project_type:mod"],["versions:20w14∞"],["categories:neoforge"],["categories:worldgen"]]"""),
            parameters(uri))
        val mirror = api.searchUri(query.copy(source = CatalogSource.MODRINTH_MIRROR), 40)
        assertEquals("mod.mcimirror.top", mirror.host)
        assertEquals("/modrinth/v2/search", mirror.path)
        assertEquals(parameters(uri), parameters(mirror))
        assertThrows(OnlineCatalogException::class.java) { api.searchUri(mod.copy(tag = "categories:forge"), 0) }
        assertThrows(OnlineCatalogException::class.java) { api.searchUri(mod.copy(category = CatalogCategory.WORLD), 0) }
    }

    @Test fun curseForgeSearchUsesClassesNumericTagsAndBoundedOffsets() {
        val classes = mapOf(CatalogCategory.MOD to "6", CatalogCategory.MODPACK to "4471", CatalogCategory.WORLD to "17",
            CatalogCategory.RESOURCE_PACK to "12", CatalogCategory.SHADER to "6552")
        classes.forEach { (category, classId) ->
            val uri = api.searchUri(cf.copy(category = category), 0)
            assertEquals("https", uri.scheme)
            assertEquals("mod.mcimirror.top", uri.host)
            assertEquals("/curseforge/v1/mods/search", uri.path)
            assertEquals(mapOf("gameId" to "432", "classId" to classId, "index" to "0", "pageSize" to "20"), parameters(uri))
        }
        val uri = api.searchUri(cf.copy(keyword = "A+B", tag = "406", gameVersion = "1.21.1",
            loader = CatalogLoader.QUILT, sort = CatalogSort.NEWEST), 9990)
        assertEquals(mapOf("gameId" to "432", "classId" to "6", "index" to "9990", "pageSize" to "10",
            "searchFilter" to "A+B", "gameVersion" to "1.21.1", "modLoaderType" to "5", "sortField" to "11",
            "sortOrder" to "desc", "categoryId" to "406"), parameters(uri))
        assertThrows(OnlineCatalogException::class.java) { api.searchUri(cf.copy(tag = "406&gameId=1"), 0) }
        assertThrows(OnlineCatalogException::class.java) { api.searchUri(cf.copy(loader = CatalogLoader.FORGE), 0) }
        assertThrows(OnlineCatalogException::class.java) { api.searchUri(cf, 10_000) }
        assertThrows(OnlineCatalogException::class.java) { api.searchUri(mod, -1) }
    }

    @Test fun pagesAdvanceByRowsAndRejectWrongOffsetsWithoutLeakingLinks() {
        val modJson = json("""{"offset":20,"total_hits":28,"hits":[
            {"project_id":"Ab1234CD","title":"模组","description":"简介","downloads":5000000000}]}
        """)
        val page = api.page(modJson, mod.copy(source = CatalogSource.MODRINTH_MIRROR), 20)
        assertEquals(28, page.total)
        assertEquals(21, page.nextOffset)
        assertEquals(CatalogProject("Ab1234CD", "模组", "简介", 5000000000L,
            "https://modrinth.com/project/Ab1234CD", CatalogSource.MODRINTH_MIRROR), page.projects.single())
        assertThrows(OnlineCatalogException::class.java) { api.page(modJson, mod, 0) }
        assertNull(api.page(json("""{"offset":28,"total_hits":99,"hits":[]}"""), mod, 28).nextOffset)

        val cfJson = json("""{"pagination":{"index":9999,"totalCount":20000},"data":[
            {"id":123,"name":"资源","summary":"摘要","slug":"safe-name","downloadCount":9,
             "links":{"websiteUrl":"https://www.curseforge.com.invalid/minecraft/mc-mods/evil"}}]}
        """)
        val cfPage = api.page(cfJson, cf, 9999)
        assertEquals(20000, cfPage.total)
        assertNull(cfPage.nextOffset)
        assertEquals("https://www.curseforge.com/minecraft/mc-mods/safe-name", cfPage.projects.single().webUrl)
    }

    @Test fun modrinthProjectKeepsDisplayTagsVersionsLoadersAndUpdateTime() {
        val project = api.page(json("""{"total_hits":1,"hits":[{
            "project_id":"Ab1234CD","title":"示例","icon_url":"https://cdn.modrinth.com/data/Ab1234CD/icon.webp",
            "categories":["worldgen","fabric","quilt"], "display_categories":["worldgen","fabric","worldgen"],
            "versions":["1.20.1","1.21.1","1.21.1"],"date_modified":"2026-04-05T12:30:00.123Z"}]}
        """), mod, 0).projects.single()
        assertEquals("https://cdn.modrinth.com/data/Ab1234CD/icon.webp", project.iconUrl)
        assertEquals(listOf("worldgen"), project.tags)
        assertEquals(listOf("Fabric", "Quilt"), project.loaders)
        assertEquals(listOf("1.20.1", "1.21.1"), project.gameVersions)
        assertEquals("2026-04-05T12:30:00.123Z", project.updatedAt)
    }

    @Test fun curseForgeProjectPrefersThumbnailAndUsesLatestFileIndexes() {
        val project = api.page(json("""{"pagination":{"totalCount":1},"data":[{
            "id":123,"name":"示例","downloadCount":5000000000,
            "logo":{"thumbnailUrl":"https://media.forgecdn.net/avatars/thumbnails/1/1/64/64/example.png",
                    "url":"https://media.forgecdn.net/avatars/1/1/example.png"},
            "categories":[{"name":"Mods","isClass":true},{"name":"Technology"}, {"name":"Technology"},null],
            "latestFilesIndexes":[{"gameVersion":"1.20.1","modLoader":1},{"gameVersion":"1.21.1","modLoader":6},
                                  {"gameVersion":"1.20.1","modLoader":999},null],
            "dateModified":"2026-04-05T20:30:00+08:00"}]}
        """), cf, 0).projects.single()
        assertEquals("https://media.forgecdn.net/avatars/thumbnails/1/1/64/64/example.png", project.iconUrl)
        assertEquals(listOf("Technology"), project.tags)
        assertEquals(listOf("1.20.1", "1.21.1"), project.gameVersions)
        assertEquals(listOf("Forge", "NeoForge"), project.loaders)
        assertEquals("2026-04-05T20:30:00+08:00", project.updatedAt)
        assertEquals(5000000000L, project.downloads)
    }

    @Test fun malformedOptionalMetadataDoesNotDropProjectAndCanUseSafeLogoFallback() {
        val source = mod.copy(source = CatalogSource.MODRINTH_MIRROR)
        val mirrored = api.page(json("""{"total_hits":1,"hits":[{
            "project_id":"Ab1234CD","title":"示例","icon_url":"https://cdn.modrinth.com.invalid/icon.png",
            "versions":null,"display_categories":{},"categories":["adventure","quilt",42,null],
            "date_modified":"fake date"}]}
        """), source, 0).projects.single()
        assertNull(mirrored.iconUrl)
        assertEquals(listOf("adventure"), mirrored.tags)
        assertEquals(listOf("Quilt"), mirrored.loaders)
        assertTrue(mirrored.gameVersions.isEmpty())
        assertNull(mirrored.updatedAt)
        val curse = api.page(json("""{"pagination":{"totalCount":1},"data":[{
            "id":123,"name":"示例","logo":{"thumbnailUrl":"https://example.invalid/x.png",
            "url":"https://mediafilez.forgecdn.net/avatars/1/2/example.png"},"latestFilesIndexes":{}}]}
        """), cf, 0).projects.single()
        assertEquals("https://mediafilez.forgecdn.net/avatars/1/2/example.png", curse.iconUrl)
        assertTrue(curse.gameVersions.isEmpty())
    }

    @Test fun iconUrisUseOnlyExactHttpsCdnHostsWithoutRedirectParameters() {
        assertNotNull(catalogIconUri("https://cdn.modrinth.com/data/abc/icon.png"))
        assertNotNull(catalogIconUri("https://mediafilez.forgecdn.net/avatars/1/2/icon.webp"))
        assertNotNull(catalogIconUri("https://mod.mcimirror.top/data/abc/icon.png"))
        for (url in listOf("http://cdn.modrinth.com/icon.png", "https://cdn.modrinth.com.invalid/icon.png",
            "https://cdn.modrinth.com@127.0.0.1/icon.png", "https://other@cdn.modrinth.com/icon.png",
            "https://cdn.modrinth.com:443/icon.png", "https://cdn.modrinth.com:/icon.png",
            "https://cdn.modrinth.com/icon.png?next=other", "https://cdn.modrinth.com/icon.png#x",
            "https://cdn.modrinth.com/", "https://127.0.0.1/icon.png", "https://mod.mcimirror.top/",
            "//cdn.modrinth.com/icon.png", "https://cdn.modrinth.com/" + "a".repeat(1024))) {
            assertNull(url, catalogIconUri(url))
        }
    }

    @Test fun mcModCsvIndexMapsSlugsBuildsUrlsAndTranslatesChineseKeywords() {
        val csv = """
            # comment
            2,industrial-craft,industrial-craft,工业时代2,Industrial Craft 2,IC2,IC2;ic2
            100,jei,jei,JEI物品管理器,Just Enough Items,JEI,jei
            500,sodium,sodium,钠,Sodium,,sodium
            999,bad-row
        """.trimIndent()
        val index = McModIndex.parseCsv(csv.byteInputStream())
        assertEquals(3, index.entries.size)
        val sodium = checkNotNull(index.findBySlug("sodium", CatalogSource.MODRINTH))
        assertEquals("钠 (Sodium)", sodium.displayTitle)
        assertEquals("https://www.mcmod.cn/class/500.html", sodium.pageUrl(CatalogCategory.MOD))
        assertEquals("https://www.mcmod.cn/modpack/500.html", sodium.pageUrl(CatalogCategory.MODPACK))
        val ic2 = checkNotNull(index.findBySlug("INDUSTRIAL-CRAFT", CatalogSource.CURSEFORGE_MIRROR))
        assertEquals("[IC2] 工业时代2 (Industrial Craft 2)", ic2.displayTitle)
        assertEquals(listOf("Sodium"), index.searchEnglishKeywords("钠"))
        assertEquals(listOf("Just Enough Items"), index.searchEnglishKeywords("物品管理器"))
        assertTrue(McModCatalog.containsChinese("工业时代"))
        assertFalse(McModCatalog.containsChinese("sodium"))
    }

    @Test fun fileQueriesUseProjectSourceAndOnlyHttpsUrls() {
        val project = CatalogProject("Ab1234CD", "测试", "", 1L, "", CatalogSource.MODRINTH_MIRROR)
        val query = mod.copy(gameVersion = "1.20.1", loader = CatalogLoader.FABRIC)
        val uri = api.filesUri(project, query)
        assertEquals("mod.mcimirror.top", uri.host)
        assertEquals("/modrinth/v2/project/Ab1234CD/version", uri.path)
        assertEquals(mapOf("include_changelog" to "false",
            "game_versions" to """["1.20.1"]""", "loaders" to """["fabric"]"""), parameters(uri))
        val versions = json("""[{"game_versions":["1.20.1"],"files":[{"filename":"demo.jar","url":"https://example.invalid/file"}]}]""")
        // 0.17 起文件带下载地址（仅 https），以便加入下载管理。
        assertEquals(listOf(CatalogFile("demo.jar", listOf("1.20.1"), url = "https://example.invalid/file")), api.files(versions, project.source))
        val insecure = json("""[{"game_versions":["1.20.1"],"files":[{"filename":"demo.jar","url":"http://example.invalid/file"}]}]""")
        assertNull(api.files(insecure, project.source).single().url)

        val cfProject = project.copy(source = CatalogSource.CURSEFORGE_MIRROR, id = "123")
        val cfUri = api.filesUri(cfProject, query)
        assertEquals("/curseforge/v1/mods/123/files", cfUri.path)
        assertEquals(mapOf("index" to "0", "pageSize" to "50", "gameVersion" to "1.20.1", "modLoaderType" to "4"), parameters(cfUri))
        assertEquals(listOf(CatalogFile("demo.zip", listOf("1.20.1"))), api.files(
            json("""{"data":[{"fileName":"demo.zip","gameVersions":["1.20.1","1.20.1"],"downloadUrl":"ignored"}]}"""), cfProject.source))
        assertThrows(OnlineCatalogException::class.java) { api.filesUri(project.copy(id = "../search"), query) }
    }

    @Test fun vanillaLoaderEndpointsKeepSourceAndDecodeOnlyMetadata() {
        val catalog = VanillaLoaderCatalog
        val forge = checkNotNull(catalog.endpoint(VanillaLoader.Forge, "1.20.1", VanillaLoaderSource.Auto))
        assertEquals("files.minecraftforge.net", forge.uri.host)
        assertEquals(listOf("47.4.0"), catalog.decode(forge, json("""{"promos":{"1.20.1-latest":"47.4.0"}}""")))
        val fabric = checkNotNull(catalog.endpoint(VanillaLoader.Fabric, "26.4-snapshot-10", VanillaLoaderSource.Official))
        assertEquals("/v2/versions/loader/26.4-snapshot-10", fabric.uri.path)
        assertEquals(listOf("0.18.0"), catalog.decode(fabric, json("""[{"loader":{"version":"0.18.0","url":"ignored"}}]""")))
        assertNull(catalog.endpoint(VanillaLoader.Fabric, "../other", VanillaLoaderSource.Auto))
        assertNull(catalog.endpoint(VanillaLoader.Cleanroom, "26.3", VanillaLoaderSource.Auto))
    }

    @Test fun fileMetadataSeparatesLoaderLabelsAndRetainsRealSizeAndDate() {
        val date = "2026-11-23T12:30:00Z"
        val modrinth = api.files(json("""[{"name":"Fabric API build","game_versions":["26.4-snapshot-10"],
            "loaders":["fabric"],"date_published":"$date","files":[{"filename":"api.jar","size":1638400}]}]"""), mod.source)
        assertEquals(CatalogFile("api.jar", listOf("26.4-snapshot-10"), "Fabric API build", listOf("Fabric"), 1638400L, date), modrinth.single())
        val curse = api.files(json("""{"data":[{"fileName":"pack.zip","displayName":"Pack build","fileDate":"$date",
            "fileLength":42,"gameVersions":["1.21.1","NeoForge","Fabric"]}]}"""), cf.source)
        assertEquals(CatalogFile("pack.zip", listOf("1.21.1"), "Pack build", listOf("NeoForge", "Fabric"), 42L, date), curse.single())
    }

    @Test fun requiredDependenciesAreScopedToFilteredFilesAndOnlyUseRequiredRelations() {
        val modrinth = api.files(json("""[
            {"game_versions":["1.21.1"],"loaders":["fabric"],"files":[{"filename":"a.jar"},{"filename":"b.jar"}],
             "dependencies":[
               {"dependency_type":"required","project_id":"sodium","version_id":"build1"},
               {"dependency_type":"required","project_id":"sodium","version_id":"build2"},
               {"dependency_type":"required","project_id":null,"version_id":"build3"},
               {"dependency_type":"optional","project_id":"optional"},
               {"dependency_type":"embedded","project_id":"embedded"},
               {"dependency_type":"incompatible","project_id":"incompatible"},
               {"dependency_type":"required","project_id":"../bad","file_name":"local.jar"},null]},
            {"game_versions":["1.21.1"],"loaders":["neoforge"],"files":[{"filename":"c.jar"}],
             "dependencies":[{"dependency_type":"required","project_id":"other"}]},
            {"game_versions":["1.20.1"],"loaders":["fabric"],"files":[{"filename":"d.jar"}],
             "dependencies":[{"dependency_type":"required","project_id":"older"}]}
        ]"""), mod.source)
        val fabric = listOf(CatalogRequiredDependency.Project("sodium"), CatalogRequiredDependency.ModrinthVersion("build3"))
        val current = modrinth.filter { "1.21.1" in it.versions }
        assertEquals(listOf("a.jar", "b.jar"), catalogFilesForLoader(current, "Fabric").map { it.name })
        assertEquals(fabric, catalogGroupDependencies(catalogFilesForLoader(current, "Fabric")))
        assertEquals(fabric + CatalogRequiredDependency.Project("other"), catalogGroupDependencies(current))
        assertEquals(listOf(CatalogRequiredDependency.Project("older")),
            catalogGroupDependencies(modrinth.filter { "1.20.1" in it.versions }))

        val curse = api.files(json("""{"data":[
            {"fileName":"fabric.jar","gameVersions":["1.21.1","Fabric"],"dependencies":[
               {"modId":10,"relationType":3},{"modId":10,"relationType":3},{"modId":20,"relationType":2},
               {"modId":30,"relationType":4},{"modId":-1,"relationType":3},{"modId":"40","relationType":3},null]},
            {"fileName":"forge.jar","gameVersions":["1.21.1","Forge"],"dependencies":[{"modId":20,"relationType":3}]},
            {"fileName":"legacy.jar","gameVersions":["1.21.1"],"dependencies":{}}
        ]}"""), cf.source)
        assertEquals(listOf(CatalogRequiredDependency.Project("10")), catalogGroupDependencies(catalogFilesForLoader(curse, "Fabric")))
        assertEquals(listOf(CatalogRequiredDependency.Project("20")), catalogGroupDependencies(catalogFilesForLoader(curse, "Forge")))
        assertTrue(curse.last().requiredDependencies.isEmpty())
    }

    @Test fun requiredProjectsUseFixedSourcesSafeImagesAndExactReturnedIds() {
        val mirror = CatalogSource.MODRINTH_MIRROR
        assertEquals("https://api.modrinth.com/v2/project/A123", api.dependencyProjectUri(mod.source, "A123").toString())
        assertEquals("https://mod.mcimirror.top/modrinth/v2/version/B234", api.dependencyVersionUri(mirror, "B234").toString())
        assertEquals("https://mod.mcimirror.top/curseforge/v1/mods/123", api.dependencyProjectUri(cf.source, "123").toString())
        assertThrows(OnlineCatalogException::class.java) { api.dependencyProjectUri(mirror, "../A123") }
        assertThrows(OnlineCatalogException::class.java) { api.dependencyProjectUri(cf.source, "123?x") }
        assertThrows(OnlineCatalogException::class.java) { api.dependencyVersionUri(cf.source, "B234") }
        assertThrows(OnlineCatalogException::class.java) {
            api.dependencyVersionProject(json("""{"id":"B234","project_id":"A123"}"""), "B345")
        }
        assertThrows(OnlineCatalogException::class.java) {
            api.dependencyProject(json("""{"id":"other","title":"Wrong"}"""), mirror, "A123")
        }
        val curse = api.dependencyProject(json("""{"data":{"id":123,"name":"示例","classId":6,
            "logo":{"thumbnailUrl":"https://example.invalid/icon.png","url":"https://media.forgecdn.net/a/b.png"},
            "links":{"websiteUrl":"https://www.curseforge.com/minecraft/mc-mods/example"}}}"""), cf.source, "123")
        assertEquals("示例", curse.title)
        assertEquals("https://media.forgecdn.net/a/b.png", curse.iconUrl)
        assertEquals("https://www.curseforge.com/minecraft/mc-mods/example", curse.webUrl)
    }

    @Test fun resolverDeduplicatesProjectsAfterVersionLookupAndKeepsRealPartialResults() {
        runBlocking {
            val parent = CatalogProject("parent", "原项目", "", 0, "", CatalogSource.MODRINTH_MIRROR)
            val calls = mutableListOf<String>()
            val resolver = CatalogDependencyResolver(parent, this) { uri ->
                calls += uri.path
                when (uri.path) {
                    "/modrinth/v2/version/build" -> json("""{"id":"build","project_id":"sodium"}""")
                    "/modrinth/v2/project/sodium" -> json("""{"id":"sodium","title":"Sodium",
                        "icon_url":"https://cdn.modrinth.com/data/sodium/icon.png",
                        "dependencies":[{"dependency_type":"required","project_id":"nested"}]}""")
                    else -> throw catalogHttpError(404, null)
                }
            }
            val dependencies = listOf(CatalogRequiredDependency.ModrinthVersion("build"),
                CatalogRequiredDependency.Project("sodium"), CatalogRequiredDependency.Project("missing"),
                CatalogRequiredDependency.Project(parent.id))
            val projects = resolver.resolve(dependencies)
            assertEquals(listOf("Sodium"), projects.map { it.title })
            assertEquals("https://cdn.modrinth.com/data/sodium/icon.png", projects.single().iconUrl)
            assertEquals(projects, resolver.resolve(dependencies.reversed()))
            val expected = setOf("/modrinth/v2/version/build", "/modrinth/v2/project/sodium", "/modrinth/v2/project/missing")
            assertEquals(expected, calls.toSet())
            assertEquals(expected.size, calls.size)
        }
    }

    @Test fun resolverBoundsLookupsAcrossGroupsAndDoesNotSwallowCancellation() {
        runBlocking {
            val parent = CatalogProject("parent", "原项目", "", 0, "", mod.source)
            val calls = mutableListOf<String>()
            val resolver = CatalogDependencyResolver(parent, this) { uri ->
                calls += uri.path
                throw catalogHttpError(404, null)
            }
            repeat(6) { group ->
                assertTrue(resolver.resolve(List(20) { CatalogRequiredDependency.Project("p${group}x$it") }).isEmpty())
            }
            assertEquals(32, calls.size)
            assertEquals(12, calls.count { it.startsWith("/v2/project/p0x") })
            repeat(3) { group ->
                assertTrue(resolver.resolve(List(20) { CatalogRequiredDependency.ModrinthVersion("v${group}x$it") }).isEmpty())
            }
            assertEquals(16, calls.count { it.startsWith("/v2/version/") })
            val cancelledResolver = CatalogDependencyResolver(parent, this) { throw CancellationException("取消") }
            try {
                cancelledResolver.resolve(listOf(CatalogRequiredDependency.Project("cancel")))
                fail("应传播取消异常")
            } catch (e: CancellationException) {
                assertEquals("取消", e.message)
            }
        }
    }

    @Test fun jsonRejectsInvalidTrailingDeepAndOversizedResponses() {
        for (bad in listOf("", "{}{}", "{unquoted:1}", "{\"same\":1,\"same\":2}", "[1,]", "[NaN]",
            "[".repeat(40) + "0" + "]".repeat(40))) {
            assertThrows(OnlineCatalogException::class.java) { json(bad) }
        }
        val padded = ByteArray(CatalogJson.MAX_BYTES.toInt() + 1) { 32 }.apply { this[0] = 91; this[1] = 93 }
        assertTrue(CatalogJson.read(padded.inputStream(0, padded.size - 1)).isJsonArray)
        assertThrows(OnlineCatalogException::class.java) { CatalogJson.read(padded.inputStream()) }
    }

    @Test fun modrinthReaderSkipsLargeChangelogButKeepsVersionFiles() {
        val changelog = "x".repeat(6 * 1024 * 1024)
        val payload = """[{"id":"build1","changelog":"$changelog","name":"1.20.1 build","version_number":"1.2.3","project_id":"Ab1234CD","game_versions":["1.20.1"],"loaders":["fabric"],"date_published":"2026-01-01T00:00:00Z","dependencies":[],"files":[{"filename":"jei.jar","url":"https://cdn.modrinth.com/jei.jar","size":42,"hashes":{"sha1":"${"a".repeat(40)}"}}]}]"""
        val parsed = CatalogJson.read(payload.byteInputStream(), skipChangelog = true)
        val files = OnlineCatalogApi.files(parsed, CatalogSource.MODRINTH)
        assertEquals("jei.jar", files.single().name)
        assertEquals(42L, files.single().sizeBytes)
    }

    @Test fun httpErrorsExposeStatusAndRetryDelayButNeverRawContent() {
        val limited = catalogHttpError(429, "120")
        assertEquals(429, limited.httpStatus)
        assertEquals(120L, limited.retryAfterSeconds)
        val unsafeHeader = "https://example.invalid/secret"
        assertNull(catalogHttpError(429, unsafeHeader).retryAfterSeconds)
        for (status in listOf(302, 403, 404, 429, 503)) {
            val error = catalogHttpError(status, unsafeHeader)
            assertEquals(status, error.httpStatus)
            assertFalse(error.message.orEmpty().contains(unsafeHeader))
            assertNull(error.cause)
        }
    }

    private fun json(value: String): JsonElement = CatalogJson.read(value.byteInputStream())

    private fun parameters(uri: URI): Map<String, String> = uri.rawQuery.split('&').associate { pair ->
        val (key, value) = pair.split('=', limit = 2)
        key to URLDecoder.decode(value, "UTF-8")
    }
}
