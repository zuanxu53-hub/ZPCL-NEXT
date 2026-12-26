/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 正版登录的纯逻辑测试：账号表编解码、启动参数的正版/离线分支、日志脱敏、错误文案。
 * 需要 Keystore 的部分（真实加解密）只在真机上成立，这里不碰。
 */
package dev.zpcl.nextlab

import com.google.gson.JsonParser
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MicrosoftLoginTest {
    private val d = "${'$'}"

    private fun account(
        name: String = "Notch",
        uuid: String = "069a79f444e94726a5befca90e38aaf5",
        access: String = "mc-access-token-value",
        refresh: String = "ms-refresh-token-value",
        expiresAt: Long = System.currentTimeMillis() + 3_600_000,
        xuid: String? = "2535410000000000",
    ) = MicrosoftAccount("id-1", name, uuid, access, refresh, expiresAt, xuid, SkinModel.WIDE)

    private fun profile() = VersionProfile.parse(JsonParser.parseString("""{"id":"1.20.1","type":"release",
        "mainClass":"net.minecraft.client.main.Main","javaVersion":{"majorVersion":17},
        "downloads":{"client":{"url":"https://x/c.jar"}},"assetIndex":{"id":"5"},
        "arguments":{"game":["--username","$d{auth_player_name}","--uuid","$d{auth_uuid}",
          "--accessToken","$d{auth_access_token}","--userType","$d{user_type}"],
          "jvm":["-cp","$d{classpath}"]},
        "libraries":[{"name":"org.ow2.asm:asm:9.6"},{"name":"org.lwjgl:lwjgl:3.3.1"}]}""").asJsonObject)

    private fun dirs(): LaunchDirs {
        val root = Files.createTempDirectory("game").toFile()
        listOf("libraries/org/ow2/asm/asm/9.6/asm-9.6.jar", "versions/1.20.1/1.20.1.jar", "lwjgl.jar").forEach {
            File(root, it).apply { parentFile.mkdirs(); writeText("x") }
        }
        return LaunchDirs(root, File("/apk/lib"), File(root, "cache"), File(root, "lwjgl.jar"))
    }

    // ------------------------------------------------------------ 启动参数

    @Test fun microsoftAccountReplacesOfflineIdentity() {
        val a = account()
        val args = GameLaunch.arguments(profile(), dirs(), LaunchSpec("1.20.1", 2048, "离线名", 1, 1),
            "0.19", 8, "14", account = a)
        // 用户名与 UUID 都来自账号，不再是离线算法算出来的那个。
        assertTrue("--username" in args)
        assertEquals("Notch", args[args.indexOf("--username") + 1])
        assertEquals(a.uuid, args[args.indexOf("--uuid") + 1])
        // 真令牌 + msa，且不能是离线用的 "0" / "legacy"。
        assertEquals(a.accessToken, args[args.indexOf("--accessToken") + 1])
        assertEquals("msa", args[args.indexOf("--userType") + 1])
    }

    @Test fun microsoftAccountAddsXuidAndClientId() {
        val a = account()
        val args = GameLaunch.arguments(profile(), dirs(), LaunchSpec("1.20.1", 1024, "X", 1, 1),
            "0.19", 8, "14", account = a)
        assertEquals("2535410000000000", args[args.indexOf("--xuid") + 1])
        assertEquals(a.uuid, args[args.indexOf("--clientId") + 1])
    }

    @Test fun versionJsonThatAlreadyDeclaresClientIdIsNotDuplicated() {
        // 有些整合包的版本 JSON 自己就写了 --clientId / --xuid：不能再追加一遍。
        val expanded = listOf("--username", "Notch", "--clientId", "from-json", "--xuid", "999")
        assertEquals(emptyList<String>(), GameLaunch.accountGameArguments(account(), expanded))
        // 只写了其中一个时，另一个仍然补上。
        assertEquals(listOf("--clientId", account().uuid),
            GameLaunch.accountGameArguments(account(), listOf("--xuid", "999")))
        // 没有正版账号时永远是空的。
        assertEquals(emptyList<String>(), GameLaunch.accountGameArguments(null, expanded))
    }

    @Test fun offlineLaunchStaysUnchanged() {
        val args = GameLaunch.arguments(profile(), dirs(), LaunchSpec("1.20.1", 1024, "Steve", 1, 1), "0.19", 8, "14")
        assertEquals(listOf("--username", "Steve", "--uuid",
            GameLaunch.offlineUuid("Steve").toString().replace("-", ""),
            "--accessToken", "0", "--userType", "legacy"), args.takeLast(8))
        assertFalse("--xuid" in args)
        assertFalse("--clientId" in args)
    }

    // ------------------------------------------------------------ 凭据表

    @Test fun accountTableRoundTrips() {
        val list = listOf(account(), account(name = "Alex", uuid = "b" .repeat(32), xuid = null))
        val decoded = MicrosoftAccountStore.decodeAccounts(MicrosoftAccountStore.encodeAccounts(list))
        assertEquals(list, decoded)
        assertNull(decoded[1].xuid)
    }

    @Test fun brokenRowsAreSkippedInsteadOfWipingTheTable() {
        // 一条好账号 + 一条缺令牌 + 一条 UUID 非法：只丢后两条，好账号必须留下。
        val mixed = """
            [{"id":"ok","name":"Notch","uuid":"069a79f444e94726a5befca90e38aaf5",
              "accessToken":"a","refreshToken":"r","expiresAt":1,"xuid":"","skinModel":"WIDE"},
             {"id":"bad1","name":"NoToken","uuid":"${"b".repeat(32)}","accessToken":"","refreshToken":"r"},
             {"id":"bad2","name":"BadUuid","uuid":"bad","accessToken":"a","refreshToken":"r"}]
        """.trimIndent()
        val decoded = MicrosoftAccountStore.decodeAccounts(mixed)
        assertEquals(1, decoded.size)
        assertEquals("Notch", decoded[0].name)
    }

    @Test fun invalidJsonYieldsEmptyTable() {
        assertTrue(MicrosoftAccountStore.decodeAccounts("not json").isEmpty())
        assertTrue(MicrosoftAccountStore.decodeAccounts("{}").isEmpty())
    }

    @Test fun refreshWindowIsFiveMinutes() {
        val now = 1_000_000_000_000L
        assertTrue(account(expiresAt = now + 60_000).needsRefresh(now))
        assertFalse(account(expiresAt = now + 30 * 60_000).needsRefresh(now))
        // 已过期当然要刷新。
        assertTrue(account(expiresAt = now - 1).needsRefresh(now))
    }

    @Test fun summariesNeverExposeTokens() {
        val summary = MicrosoftAccountStore.summaries(listOf(account(expiresAt = System.currentTimeMillis() + 60_000)))
            .single()
        assertEquals("Notch", summary.name)
        assertTrue(summary.expired)
        // 摘要类型里没有任何令牌字段；这里用反射兜底，防止以后有人往摘要里加字段。
        val fields = MicrosoftAccountSummary::class.java.declaredFields.map { it.name.lowercase() }
        assertFalse(fields.any { "token" in it || "secret" in it })
    }

    @Test fun prettyUuidIsDashed() {
        assertEquals("069a79f4-44e9-4726-a5be-fca90e38aaf5", account().prettyUuid)
    }

    // ------------------------------------------------------------ 日志脱敏

    @Test fun accessTokenIsRedactedFromLaunchLog() {
        val args = listOf("java", "-cp", "a.jar", "Main", "--username", "Notch",
            "--accessToken", "SUPER-SECRET-TOKEN", "--xuid", "12345", "--clientId", "abc")
        val text = redactLaunchArguments(args)
        assertFalse("SUPER-SECRET-TOKEN" in text)
        assertFalse("12345" in text)
        assertTrue(text.contains("--accessToken <已隐藏>"))
        assertTrue(text.contains("--xuid <已隐藏>"))
        // 非敏感参数照常保留，否则日志就没用了。
        assertTrue(text.contains("--username Notch"))
        assertTrue(text.contains("a.jar"))
    }

    @Test fun prefetchedYggdrasilPayloadIsRedacted() {
        val text = redactLaunchArguments(listOf("-Dauthlibinjector.yggdrasil.prefetched=eyJtZXRhIjp7fX0="))
        assertFalse("eyJtZXRhIjp7fX0=" in text)
        assertTrue(text.contains("<已隐藏>"))
    }

    // ------------------------------------------------------------ 错误文案

    @Test fun everyFailureReasonHasReadableText() {
        for (reason in MicrosoftLoginException.Reason.entries) {
            assertTrue("原因 ${reason.name} 没有说明文字", reason.text.isNotBlank())
        }
        // 关键提示必须真的指向解决办法，而不是「未知错误」。
        assertTrue(MicrosoftLoginException.Reason.NOT_PURCHASED.text.contains("没有购买"))
        assertTrue(MicrosoftLoginException.Reason.UNDERAGE.text.contains("家庭"))
        assertTrue(MicrosoftLoginException.Reason.NO_CLIENT_ID.text.contains("oauth_client_id.txt"))
        // DNS 失败要给可操作的出口（关私人 DNS），而不是只说「网络不可用」。
        assertTrue(MicrosoftLoginException.Reason.DNS_FAILED.text.contains("私人 DNS"))
    }

    @Test fun explainMapsNetworkFailures() {
        assertEquals(MicrosoftLoginException.Reason.NETWORK.text, MicrosoftAuth.explain(java.net.ConnectException("x")))
        assertEquals(MicrosoftLoginException.Reason.CREDENTIALS_EXPIRED.text,
            MicrosoftAuth.explain(MicrosoftLoginException(MicrosoftLoginException.Reason.CREDENTIALS_EXPIRED)))
        assertNotNull(MicrosoftAuth.explain(IllegalStateException("boom")))
    }

    /**
     * 真机上遇到的原始报错：`Unable to resolve host "login.microsoftonline.com": No address associated with hostname`。
     * 这类英文原文**绝不能**出现在界面上 —— 必须落到「域名解析失败」那句中文。
     */
    @Test fun dnsFailureIsReportedInChinese() {
        val raw = java.net.UnknownHostException(
            "Unable to resolve host \"login.microsoftonline.com\": No address associated with hostname")
        assertEquals(MicrosoftLoginException.Reason.DNS_FAILED.text, MicrosoftAuth.explain(raw))
        assertEquals(MicrosoftLoginException.Reason.DNS_FAILED, MicrosoftAuth.classify(raw))
        // 界面文案里不能残留英文异常原文。
        assertFalse(MicrosoftAuth.explain(raw).contains("Unable to resolve"))
    }

    @Test fun unknownNetworkErrorsNeverLeakEnglish() {
        // 各种奇形怪状的底层异常都应该被兜底成中文，不能把 message 直接透传。
        val samples = listOf(
            IllegalStateException("socket closed by peer"),
            RuntimeException("unexpected end of stream"),
            java.io.IOException("connection reset"),
        )
        for (e in samples) {
            val text = MicrosoftAuth.explain(e)
            assertFalse("${e.message} 被透传到了界面", text.contains(e.message!!))
            assertTrue(text.contains("请") || text.contains("稍后") || text.contains("无法"))
        }
    }

    @Test fun classifySeparatesDnsFromOtherNetworkErrors() {
        assertEquals(MicrosoftLoginException.Reason.DNS_FAILED,
            MicrosoftAuth.classify(java.net.UnknownHostException("x")))
        assertEquals(MicrosoftLoginException.Reason.NETWORK,
            MicrosoftAuth.classify(java.net.ConnectException("refused")))
        assertEquals(MicrosoftLoginException.Reason.NETWORK,
            MicrosoftAuth.classify(java.net.SocketTimeoutException("timeout")))
        assertEquals(MicrosoftLoginException.Reason.NETWORK,
            MicrosoftAuth.classify(javax.net.ssl.SSLException("handshake")))
        assertEquals(MicrosoftLoginException.Reason.UNKNOWN,
            MicrosoftAuth.classify(IllegalArgumentException("weird")))
    }

    @Test fun loginStepsAllHaveLabels() {
        for (step in MicrosoftLoginStep.entries) assertTrue(step.label.isNotBlank())
    }

    /**
     * 真机踩过的坑：AndroidKeyStore 不接受 `KeyGenerator.init(256)`，会抛
     * `Cannot initialize without a android.security.keystore.KeyGenParameterSpec parameter`。
     *
     * 这条测试守的是「源码里必须出现 KeyGenParameterSpec、且不许再写裸 init(位数)」，
     * 因为真正的 Keystore 行为只能在真机上验证，JVM 单测跑不了。
     */
    @Test fun keystoreKeyGenerationUsesKeyGenParameterSpec() {
        val source = locateSource("accounts/MicrosoftAccountStore.kt")
        assertTrue("源码里必须用 KeyGenParameterSpec 初始化 Keystore 密钥", "KeyGenParameterSpec" in source)
        assertTrue("必须指定 GCM 模式", "BLOCK_MODE_GCM" in source)
        assertTrue("必须禁止填充", "ENCRYPTION_PADDING_NONE" in source)
        // 只看代码、不看注释：注释里会引用这个错误写法作为说明。
        // 注意不能用 substringBefore("//")：URL 里的 "https://" 会被一起削掉，
        // 更不能用它判断 cipher.iv —— 这里只保守地剔除整行注释与块注释标记。
        val code = source.lines()
            .filterNot { it.trimStart().startsWith("//") || it.trimStart().startsWith("*") || it.trimStart().startsWith("/*") }
            .joinToString("\n")
        assertFalse(
            "不要用 KeyGenerator.init(位数)",
            Regex("""KeyGenerator[\s\S]{0,200}?\.init\(\s*\d+\s*\)""").containsMatchIn(code),
        )
        // 自己传 IV 也会被 Keystore 拒绝（setRandomizedEncryptionRequired=true），加密后必须取回系统生成的 IV。
        assertTrue("加密后要把系统生成的 IV 一起存下来", "cipher.iv" in code)
    }

    /** 单测的工作目录是模块目录（app/），源码在 src/main/java/... 下。 */
    private fun locateSource(name: String): String {
        val candidates = listOf(
            File("src/main/java/dev/zpcl/nextlab/$name"),
            File("app/src/main/java/dev/zpcl/nextlab/$name"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("找不到源码 $name，工作目录=${File(".").absolutePath}，尝试过：${candidates.map { it.absolutePath }}")
        return file.readText()
    }
}
