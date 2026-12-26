package dev.zpcl.nextlab

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URI
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

internal enum class VanillaLoader(val label: String) {
    Forge("Forge"), NeoForge("NeoForge"), Fabric("Fabric"), Quilt("Quilt"),
    OptiFine("OptiFine"), Cleanroom("Cleanroom (1.12.2)")
}

internal enum class VanillaLoaderSource(val label: String) {
    Auto("自动"), Official("官方"), Mirror("BMCL API 镜像")
}

/** 只读加载器版本元数据；不接收远端 URL，也不请求安装文件。 */
internal object VanillaLoaderCatalog {
    internal enum class Format {
        ForgePromos, ForgeMirror, NeoForgeOfficial, NeoForgeMirror,
        FabricOfficial, QuiltOfficial, FabricMirror, OptiFineMirror,
    }
    internal class Endpoint private constructor(val uri: URI, val game: String, val format: Format) {
        companion object {
            fun forGame(game: String, format: Format): Endpoint {
                val (host, path) = when (format) {
                    Format.ForgePromos -> "files.minecraftforge.net" to "/net/minecraftforge/forge/promotions_slim.json"
                    Format.ForgeMirror -> "bmclapi2.bangbang93.com" to "/forge/minecraft/$game"
                    Format.NeoForgeOfficial, Format.NeoForgeMirror -> {
                        val artifact = if (game == "1.20.1") "forge" else "neoforge"
                        if (format == Format.NeoForgeOfficial) {
                            "maven.neoforged.net" to "/api/maven/versions/releases/net/neoforged/$artifact"
                        } else {
                            "bmclapi2.bangbang93.com" to "/neoforge/meta/api/maven/details/releases/net/neoforged/$artifact"
                        }
                    }
                    Format.FabricOfficial -> "meta.fabricmc.net" to "/v2/versions/loader/$game"
                    Format.QuiltOfficial -> "meta.quiltmc.org" to "/v3/versions/loader/$game"
                    Format.FabricMirror -> "bmclapi2.bangbang93.com" to "/fabric-meta/v2/versions/loader/$game"
                    Format.OptiFineMirror -> "bmclapi2.bangbang93.com" to "/optifine/$game"
                }
                require(supportsGameId(game))
                return Endpoint(URI.create(URI("https", host, path, null).toASCIIString()), game, format)
            }
        }
    }

    private val gameId = Regex("[A-Za-z0-9][A-Za-z0-9_. ∞-]{0,63}")
    private val versionLabel = Regex("[A-Za-z0-9][A-Za-z0-9_.+-]{0,95}")
    private val neoOldGame = Regex("1\\.(20|21)(?:\\.([0-9]{1,2}))?")
    private val neoCalendarGame = Regex("([2-9][0-9])\\.([1-9][0-9]?)(?:\\.([0-9]{1,2}))?(?:-((?:snapshot|pre|rc)-[0-9]{1,3}))?")
    private val neoBuild = Regex("([0-9]{1,9})(?:-([a-z]{1,12})(?:\\.([0-9]{1,9}))?)?(?:\\+([a-z]+-[0-9]{1,3}))?")
    private val neoLegacyBuild = Regex("([0-9]{1,3})\\.([0-9]{1,3})\\.([0-9]{1,6})")
    private val transport = CoroutineScope(Dispatchers.IO)

    fun supportsGameId(game: String): Boolean = gameId.matches(game)

    fun endpoint(loader: VanillaLoader, game: String, source: VanillaLoaderSource): Endpoint? {
        if (!supportsGameId(game)) return null
        val mirror = source == VanillaLoaderSource.Mirror
        val format = when (loader) {
            VanillaLoader.Forge -> if (mirror) Format.ForgeMirror else Format.ForgePromos
            VanillaLoader.Fabric -> if (mirror) Format.FabricMirror else Format.FabricOfficial
            VanillaLoader.Quilt -> if (mirror) null else Format.QuiltOfficial
            VanillaLoader.OptiFine -> if (source != VanillaLoaderSource.Official) Format.OptiFineMirror else null
            VanillaLoader.NeoForge -> if (!supportsNeoForge(game)) null else {
                if (mirror) Format.NeoForgeMirror else Format.NeoForgeOfficial
            }
            VanillaLoader.Cleanroom -> null
        }
        return format?.let { Endpoint.forGame(game, it) }
    }

    fun supportsNeoForge(game: String): Boolean = neoGameKey(game) != null

    private data class NeoGameKey(val prefix: String, val qualifier: String? = null)

    private fun neoGameKey(game: String): NeoGameKey? {
        if (game == "1.20.1") return NeoGameKey("1.20.1-")
        if (game == "25w14craftmine") return NeoGameKey("0.25w14craftmine.")
        neoOldGame.matchEntire(game)?.let {
            val (_, minor, patch) = it.groupValues
            val patchNumber = patch.toIntOrNull() ?: 0
            if (minor == "20" && patchNumber < 2) return null
            return NeoGameKey("$minor.$patchNumber.")
        }
        val calendar = neoCalendarGame.matchEntire(game) ?: return null
        val (_, year, drop, patch, qualifier) = calendar.groupValues
        if (year.toInt() < 26) return null
        return NeoGameKey("$year.$drop.${patch.toIntOrNull() ?: 0}.", qualifier.ifEmpty { null })
    }

    suspend fun read(endpoint: Endpoint, source: VanillaLoaderSource): List<String> {
        if (source != VanillaLoaderSource.Auto) return read(endpoint)
        val fallback = when (endpoint.format) {
            Format.ForgePromos -> Format.ForgeMirror
            Format.NeoForgeOfficial -> Format.NeoForgeMirror
            Format.FabricOfficial -> Format.FabricMirror
            else -> null
        } ?: return read(endpoint)
        return try {
            read(endpoint)
        } catch (_: IOException) {
            // Only automatic selection may fall back; cancellation is not a source failure.
            read(Endpoint.forGame(endpoint.game, fallback))
        }
    }

    private suspend fun read(endpoint: Endpoint): List<String> = withTimeoutOrNull(12_000L) {
        suspendCancellableCoroutine { pending ->
            val active = AtomicReference<HttpsURLConnection?>()
            val worker = transport.launch {
                try {
                    val versions = runInterruptible { request(endpoint, active) }
                    pending.resumeWith(Result.success(versions))
                } catch (e: CancellationException) {
                    pending.cancel(e)
                    throw e
                } catch (e: IOException) {
                    pending.resumeWith(Result.failure(e))
                } catch (_: SecurityException) {
                    pending.resumeWith(Result.failure(IOException("无法连接查询源，请检查网络权限。")))
                }
            }
            pending.invokeOnCancellation {
                worker.cancel()
                active.getAndSet(null)?.let { connection -> transport.launch { connection.disconnect() } }
            }
        }
    } ?: throw IOException("版本列表查询超时，请稍后重试。")

    private fun request(endpoint: Endpoint, active: AtomicReference<HttpsURLConnection?>): List<String> {
        val connection = endpoint.uri.toURL().openConnection() as HttpsURLConnection
        active.set(connection)
        try {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            connection.instanceFollowRedirects = false
            connection.requestMethod = "GET"
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            connection.useCaches = false
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Accept-Encoding", "identity")
            connection.setRequestProperty("User-Agent", "ZPCL-Next-Lab")
            val status = connection.responseCode
            if (status == 404 && endpoint.format == Format.QuiltOfficial) return emptyList()
            if (status == 400 && endpoint.format == Format.FabricOfficial) {
                val body = connection.errorStream?.use(CatalogJson::read)
                if (body?.isJsonArray == true && body.asJsonArray.size() == 0) return emptyList()
            }
            if (status != 200) throw IOException(when (status) {
                429 -> "查询过于频繁，请稍后重试。"
                in 300..399 -> "查询源返回重定向，未继续连接。"
                else -> "查询源未能返回版本列表（HTTP $status）。"
            })
            if (connection.contentLengthLong > CatalogJson.MAX_BYTES) throw invalidMetadata()
            return connection.inputStream.use { decode(endpoint, CatalogJson.read(it)) }
        } catch (_: SocketTimeoutException) {
            throw IOException("版本列表查询超时，请稍后重试。")
        } catch (_: java.net.UnknownHostException) {
            throw IOException("无法连接查询源，请检查网络后重试。")
        } catch (_: javax.net.ssl.SSLException) {
            throw IOException("无法与查询源建立安全连接。")
        } finally {
            active.compareAndSet(connection, null)
            connection.disconnect()
        }
    }

    internal fun decode(endpoint: Endpoint, json: JsonElement): List<String> {
        if (endpoint.format == Format.NeoForgeOfficial || endpoint.format == Format.NeoForgeMirror) {
            return decodeNeoForge(endpoint, json.record())
        }
        if (endpoint.format == Format.ForgePromos) {
            val promos = json.record().get("promos")?.record() ?: throw invalidMetadata()
            if (promos.entrySet().isEmpty()) throw invalidMetadata()
            return listOf("latest", "recommended").mapNotNull { suffix ->
                promos.get("${endpoint.game}-$suffix")?.asVersion()
            }.distinct()
        }
        if (!json.isJsonArray) throw invalidMetadata()
        val entries = json.asJsonArray.map { element ->
            val row = element.record()
            when (endpoint.format) {
                Format.ForgeMirror -> {
                    row.checkGame(endpoint.game)
                    row.version("version")
                }
                Format.OptiFineMirror -> {
                    row.checkGame(endpoint.game)
                    "${row.version("type")} ${row.version("patch")}"
                }
                Format.FabricOfficial, Format.QuiltOfficial, Format.FabricMirror ->
                    row.get("loader")?.record()?.version("version") ?: throw invalidMetadata()
                Format.ForgePromos, Format.NeoForgeOfficial, Format.NeoForgeMirror ->
                    error("对象目录已在数组处理前读取")
            }
        }
        return if (endpoint.format == Format.ForgeMirror) entries.asReversed().distinct() else entries.distinct()
    }

    private data class NeoVersion(val label: String, val build: Int, val preOrder: Int, val revision: Int)

    private fun decodeNeoForge(endpoint: Endpoint, json: JsonObject): List<String> {
        val key = neoGameKey(endpoint.game) ?: return emptyList()
        val entries = json.get(if (endpoint.format == Format.NeoForgeOfficial) "versions" else "files")
            ?.takeIf { it.isJsonArray }?.asJsonArray ?: throw invalidMetadata()
        return entries.asSequence().mapNotNull { entry ->
            val label = if (endpoint.format == Format.NeoForgeOfficial) entry.asVersion() else {
                val directory = entry.record()
                if (directory.get("type")?.asText() != "DIRECTORY") return@mapNotNull null
                directory.version("name")
            }
            if (!label.startsWith(key.prefix)) return@mapNotNull null
            val tail = label.removePrefix(key.prefix)
            if (endpoint.game == "1.20.1") {
                if (tail == "47.1.82") return@mapNotNull null // Only the legacy listing contains this incomplete release.
                val (_, major, minor, patch) = neoLegacyBuild.matchEntire(tail)?.groupValues
                    ?: return@mapNotNull null
                return@mapNotNull NeoVersion(label, major.toInt() * 1_000_000 + minor.toInt() * 1_000 + patch.toInt(), 0, 0)
            }
            val fields = neoBuild.matchEntire(tail)?.groupValues ?: return@mapNotNull null
            val (_, build, channel, revision, qualifier) = fields
            if (qualifier.ifEmpty { null } != key.qualifier) return@mapNotNull null
            val preOrder = when (channel) {
                "" -> 4
                "rc" -> 3
                "beta" -> 2
                "alpha" -> 1
                else -> 0
            }
            NeoVersion(label, build.toInt(), preOrder, revision.toIntOrNull() ?: 0)
        }.distinctBy { it.label }.sortedWith(compareByDescending<NeoVersion> { it.build }
            .thenByDescending { it.preOrder }.thenByDescending { it.revision }.thenBy { it.label })
            .map { it.label }.toList()
    }

    fun neoForgeVersionInfo(label: String): String =
        if (label.removePrefix("1.20.1-").any { it == '-' || it == '+' }) "测试版" else "稳定版"

    internal data class SourceProbeResult(
        val officialMs: Long?,
        val mirrorMs: Long?,
        val recommended: VanillaLoaderSource,
    )

    suspend fun probeFastestSource(): SourceProbeResult = coroutineScope {
        val official = async(Dispatchers.IO) {
            measureProbe(URI.create("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"))
        }
        val mirror = async(Dispatchers.IO) {
            measureProbe(URI.create("https://bmclapi2.bangbang93.com/mc/game/version_manifest_v2.json"))
        }
        val offMs = official.await()
        val mirMs = mirror.await()
        val recommended = when {
            offMs != null && mirMs != null -> if (mirMs <= offMs) VanillaLoaderSource.Mirror else VanillaLoaderSource.Official
            mirMs != null -> VanillaLoaderSource.Mirror
            offMs != null -> VanillaLoaderSource.Official
            else -> VanillaLoaderSource.Auto
        }
        SourceProbeResult(offMs, mirMs, recommended)
    }

    private suspend fun measureProbe(uri: URI): Long? = withTimeoutOrNull(5_000L) {
        suspendCancellableCoroutine { pending ->
            val active = AtomicReference<HttpsURLConnection?>()
            val worker = transport.launch {
                val started = System.nanoTime()
                try {
                    val elapsed = runInterruptible {
                        val connection = uri.toURL().openConnection() as HttpsURLConnection
                        active.set(connection)
                        try {
                            connection.instanceFollowRedirects = false
                            connection.requestMethod = "HEAD"
                            connection.connectTimeout = 4_000
                            connection.readTimeout = 4_000
                            connection.useCaches = false
                            connection.setRequestProperty("User-Agent", "ZPCL-Next-Lab")
                            val code = connection.responseCode
                            if (code in 200..399) ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L) else null
                        } finally {
                            active.compareAndSet(connection, null)
                            connection.disconnect()
                        }
                    }
                    pending.resumeWith(Result.success(elapsed))
                } catch (e: CancellationException) {
                    pending.cancel(e)
                    throw e
                } catch (_: Exception) {
                    pending.resumeWith(Result.success(null))
                }
            }
            pending.invokeOnCancellation {
                worker.cancel()
                active.getAndSet(null)?.let { conn -> transport.launch { conn.disconnect() } }
            }
        }
    }

    private fun JsonElement.record(): JsonObject = if (isJsonObject) asJsonObject else throw invalidMetadata()
    private fun JsonElement.asVersion(): String = asText()?.takeIf(versionLabel::matches) ?: throw invalidMetadata()
    private fun JsonObject.version(field: String): String = get(field)?.asVersion() ?: throw invalidMetadata()
    private fun JsonObject.checkGame(expected: String) {
        if (get("mcversion")?.asText() != expected) throw invalidMetadata()
    }
    private fun JsonElement.asText(): String? = if (isJsonPrimitive && asJsonPrimitive.isString) asString else null
    private fun invalidMetadata() = IOException("版本列表响应格式无效或超出大小限制。")
}
