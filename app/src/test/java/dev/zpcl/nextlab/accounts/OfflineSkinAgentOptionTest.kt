package dev.zpcl.nextlab

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 放宽「authlib-injector 只能指向 127.0.0.1」之后的安全边界测试。
 *
 * 允许第三方认证服务器是这个功能的必要条件，但不能因此放开成「任意 javaagent」。
 * 这些断言守住三件事：
 *   1. 仍然可以是本机离线皮肤服务；
 *   2. 可以是用户配置的 https 认证服务器；
 *   3. 绝不能是任意本地路径、带空格的串或其它协议。
 */
class OfflineSkinAgentOptionTest {
    private val option = OfflineSkin.THIRD_PARTY_OPTION

    @Test fun allowsConfiguredYggdrasilServers() {
        assertTrue(option.matches("https://littleskin.cn/api/yggdrasil"))
        assertTrue(option.matches("https://example.com"))
        assertTrue(option.matches("http://127.0.0.1:8080"))
        assertTrue(option.matches("https://auth.example.com:8443/api/yggdrasil"))
    }

    @Test fun rejectsAnythingThatCouldEscapeTheAgentArgument() {
        // 空格、换行、引号会把一个参数拆成多个 JVM 选项。
        assertFalse(option.matches("https://a.com /evil"))
        assertFalse(option.matches("https://a.com\n-Xmx9999m"))
        assertFalse(option.matches("https://a.com\" -javaagent:evil.jar"))
        // 其它协议一律不放行。
        assertFalse(option.matches("file:///data/local/tmp/evil.jar"))
        assertFalse(option.matches("ftp://a.com"))
        assertFalse(option.matches("-javaagent:evil.jar"))
        assertFalse(option.matches(""))
    }

    @Test fun localOfflineSkinPatternIsStillStrict() {
        // 离线皮肤服务只应匹配本机回环地址与端口。
        assertTrue(OfflineSkin.AGENT_OPTION.matches("http://127.0.0.1:12345"))
        assertFalse(OfflineSkin.AGENT_OPTION.matches("https://littleskin.cn/api/yggdrasil"))
        assertFalse(OfflineSkin.AGENT_OPTION.matches("http://192.168.1.5:12345"))
    }
}
