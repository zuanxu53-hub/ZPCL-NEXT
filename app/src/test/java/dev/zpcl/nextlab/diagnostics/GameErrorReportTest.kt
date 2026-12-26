package dev.zpcl.nextlab

import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import org.junit.Assert.*
import org.junit.Test

class GameErrorReportTest {
    @Test fun fabricAdviceKeepsActualFixesAndOmitsStackTrace() {
        val log = """
            [18:20:00] [main/ERROR]: Incompatible mods found!
            [18:20:00] [main/ERROR]: 确定了一种可能的解决方法，这样做可能会解决你的问题：
                - 安装 sodium, 0.9.4-beta.2+mc26.3 版本。
                - 将 Fabric Loader 替换为 0.20.1 及以上版本。
            更多信息：
                at net.fabricmc.loader.impl.FabricLoaderImpl.load(FabricLoaderImpl.java:10)
        """.trimIndent()
        val detail = describeGameError("游戏异常退出", "退出代码 1。", log)
        assertTrue(detail.startsWith("你所安装的 Mod 不兼容："))
        assertTrue("0.9.4-beta.2+mc26.3" in detail && "0.20.1" in detail)
        assertFalse("FabricLoaderImpl" in detail || "[main/ERROR]" in detail)
    }

    @Test fun reportZipContainsAnalysisAndGameOutput() {
        val stream = ByteArrayOutputStream()
        GameErrorReport("分析内容", "游戏输出").export(stream)
        val contents = mutableMapOf<String, String>()
        ZipInputStream(stream.toByteArray().inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                contents[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
            }
        }
        assertEquals(mapOf("错误分析.txt" to "分析内容", "游戏崩溃前的输出.txt" to "游戏输出"), contents)
    }
}
