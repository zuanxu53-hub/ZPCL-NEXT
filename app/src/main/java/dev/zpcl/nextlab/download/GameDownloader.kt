package dev.zpcl.nextlab

import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal enum class DownloadSource { Auto, Official, Mirror }

/** 官方地址 ↔ BMCLAPI 镜像的固定映射（依据 BMCLAPI 公开文档），并限制只连这些 HTTPS 主机。 */
internal object DownloadMirror {
    private const val BMCL = "https://bmclapi2.bangbang93.com"
    private const val MCIM = "https://mod.mcimirror.top"
    private val prefixes = listOf(
        "https://piston-meta.mojang.com" to BMCL,
        "https://launchermeta.mojang.com" to BMCL,
        "https://piston-data.mojang.com" to BMCL,
        "https://launcher.mojang.com" to BMCL,
        "https://resources.download.minecraft.net" to "$BMCL/assets",
        "https://libraries.minecraft.net" to "$BMCL/maven",
        "https://maven.minecraftforge.net" to "$BMCL/maven",
        "https://files.minecraftforge.net/maven" to "$BMCL/maven",
        "https://maven.neoforged.net/releases" to "$BMCL/maven",
        "https://maven.fabricmc.net" to "$BMCL/maven",
        "https://meta.fabricmc.net" to "$BMCL/fabric-meta",
        "https://maven.quiltmc.org/repository/release" to "$BMCL/maven",
        // 资源文件（Mod / 存档 / 资源包…）：CurseForge 与 Modrinth 的 CDN 由 MCIM 镜像同路径代理。
        "https://edge.forgecdn.net" to MCIM,
        "https://mediafilez.forgecdn.net" to MCIM,
        "https://cdn-raw.modrinth.com" to MCIM,
        "https://cdn.modrinth.com" to MCIM,
    )
    private val allowedHosts = setOf(
        "piston-meta.mojang.com", "launchermeta.mojang.com", "piston-data.mojang.com", "launcher.mojang.com",
        "resources.download.minecraft.net", "libraries.minecraft.net", "maven.minecraftforge.net",
        "files.minecraftforge.net", "maven.neoforged.net", "maven.fabricmc.net", "meta.fabricmc.net",
        "maven.quiltmc.org", "meta.quiltmc.org", "bmclapi2.bangbang93.com",
        "edge.forgecdn.net", "mediafilez.forgecdn.net", "cdn.modrinth.com", "cdn-raw.modrinth.com",
        "mod.mcimirror.top",
    )

    // 只在路径中转义模组文件名的方括号，保留签名参数和已有百分号编码。
    fun encodeSpaces(raw: String): String {
        val url = raw.replace(" ", "%20")
        val pathStart = if (url.contains("://")) url.indexOf('/', url.indexOf("://") + 3) else 0
        val pathEnd = url.indexOfAny(charArrayOf('?', '#')).takeIf { it >= 0 } ?: url.length
        if (pathStart !in 0 until pathEnd) return url
        val path = url.substring(pathStart, pathEnd).replace("[", "%5B").replace("]", "%5D")
        return url.substring(0, pathStart) + path + url.substring(pathEnd)
    }

    fun resolveRedirect(current: String, location: String?): String {
        if (location.isNullOrBlank()) throw IOException("重定向缺少目标")
        return try {
            URI(current).resolve(encodeSpaces(location)).toString()
        } catch (e: IllegalArgumentException) {
            throw IOException("重定向地址格式无效", e)
        }
    }

    fun mirror(url: String): String? = prefixes.firstOrNull { url.startsWith(it.first + "/") }
        ?.let { it.second + url.removePrefix(it.first) }

    /**
     * 按所选下载源给出尝试顺序。所选源排在前面，另一个源作为兜底：
     * 自动 / 镜像 = 镜像 → 官方；官方 = 官方 → 镜像。
     * 文件都有 SHA-1 校验，换源不会影响完整性。
     */
    fun candidates(url: String, source: DownloadSource): List<String> {
        val encoded = encodeSpaces(url)
        val m = mirror(encoded)
        val list = when (source) {
            DownloadSource.Official -> listOfNotNull(encoded, m)
            DownloadSource.Mirror, DownloadSource.Auto -> listOfNotNull(m, encoded)
        }
        return list.distinct().filter(::allowed)
    }

    fun allowed(url: String): Boolean = runCatching {
        val u = URI(url)
        u.scheme == "https" && u.host in allowedHosts && u.userInfo == null && (u.port == -1 || u.port == 443)
    }.getOrDefault(false)

    /**
     * BMCLAPI 的文件接口（/maven、/optifine …）会 302 到 OpenBMCLAPI 的分发节点，节点是社区贡献的服务器，
     * 域名和端口都不固定（例如 bmclapi23.sakura.sld.tw:443），无法列进白名单。
     * 所以：只要重定向链是从 BMCLAPI 主站发出的，就放行任意 HTTPS 节点（仍禁止 http 与带账号的地址）。
     */
    fun allowedHop(url: String, viaBmcl: Boolean): Boolean = allowed(url) || viaBmcl && runCatching {
        val u = URI(url)
        u.scheme == "https" && !u.host.isNullOrBlank() && u.userInfo == null
    }.getOrDefault(false)

    fun isBmcl(url: String): Boolean = runCatching { URI(url).host == "bmclapi2.bangbang93.com" }.getOrDefault(false)
}

/** 服务器明确返回了非 2xx/3xx 状态码（区别于断网、超时）。 */
internal class HttpStatusException(val code: Int, val url: String) : IOException("HTTP $code：$url")

internal data class DownloadTask(val target: File, val url: String, val sha1: String?, val size: Long?,
    val alternativeUrls: List<String> = emptyList(), val sha512: String? = null)

internal class DownloadProgress {
    val doneFiles = AtomicInteger()
    val totalFiles = AtomicInteger()
    /** 当前安装步骤里需要下载的已知总字节数，供管理页显示真实传输进度。 */
    val totalBytes = AtomicLong()
    val bytes = AtomicLong()
}

/** 只在当前下载批次内比较官方 CDN 和镜像。 */
internal class PackDownloadSources {
    private val costs = mutableMapOf<String, Double>()
    private var samples = 0

    @Synchronized fun order(urls: List<String>): List<String> {
        if (urls.size < 2 || DownloadMirror.mirror(urls[1]) != urls[0]) return urls
        val mirror = costs[URI(urls[0]).host]
        val official = costs[URI(urls[1]).host]
        val preferOfficial = when {
            mirror != null && official != null -> official < mirror
            mirror != null && mirror >= 8000 -> true
            official != null && official >= 8000 -> false
            else -> samples++ % 2 == 0
        }
        return if (preferOfficial) listOf(urls[1], urls[0]) + urls.drop(2) else urls
    }

    @Synchronized fun record(url: String, bytes: Long, elapsedMs: Long, success: Boolean) {
        val host = URI(url).host
        // 短请求计入连接开销，大文件按每 MiB 用时比较。
        val sample = if (success) elapsedMs.coerceAtLeast(1) / (0.25 + bytes / 1048576.0) else 30000.0
        val previous = costs[host]
        costs[host] = if (previous == null) sample else previous * 0.65 + sample * 0.35
    }
}

internal object GameDownloader {
    private const val ASSET_HOST = "https://resources.download.minecraft.net/"
    private val assetClient by lazy {
        okhttp3.OkHttpClient.Builder()
            .connectionPool(okhttp3.ConnectionPool(16, 2, java.util.concurrent.TimeUnit.MINUTES))
            .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
    }

    private const val MAX_FILE = 512L * 1024 * 1024
    /** 全局默认最大下载并发线程数，由「设置 → 其他 → 最大线程数」更新。 */
    @Volatile internal var defaultParallel: Int = 32
    /** 每轮开始前的等待；第二轮起要跨过系统 DNS 负缓存（约 10 秒）。 */
    internal val RETRY_BACKOFF_MS = longArrayOf(0, 1_500, 11_000)
    private val hex = Regex("[0-9a-f]{40}")
    /** 大于 8 MiB 才考虑分段；每段至少 2 MiB，避免小文件拆得过碎。 */
    private const val SEGMENT_MIN_SIZE = 8L * 1024 * 1024
    private const val SEGMENT_MIN_PIECE = 2L * 1024 * 1024
    /** 单批最多同时分段 2 个文件，避免小文件队列被大文件切片饿死。 */
    private const val SEGMENT_MAX_FILES = 2
    private val activeSegmentedFiles = AtomicInteger()
    private val contentRangePattern = Regex("bytes (\\d+)-(\\d+)/(\\d+)")
    /** PCL2 同样会避开这些已知 Range 不稳定/有限流的源：让它们直接走稳妥的单流下载。 */
    private val noRangeHosts = setOf(
        "bmclapi2.bangbang93.com", "github.com", "githubusercontent.com",
        "optifine.net", "pcl2-server", "meloong.com", "momot.rs",
    )

    internal fun supportsSegmentedHost(url: String): Boolean = runCatching {
        val host = URI(url).host?.lowercase() ?: return@runCatching false
        noRangeHosts.none { host == it || host.endsWith(".$it") }
    }.getOrDefault(false)

    /**
     * 全局动态连接额度：普通下载与 Range 分段共享同一上限；配置改动立即生效。
     * 等待期间是可取消的，下载取消时不会泄漏名额或卡住队列。
     */
    internal fun segmentRanges(total: Long, count: Int): List<LongRange> {
        require(total > 0 && count > 0)
        return (0 until count).map { i -> total * i / count until total * (i + 1) / count }
    }

    /** PCL2 空闲线程策略：返回最大区间及其等长/近等长的两半；小尾段不再切。 */
    internal fun splitRange(range: LongRange): Pair<LongRange, LongRange>? {
        val length = range.last - range.first + 1
        if (length < SEGMENT_MIN_PIECE * 2) return null
        val middle = range.first + length / 2 - 1
        return (range.first..middle) to ((middle + 1)..range.last)
    }

    internal data class SegmentPlan(val workerCount: Int, val initialRanges: List<LongRange>)

    internal fun segmentPlan(total: Long, parallel: Int): SegmentPlan {
        require(total > 0)
        val workers = parallel.coerceIn(SystemSetup.MIN_THREADS, SystemSetup.MAX_THREADS)
        val initialCount = (total / SEGMENT_MIN_PIECE).toInt().coerceAtLeast(1).coerceAtMost(workers)
        return SegmentPlan(workers, segmentRanges(total, initialCount))
    }

    internal fun shouldUseSegments(size: Long?, hasHash: Boolean): Boolean =
        size != null && size in SEGMENT_MIN_SIZE..MAX_FILE && hasHash

    private fun MessageDigest.hexDigest(): String {
        val alphabet = "0123456789abcdef"
        return buildString {
            for (b in digest()) {
                append(alphabet[(b.toInt() ushr 4) and 15])
                append(alphabet[b.toInt() and 15])
            }
        }
    }

    private fun File.feedDigests(first: MessageDigest?, second: MessageDigest?) {
        if (first == null && second == null) return
        inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                first?.update(buf, 0, n)
                second?.update(buf, 0, n)
            }
        }
    }

    fun sha1(file: File): String = MessageDigest.getInstance("SHA-1").let { md ->
        file.feedDigests(md, null)
        md.hexDigest()
    }

    private class Checksums(private val task: DownloadTask) {
        val first = task.sha1?.let { MessageDigest.getInstance("SHA-1") }
        val second = task.sha512?.let { MessageDigest.getInstance("SHA-512") }

        fun matches() = first?.hexDigest() == task.sha1 && second?.hexDigest() == task.sha512
    }

    /** 已存在且大小/哈希一致即跳过；无哈希时只要求非空。 */
    fun satisfied(t: DownloadTask): Boolean {
        val f = t.target
        if (!f.isFile || f.length() == 0L) return false
        if (t.size != null && f.length() != t.size) return false
        val checks = Checksums(t)
        f.feedDigests(checks.first, checks.second)
        return checks.matches()
    }

    suspend fun fetch(t: DownloadTask, source: DownloadSource, progress: DownloadProgress? = null,
                      sharedPermit: Semaphore? = null, parallelLimit: Int = defaultParallel) {
        require(t.sha1 == null || hex.matches(t.sha1)) { "SHA-1 格式无效" }
        if (satisfied(t)) return
        fetchMissing(t, source, progress, sharedPermit, parallelLimit)
    }

    private suspend fun fetchMissing(t: DownloadTask, source: DownloadSource, progress: DownloadProgress?,
                                     sharedPermit: Semaphore?, parallelLimit: Int,
                                     packSources: PackDownloadSources? = null, firstPass: Boolean = false) {
        require(t.sha1 == null || hex.matches(t.sha1)) { "SHA-1 格式无效" }
        val urls = (listOf(t.url) + t.alternativeUrls).flatMap { DownloadMirror.candidates(it, source) }.distinct()
        if (urls.isEmpty()) throw IOException("下载地址不在允许列表中：${t.url}")
        val ordered = packSources?.order(urls) ?: urls
        val transferLimit = parallelLimit.coerceIn(SystemSetup.MIN_THREADS, SystemSetup.MAX_THREADS)
        val permit = sharedPermit ?: Semaphore(transferLimit)
        var last: IOException? = null
        // 每一轮把所有候选源都试一遍；轮与轮之间退避等待。
        // 系统会把 DNS 解析失败缓存约 10 秒，立刻重试只会拿到同一个失败结果，所以必须等一会儿。
        for (wait in RETRY_BACKOFF_MS) {
            if (firstPass && wait > 0) break
            if (wait > 0) delay(wait)
            currentCoroutineContext().ensureActive()
            try {
                val segmented = trySegmented(ordered, t, progress, permit, transferLimit)
                if (segmented) return
            } catch (e: CancellationException) {
                throw e
            } catch (e: InterruptedIOException) {
                if (e !is SocketTimeoutException) throw e
                last = e
            } catch (e: IOException) { last = e }
            for (url in ordered) {
                currentCoroutineContext().ensureActive()
                try {
                    permit.withPermit {
                        val start = System.nanoTime()
                        try {
                            runInterruptible(Dispatchers.IO) { transfer(url, t, progress) }
                            packSources?.record(url, t.target.length(), (System.nanoTime() - start) / 1_000_000, true)
                        } catch (e: IOException) {
                            packSources?.record(url, 0, 0, false)
                            throw e
                        }
                    }
                    return
                } catch (e: InterruptedIOException) {
                    if (e is SocketTimeoutException) last = e else throw e
                } catch (e: IOException) { last = e }
            }
        }
        val host = runCatching { URI(ordered.last()).host }.getOrNull()
        throw IOException("${last?.message ?: "下载失败"}（${t.target.name}${host?.let { "，$it" } ?: ""}）", last)
    }

    /**
     * 并发下载一批文件。单个文件失败不会立刻中断整批：先把能下的都下完，
     * 再以低并发对失败的文件补一轮，最后仍失败才报错（已完成的文件保留，可续传式重试）。
     */
    internal suspend fun runQueue(size: Int, parallel: Int, work: suspend (Int) -> Unit) = coroutineScope {
        val next = AtomicInteger()
        repeat(minOf(size, parallel.coerceAtLeast(1))) {
            launch(Dispatchers.IO) {
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val index = next.getAndIncrement()
                    if (index >= size) break
                    work(index)
                }
            }
        }
    }

    suspend fun fetchAll(tasks: List<DownloadTask>, source: DownloadSource, progress: DownloadProgress,
                         parallel: Int = defaultParallel, modpack: Boolean = false) {
        val bulkResources = modpack || (tasks.isNotEmpty() && tasks.all { it.url.startsWith(ASSET_HOST) })
        val packSources = if (bulkResources && source == DownloadSource.Auto) PackDownloadSources() else null
        val effParallel = parallel.coerceIn(SystemSetup.MIN_THREADS, SystemSetup.MAX_THREADS)
        progress.totalFiles.addAndGet(tasks.size)
        progress.totalBytes.set(tasks.sumOf { it.size?.coerceAtLeast(0L) ?: 0L })
        progress.bytes.set(0L)
        var pending = tasks.sortedByDescending { it.size ?: 0L }
        val lastError = java.util.concurrent.atomic.AtomicReference<IOException>()
        for (pass in 0 until 2) {
            if (pending.isEmpty()) return
            if (pass > 0) delay(2_000)
            val limit = if (pass == 0) effParallel else minOf(4, effParallel)
            val gate = Semaphore(limit)
            val failed = java.util.concurrent.ConcurrentLinkedQueue<DownloadTask>()
            val batch = pending
            runQueue(batch.size, limit * 2) { index ->
                val t = batch[index]
                try {
                    if (satisfied(t)) {
                        progress.totalBytes.addAndGet(-(t.size?.coerceAtLeast(0L) ?: 0L))
                    } else {
                        fetchMissing(t, source, progress, gate, limit, packSources, firstPass = bulkResources && pass == 0)
                    }
                    progress.doneFiles.incrementAndGet()
                } catch (e: IOException) {
                    if (e is InterruptedIOException && e !is SocketTimeoutException) throw e
                    lastError.set(e)
                    failed.add(t)
                }
            }
            pending = failed.toList()
        }
        if (pending.isNotEmpty()) throw IOException(
            "${pending.size} 个文件下载失败：${lastError.get()?.message ?: "未知错误"}。请检查网络后重试，已下载的文件会保留。",
            lastError.get())
    }

    suspend fun text(url: String, source: DownloadSource, limit: Long = 8L * 1024 * 1024): String {
        var last: IOException? = null
        for (wait in RETRY_BACKOFF_MS) for (u in DownloadMirror.candidates(url, source)) {
            if (wait > 0 && u == DownloadMirror.candidates(url, source).first()) delay(wait)
            currentCoroutineContext().ensureActive()
            try {
                return runInterruptible(Dispatchers.IO) {
                    open(u).let { c ->
                        try {
                            if (c.contentLengthLong > limit) throw IOException("响应过大")
                            c.inputStream.use { input ->
                                val out = java.io.ByteArrayOutputStream()
                                val buf = ByteArray(16 * 1024); var total = 0L
                                while (true) {
                                    val n = input.read(buf); if (n < 0) break
                                    total += n; if (total > limit) throw IOException("响应过大")
                                    out.write(buf, 0, n)
                                }
                                out.toString("UTF-8")
                            }
                        } finally { c.disconnect() }
                    }
                }
            } catch (e: IOException) { last = e }
        }
        throw last ?: IOException("没有可用的下载地址：$url")
    }

    private fun open(url: String): HttpsURLConnection {
        var current = url
        var viaBmcl = false
        repeat(5) {
            if (!DownloadMirror.allowedHop(current, viaBmcl)) throw IOException("重定向到了未允许的地址：${runCatching { URI(current).host }.getOrNull()}")
            if (DownloadMirror.isBmcl(current)) viaBmcl = true
            val c = URI(current).toURL().openConnection() as HttpsURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 8_000; c.readTimeout = 15_000; c.useCaches = false
            c.setRequestProperty("User-Agent", "ZPCL-Next-Lab")
            val code = try { c.responseCode } catch (e: SocketTimeoutException) {
                c.disconnect(); throw IOException("连接超时")
            } catch (e: UnknownHostException) {
                c.disconnect(); throw IOException("无法解析主机 ${URI(current).host}", e)
            }
            when (code) {
                HttpURLConnection.HTTP_OK -> return c
                301, 302, 303, 307, 308 -> {
                    val next = c.getHeaderField("Location"); c.disconnect()
                    current = DownloadMirror.resolveRedirect(current, next)
                }
                else -> { c.disconnect(); throw HttpStatusException(code, current) }
            }
        }
        throw IOException("重定向次数过多")
    }

    private data class RangeSource(val url: String, val total: Long)
    private data class PendingRange(val start: Long, val end: Long)

    /** 只对尚未写入的尾段补传一次。完整性最终由整文件摘要确认。 */
    internal suspend fun transferRange(start: Long, end: Long, sources: List<String>,
                                       read: suspend (String, Long, (Long) -> Unit) -> Unit) {
        var position = start
        repeat(2) { attempt ->
            currentCoroutineContext().ensureActive()
            try {
                read(sources[attempt % sources.size], position) { n -> position += n }
                if (position != end + 1) throw IOException("分段长度不符")
                return
            } catch (e: IOException) {
                if (attempt > 0 || position > end || (e is InterruptedIOException && e !is SocketTimeoutException)) throw e
            }
        }
    }

    private suspend fun trySegmented(urls: List<String>, task: DownloadTask, progress: DownloadProgress?,
                                     permit: Semaphore, parallel: Int): Boolean {
        val expected = task.size ?: return false
        if (parallel <= 1 || !shouldUseSegments(expected, task.sha1 != null || task.sha512 != null)) return false
        if (urls.none(::supportsSegmentedHost)) return false
        if (activeSegmentedFiles.incrementAndGet() > SEGMENT_MAX_FILES) {
            activeSegmentedFiles.decrementAndGet()
            return false
        }
        try {
            var source: RangeSource? = null
            for (url in urls.filter(::supportsSegmentedHost)) {
                currentCoroutineContext().ensureActive()
                source = permit.withPermit { withContext(Dispatchers.IO) { probeRange(url) } }
                    ?.takeIf { it.total == expected }
                if (source != null) break
            }
            val ranged = source ?: return false
            val sources = (listOf(ranged.url) + urls.filter(::supportsSegmentedHost)).distinct()
            val dir = task.target.parentFile ?: return false
            if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) return false
            val part = File(dir, task.target.name + ".segpart")
            val accounted = AtomicLong()
            val queue = java.util.PriorityQueue<PendingRange>(compareByDescending { it.end - it.start + 1 })
            // 首批区间控制在约 2 MiB，剩余线程后续再动态切分最大区间。
            val plan = segmentPlan(ranged.total, parallel)
            val permits = minOf(plan.workerCount, plan.initialRanges.size)
            plan.initialRanges.forEach { queue.add(PendingRange(it.first, it.last)) }
            val queueLock = Any()
            val failed = java.util.concurrent.atomic.AtomicBoolean(false)

            fun takeNext(): PendingRange? = synchronized(queueLock) {
                if (failed.get() || queue.isEmpty()) return@synchronized null
                val biggest = queue.poll() ?: return@synchronized null
                // 模拟 PCL2：空闲 worker 从最大剩余区间的中点再切一半；
                // 低于阈值时就直接下载完整尾段，保证队列能自然耗尽。
                val split = splitRange(biggest.start..biggest.end) ?: return@synchronized biggest
                queue.add(PendingRange(split.first.first, split.first.last))
                queue.add(PendingRange(split.second.first, split.second.last))
                queue.poll() ?: return@synchronized null
            }

            try {
                part.delete()
                RandomAccessFile(part, "rw").use { raf ->
                    raf.setLength(ranged.total)
                    val channel = raf.channel
                    coroutineScope {
                        val workerCount = permits.coerceAtLeast(1)
                        repeat(workerCount) {
                            launch(Dispatchers.IO) {
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val range = takeNext() ?: break
                                    try {
                                        transferRange(range.start, range.end, sources) { url, offset, advance ->
                                            permit.withPermit {
                                                runInterruptible(Dispatchers.IO) {
                                                    fetchRange(url, offset, range.end, ranged.total, channel) { n ->
                                                        advance(n)
                                                        accounted.addAndGet(n)
                                                        progress?.bytes?.addAndGet(n)
                                                    }
                                                }
                                            }
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        failed.set(true)
                                        throw e
                                    }
                                }
                            }
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                if (failed.get() || queue.isNotEmpty()) throw IOException("分段下载未完成")
                if (part.length() != expected) throw IOException("分段文件大小不符：${task.target.name}")
                val checks = Checksums(task)
                part.feedDigests(checks.first, checks.second)
                if (!checks.matches()) throw IOException("分段文件哈希校验失败：${task.target.name}")
                if (task.target.exists() && !task.target.delete()) throw IOException("无法替换旧文件")
                if (!part.renameTo(task.target)) throw IOException("无法写入：${task.target.name}")
                return true
            } catch (e: CancellationException) {
                progress?.bytes?.addAndGet(-accounted.get())
                throw e
            } catch (e: Exception) {
                progress?.bytes?.addAndGet(-accounted.get())
                // 分段有任一异常时整个临时文件作废，由上层按源列表普通下载重试。
                return false
            } finally {
                part.delete()
            }
        } finally {
            activeSegmentedFiles.decrementAndGet()
        }
    }
    /** Range requests repeat the downloader's HTTPS allowlist and redirect checks at every hop. */
    private fun rangeConnection(startUrl: String, start: Long, end: Long): HttpsURLConnection {
        var current = startUrl
        var viaBmcl = false
        repeat(5) {
            if (!DownloadMirror.allowedHop(current, viaBmcl)) throw IOException("重定向到了未允许的地址")
            if (DownloadMirror.isBmcl(current)) viaBmcl = true
            val c = URI(current).toURL().openConnection() as HttpsURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 8_000; c.readTimeout = 15_000; c.useCaches = false
            c.setRequestProperty("User-Agent", "ZPCL-Next-Lab")
            c.setRequestProperty("Range", "bytes=$start-$end")
            c.setRequestProperty("Accept-Encoding", "identity")
            val code = try { c.responseCode } catch (e: Exception) { c.disconnect(); throw e }
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = c.getHeaderField("Location")
                c.disconnect()
                current = DownloadMirror.resolveRedirect(current, location)
            } else {
                if (code != HttpURLConnection.HTTP_PARTIAL) {
                    c.disconnect(); throw IOException("服务器不支持 Range：HTTP $code")
                }
                return c
            }
        }
        throw IOException("重定向次数过多")
    }

    private fun probeRange(url: String): RangeSource? = runCatching {
        val c = rangeConnection(url, 0, 0)
        try {
            if (c.getHeaderField("Content-Encoding")?.let { !it.equals("identity", true) } == true) return null
            val m = contentRangePattern.matchEntire(c.getHeaderField("Content-Range") ?: return null) ?: return null
            if (m.groupValues[1].toLong() != 0L || m.groupValues[2].toLong() != 0L) return null
            RangeSource(c.url.toString().takeIf { DownloadMirror.allowed(it) && supportsSegmentedHost(it) } ?: url, m.groupValues[3].toLong().also { if (it <= 0) return null })
        } finally { c.disconnect() }
    }.getOrNull()

    private fun fetchRange(url: String, start: Long, end: Long, total: Long, channel: FileChannel, onBytes: (Long) -> Unit) {
        val c = rangeConnection(url, start, end)
        try {
            if (c.getHeaderField("Content-Encoding")?.let { !it.equals("identity", true) } == true) throw IOException("Range 响应被压缩")
            val match = contentRangePattern.matchEntire(c.getHeaderField("Content-Range") ?: "")
                ?: throw IOException("缺少有效 Content-Range")
            if (match.groupValues[1].toLong() != start || match.groupValues[2].toLong() != end || match.groupValues[3].toLong() != total) {
                throw IOException("Content-Range 与请求区间不符")
            }
            c.inputStream.use { input ->
                val buffer = ByteArray(64 * 1024)
                var position = start
                while (position <= end) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedIOException("已取消")
                    val n = input.read(buffer, 0, minOf(buffer.size.toLong(), end - position + 1).toInt())
                    if (n < 0) throw IOException("Range 响应提前结束")
                    var written = 0
                    val bytes = ByteBuffer.wrap(buffer, 0, n)
                    while (bytes.hasRemaining()) written += channel.write(bytes, position + written)
                    position += n
                    onBytes(n.toLong())
                }
                if (input.read() != -1) throw IOException("Range 响应超过请求长度")
            }
        } finally { c.disconnect() }
    }

    /** 大批量小资源共用连接池，可在同一个 HTTP/2 连接上并发传输。 */
    private fun assetStream(url: String): java.io.InputStream {
        var current = url
        var viaBmcl = false
        repeat(5) {
            if (!DownloadMirror.allowedHop(current, viaBmcl)) throw IOException("资源重定向地址不受信任")
            if (DownloadMirror.isBmcl(current)) viaBmcl = true
            val request = okhttp3.Request.Builder().url(current)
                .header("User-Agent", "ZPCL-Next-Lab").header("Accept-Encoding", "identity").build()
            val response = assetClient.newCall(request).execute()
            if (response.code == 200) {
                // 由 transfer 中的 use 关闭响应流并归还连接。
                response.body?.let { return it.byteStream() }
                response.close()
                throw IOException("资源响应为空")
            }
            response.use {
                if (it.code !in listOf(301, 302, 303, 307, 308)) throw HttpStatusException(it.code, current)
                current = DownloadMirror.resolveRedirect(current, it.header("Location"))
            }
        }
        throw IOException("资源重定向次数过多")
    }

    private fun transfer(url: String, t: DownloadTask, progress: DownloadProgress?) {
        val dir = t.target.parentFile ?: throw IOException("目标路径无效")
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("无法创建目录：${dir.name}")
        val c = if (t.url.startsWith(ASSET_HOST) && t.sha1 != null) null else open(url)
        val part = File(dir, t.target.name + ".part")
        var total = 0L
        try {
            val checks = Checksums(t)
            (c?.inputStream ?: assetStream(url)).use { input -> part.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedIOException("已取消")
                    val n = input.read(buf); if (n < 0) break
                    total += n
                    if (total > (t.size ?: MAX_FILE) || total > MAX_FILE) throw IOException("文件超出声明大小")
                    out.write(buf, 0, n)
                    checks.first?.update(buf, 0, n)
                    checks.second?.update(buf, 0, n)
                    progress?.bytes?.addAndGet(n.toLong())
                }
            } }
            if (t.size != null && total != t.size) throw IOException("文件大小不符：${t.target.name}")
            if (!checks.matches()) throw IOException("文件哈希校验失败：${t.target.name}")
            if (t.target.exists() && !t.target.delete()) throw IOException("无法替换旧文件")
            if (!part.renameTo(t.target)) throw IOException("无法写入：${t.target.name}")
        } catch (e: Exception) {
            progress?.bytes?.addAndGet(-total)
            throw e
        } finally {
            c?.disconnect(); part.delete()
        }
    }
}
