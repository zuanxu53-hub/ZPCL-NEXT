package dev.zpcl.nextlab

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Android 的 java.util.regex 基于 ICU，比桌面 JVM 严格：字面量的 `{`、`}` 必须转义，
 * 否则在真机上抛 PatternSyntaxException；放在 object 字段里会让整个类初始化失败
 * （0.17 真机：GameLaunch → ExceptionInInitializerError）。JVM 上跑正则测不出来，所以这里直接查源码字符串。
 */
class RegexPortabilityTest {
    private val literal = Regex("""(?:Regex|Pattern\.compile)\(\s*"((?:[^"\\]|\\.)*)"""")

    private fun offending(pattern: String): Boolean {
        var s = pattern.replace("\\\\\\\\", "")          // 源码里的 \\\\（字面反斜杠）
        s = s.replace(Regex("""\\\\[{}]"""), "")           // 已转义的 \\{ \\}
        s = s.replace(Regex("""\$\{[^}]*\}"""), "")        // Kotlin 字符串模板
        s = s.replace(Regex("""\{\d+(,\d*)?\}"""), "")     // 数量词 {n} {n,} {n,m}
        return '{' in s || '}' in s
    }

    @Test fun noUnescapedBracesInSourceRegexes() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val bad = root.walkTopDown().filter { it.extension == "kt" }.flatMap { f ->
            f.readLines().withIndex().flatMap { (i, line) ->
                literal.findAll(line).map { it.groupValues[1] }.filter(::offending).map { "${f.name}:${i + 1}  $it" }.toList()
            }
        }.toList()
        assertTrue("以下正则含未转义的花括号，Android 上会崩：\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun guardCatchesTheOriginalBug() {
        assertTrue(offending("\\\\$\\\\{[a-zA-Z_]+}"))
        assertTrue(!offending("\\\\$\\\\{[a-zA-Z_]+\\\\}"))
        assertTrue(!offending("[a-z]{1,200}"))
    }
}
