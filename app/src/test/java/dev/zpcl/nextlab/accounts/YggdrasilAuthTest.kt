package dev.zpcl.nextlab

import org.junit.Assert.*
import org.junit.Test

class YggdrasilAuthTest {
    @Test fun normalizeAcceptsHttpsAndStripsTrailingSlash() {
        assertEquals("https://littleskin.cn/api/yggdrasil", YggdrasilAuth.normalize(" https://littleskin.cn/api/yggdrasil/ "))
        assertEquals("http://127.0.0.1:8080", YggdrasilAuth.normalize("http://127.0.0.1:8080"))
    }

    @Test fun normalizeRejectsNonHttpAndBlank() {
        assertNull(YggdrasilAuth.normalize(""))
        assertNull(YggdrasilAuth.normalize("   "))
        assertNull(YggdrasilAuth.normalize("littleskin.cn/api/yggdrasil"))
        assertNull(YggdrasilAuth.normalize("ftp://example.com"))
        // 带空格（含换行）的地址会污染 javaagent 参数，必须拒绝。
        assertNull(YggdrasilAuth.normalize("https://a.com /x"))
        assertNull(YggdrasilAuth.normalize("https://a.com\n-x"))
    }

    @Test fun loginRequiresCredentialsBeforeTouchingNetwork() {
        val e1 = assertThrows(YggdrasilException::class.java) {
            YggdrasilAuth.login("https://example.com", "", "pw")
        }
        assertTrue(e1.message!!.contains("邮箱"))
        val e2 = assertThrows(YggdrasilException::class.java) {
            YggdrasilAuth.login("https://example.com", "a@b.c", "")
        }
        assertTrue(e2.message!!.contains("密码"))
        val e3 = assertThrows(YggdrasilException::class.java) {
            YggdrasilAuth.login("example.com", "a@b.c", "pw")
        }
        assertTrue(e3.message!!.contains("认证服务器地址"))
    }

    @Test fun accountJsonRoundTripsAndSkipsBrokenEntries() {
        val a = ThirdPartyAccount(
            id = "id-1", server = "https://a.com/api/yggdrasil", serverName = "A 服",
            email = "u@a.com", password = "pw", accessToken = "at", clientToken = "ct",
            name = "Steve", uuid = "0123456789abcdef0123456789abcdef",
        )
        val text = ThirdPartyAccountStore.encodeAccounts(listOf(a))
        val back = ThirdPartyAccountStore.decodeAccounts(text).single()
        assertEquals(a, back)
        assertEquals("01234567-89ab-cdef-0123-456789abcdef", back.prettyUuid)

        // 坏条目（缺 token / UUID 长度不对 / 服务器地址非法）跳过，好的那条留下。
        val mixed = """[
            {"id":"x","server":"nope","name":"N","uuid":"0123456789abcdef0123456789abcdef","accessToken":"t"},
            {"id":"y","server":"https://a.com","name":"N","uuid":"short","accessToken":"t"},
            {"id":"z","server":"https://a.com","name":"Good","uuid":"0123456789abcdef0123456789abcdef","accessToken":"t"}
        ]"""
        val kept = ThirdPartyAccountStore.decodeAccounts(mixed)
        assertEquals(1, kept.size)
        assertEquals("Good", kept.single().name)
    }

    @Test fun summariesNeverExposeTokensOrPasswords() {
        val account = ThirdPartyAccount("id-1", "https://a.com", "A 服", "u@a.com", "secret-pw",
            "secret-token", "secret-client", "Steve", "0123456789abcdef0123456789abcdef")
        val summary = ThirdPartyAccountStore.summaries(listOf(account)).single()
        // toString 也不能带密码：这类对象一旦进 logcat 或异常信息就等于公开了。
        val dump = summary.toString()
        assertFalse(dump.contains("secret-pw"))
        assertFalse(dump.contains("secret-token"))
        assertFalse(dump.contains("secret-client"))
        assertEquals("u@a.com", summary.email)
        // 但界面回填需要它，所以字段本身保留。
        assertEquals("secret-pw", summary.password)
    }

    @Test fun rejectedFlagIsSeparateFromUserFacingMessage() {
        // 服务端拒绝凭据时，标记要放在异常属性上，不能拼进给用户看的文字里。
        val e = YggdrasilException("账号或密码不正确，也可能是令牌已失效。", rejected = true)
        assertTrue(e.rejected)
        assertFalse(e.message!!.contains("TOKEN_REJECTED"))
        assertFalse(YggdrasilAuth.explain(e).contains("TOKEN_REJECTED"))
        // 普通错误不算「被拒绝」。
        assertFalse(YggdrasilException("找不到认证服务器，请检查地址和网络。").rejected)
    }

    @Test fun multipleProfilesCarryEverythingNeededToFinishLater() {
        // 多角色时把令牌与角色列表一起带出去，选定后不用再输密码。
        val profiles = listOf(
            YggdrasilProfile("Steve", "0123456789abcdef0123456789abcdef"),
            YggdrasilProfile("Alex", "fedcba9876543210fedcba9876543210"),
        )
        val e = MultipleProfilesException(profiles, "https://a.com/api/yggdrasil", "access", "client")
        assertEquals(2, e.profiles.size)
        assertEquals("https://a.com/api/yggdrasil", e.baseUrl)
        assertEquals("access", e.accessToken)
        assertEquals("client", e.clientToken)
        // 文案要说明是「请先选择角色」，不能像是失败。
        assertTrue(e.message!!.contains("选择"))
        assertFalse(e.message!!.contains("失败"))
    }
}
