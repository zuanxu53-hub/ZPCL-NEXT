// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import dev.zpcl.nextlab.pcltheme.PclTheme
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35], qualifiers = "w860dp-h414dp-land")
class FylogTest {
    @get:org.junit.Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val report = GameErrorReport("崩溃", "[Render thread/ERROR] 测试 --accessToken demo-key password=demo-pass user@example.com")
    private val url = "https://fylog.cn/k7m2x9p"
    private var request: Request? = null
    private fun mock(code: Int, json: String) = OkHttpClient.Builder().addInterceptor {
        request = it.request()
        Response.Builder().request(it.request()).protocol(Protocol.HTTP_1_1).code(code)
            .message("test").body(json.toResponseBody()).build()
    }.build()

    @Test fun logShareSingleNamedFileAndRedaction() = runBlocking {
        val result = Fylog.upload(report, mock(200, """{"success":true,"id":"k7m2x9p","url":"$url","token":"delete-only"}"""))
        assertEquals(url, result)
        val sent = checkNotNull(request)
        assertEquals("https://fylog.cn/1/log", sent.url.toString())
        assertEquals("POST", sent.method)
        val body = checkNotNull(sent.body)
        assertEquals("application/json", body.contentType().toString().substringBefore(';'))
        val buffer = okio.Buffer()
        body.writeTo(buffer)
        val json = JSONObject(buffer.readUtf8())
        assertEquals(1, json.length())
        val files = json.getJSONArray("files")
        assertEquals(1, files.length())
        val file = files.getJSONObject(0)
        assertEquals("latest.log", file.getString("name"))
        val text = file.getString("content")
        assertFalse(text.contains(report.detail))
        assertTrue(text.contains("测试"))
        assertFalse(text.contains("demo-"))
        assertFalse(text.contains("user@example.com"))
    }

    @Test fun preservesOutputAndDistinguishesFilenameErrors() = runBlocking {
        val output = "[12:34:56] [main/ERROR]: 崩溃\n\tat example.Game.run(\"test\")\r\n"
        val error = runCatching {
            Fylog.upload(GameErrorReport("分析", output), mock(400, """{"field":"filename"}"""))
        }.exceptionOrNull()
        assertTrue(error is IOException && error.message!!.contains("文件名"))
        val buffer = okio.Buffer()
        request!!.body!!.writeTo(buffer)
        assertEquals(output, JSONObject(buffer.readUtf8()).getJSONArray("files").getJSONObject(0).getString("content"))
    }

    @get:org.junit.Rule val temp = org.junit.rules.TemporaryFolder()

    @Test fun fullLogKeepsRealEventsAndStackWithoutPreviewOrTerminalCodes() = runBlocking {
        val file = temp.newFile()
        val entry = GameLogFormat.event("[Launcher] Preparing Minecraft", "INFO", java.time.LocalTime.of(9, 8, 7))
        assertEquals("[09:08:07] [ZPCL Launcher/INFO]: Preparing Minecraft", entry)
        val end = "[09:08:09] [Render thread/ERROR]: crash\n\tat example.Game.tick(Game.java:7)\n"
        val middle = "中文输出\n".repeat(9000)
        file.writeText("\uFEFF$entry\n\u001b[31m$middle\u001b[0m\u0000$end")
        val preview = GameLogFormat.preview(file, 512)
        assertTrue(preview.startsWith("\uFEFF$entry"))
        assertTrue(preview.endsWith(end))
        assertFalse(preview.contains('\uFFFD'))
        val report = GameErrorReport("不要上传这段分析", preview, FullGameOutput(file, ""))
        Fylog.upload(report, mock(200, """{"success":true,"id":"k7m2x9p","url":"$url"}"""))
        val buffer = okio.Buffer()
        request!!.body!!.writeTo(buffer)
        assertEquals("gzip", request!!.header("Content-Encoding"))
        val decoded = java.util.zip.GZIPInputStream(buffer.inputStream()).bufferedReader().use { it.readText() }
        assertEquals("$entry\n$middle$end",
            JSONObject(decoded).getJSONArray("files").getJSONObject(0).getString("content"))
    }

    @Test fun oversizedOutputSharesHeadAndCrashTailInOneLog() = runBlocking {
        val file = temp.newFile()
        java.io.RandomAccessFile(file, "rw").use {
            it.writeBytes("Minecraft startup\n")
            it.seek(GameLogFormat.SHARE_BYTES.toLong())
            it.writeBytes("\n[Render thread/ERROR]: crash\n")
        }
        val snapshot = FullGameOutput(file, "")
        assertTrue(snapshot.sharePreview)
        Fylog.upload(GameErrorReport("analysis", "", snapshot), mock(200, """{"success":true,"id":"k7m2x9p","url":"$url"}"""))
        val buffer = okio.Buffer()
        request!!.body!!.writeTo(buffer)
        val json = java.util.zip.GZIPInputStream(buffer.inputStream()).bufferedReader().use { JSONObject(it.readText()) }
        val text = json.getJSONArray("files").getJSONObject(0).getString("content")
        assertTrue(text.startsWith("Minecraft startup"))
        assertTrue(text.endsWith("crash\n"))
    }

    @Test fun neverUploadsNextSessionsOutput() = runBlocking {
        val file = temp.newFile().apply { writeText("old") }
        val snapshot = FullGameOutput(file, "")
        file.writeText("new session")
        val error = runCatching {
            Fylog.upload(GameErrorReport("分析", "old", snapshot), mock(200, "{}"))
        }.exceptionOrNull()
        assertTrue(error is IOException)
        assertNull(request)
    }

    @Test fun rejectsBadLinksAndExplainsErrors() = runBlocking {
        for ((code, body) in listOf(200 to """{"success":true,"id":"a","url":"https://other.invalid/a"}""",
            200 to "bad", 422 to "bad", 429 to "bad")) {
            val error = runCatching { Fylog.upload(report, mock(code, body)) }.exceptionOrNull()
            assertTrue(error is IOException)
        }
    }

    @Test fun blankOutputNeverUploadsAnalysis() = runBlocking {
        val error = runCatching { Fylog.upload(GameErrorReport("分析内容", "  "), mock(200, "{}")) }.exceptionOrNull()
        assertTrue(error is IOException)
        assertNull(request)
    }

    @Test fun rejectionShowsFileAndReasonWithoutSwitchingFiles() {
        var uploads = 0
        rule.setContent {
            PclTheme {
                PclGameErrorDialog(report, false, {}, {}, {}, {}, upload = {
                    uploads++
                    Fylog.upload(it, mock(422, """{"error":"文件未通过校验"}"""))
                })
            }
        }
        rule.onNodeWithText("分享链接").performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithText("文件未通过校验", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("latest.log").assertIsDisplayed()
        rule.onNodeWithText("改传 latest.log").assertDoesNotExist()
        rule.onNodeWithText("导出错误报告").assertDoesNotExist()
        assertEquals(1, uploads)
    }

    @Test fun splitArgumentsAndLongPathsStayOutOfUpload() = runBlocking {
        val file = temp.newFile()
        file.writeText("x".repeat(32760) + "\n--accessToken\nsecret-value\nCookie: abc=123; foo=456\n" +
            "[12:34:56] [main/ERROR]: java.lang.Exception\n\tat example.Game.tick(Game.java:7)\n")
        Fylog.upload(GameErrorReport("", "", FullGameOutput(file, "")),
            mock(200, """{"success":true,"id":"k7m2x9p","url":"$url"}"""))
        val buffer = okio.Buffer()
        request!!.body!!.writeTo(buffer)
        val body = java.util.zip.GZIPInputStream(buffer.inputStream()).bufferedReader().use { it.readText() }
        assertFalse(body.contains("secret-value"))
        assertFalse(body.contains("foo=456"))
        assertFalse(body.contains("x".repeat(4096)))
        assertTrue(body.contains("Game.tick"))
    }

    @Test fun summaryRequiresExplicitTapAfterRejection() {
        val sent = mutableListOf<GameErrorReport>()
        rule.setContent {
            PclTheme {
                PclGameErrorDialog(report, false, {}, {}, {}, {}, upload = {
                    sent.add(it)
                    if (sent.size == 1) throw Fylog.Rejected("无法安全处理这份日志")
                    url
                })
            }
        }
        rule.onNodeWithText("分享链接").performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithText("上传摘要").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, sent.size)
        rule.onNodeWithText("上传摘要").performClick()
        rule.onNodeWithText("复制链接").assertExists()
        assertEquals(2, sent.size)
        assertNull(sent.last().fullOutput)
        assertFalse(sent.last().output.contains("demo-key"))
    }

    @Test fun shareOnlyOnClickAndReuseLink() {
        var uploads = 0
        rule.setContent {
            PclTheme {
                PclGameErrorDialog(report, false, {}, {}, {}, {}, upload = {
                    if (++uploads == 1) throw IOException("网络错误")
                    url
                })
            }
        }
        rule.waitForIdle()
        assertEquals(0, uploads)
        rule.onNodeWithText("分享链接").performClick()
        rule.onNodeWithText("重试").performClick()
        rule.onNodeWithText(url).assertIsDisplayed()
        rule.onNodeWithText("打开链接").assertIsDisplayed()
        rule.onNodeWithText("复制链接").performClick()
        val clipboard = rule.activity.getSystemService(android.content.ClipboardManager::class.java)
        assertEquals(url, clipboard!!.primaryClip!!.getItemAt(0).text.toString())
        rule.onNodeWithText("返回").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("分享链接").performClick()
        rule.onNodeWithText(url).assertIsDisplayed()
        assertEquals(2, uploads)
    }
}
