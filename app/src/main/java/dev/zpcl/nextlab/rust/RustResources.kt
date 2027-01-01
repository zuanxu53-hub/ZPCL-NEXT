package dev.zpcl.nextlab

import java.io.*
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.MessageDigest
import java.util.Base64
import kotlinx.coroutines.*
import org.bouncycastle.crypto.digests.Blake2bDigest
import org.bouncycastle.math.ec.rfc8032.Ed25519
import org.json.JSONObject

data class RustModFile(val file: CatalogFile, val sha256: String, val native: Boolean)

internal object RustResources {
    const val VERSION = "26.3 · Rust"
    private const val SITE = "https://sunrise-org.github.io/sunrise-mods/v2/"
    fun iconUri(raw: String): java.net.URI? {
        if (raw.length > 1024 || !raw.startsWith(SITE + "pages/")) return null
        val path = raw.removePrefix(SITE)
        if (".." in path || !path.all { it.isLetterOrDigit() || it in "/_.-" }) return null
        return java.net.URI.create(raw)
    }

    // Starling registry public verification key
    private const val PUBLIC = "RWTNJaFJ4AekHG/RgVrgmJpvy9B2EaeqbdSNuseKUx2XPxaOZkChLV0q"
    private val modId = Regex("[a-z0-9_][a-z0-9_-]{0,95}")
    private val digest = Regex("[a-f0-9]{64}")
    private fun download(url: String, out: OutputStream, limit: Long, progress: DownloadProgress? = null) {
        URL(url).openConnection().apply {
            connectTimeout = 12000
            readTimeout = 20000
        }.getInputStream().use { stream ->
            val buf = ByteArray(32768)
            var size = 0L
            while (true) {
                if (Thread.interrupted()) throw InterruptedException()
                val n = stream.read(buf)
                if (n < 0) break
                size += n
                check(size <= limit) { "文件超过大小限制" }
                out.write(buf,0,n)
                progress?.bytes?.addAndGet(n.toLong())
            }
        }
    }

    fun verify(bytes: ByteArray): JSONObject {
        var pos = 0
        val lines = List(4) {
            val start = pos
            while (pos < bytes.size && bytes[pos] != 10.toByte()) pos++
            require(pos < bytes.size)
            String(bytes,start,pos++ - start,Charsets.UTF_8)
        }
        val key = Base64.getDecoder().decode(PUBLIC)
        val sig = Base64.getDecoder().decode(lines[1])
        val global = Base64.getDecoder().decode(lines[3])
        require(sig.size == 74 && sig[0] == 69.toByte() && sig[1] == 68.toByte() &&
            sig.sliceArray(2..9).contentEquals(key.sliceArray(2..9)) && global.size == 64)
        val hash = ByteArray(64)
        Blake2bDigest(512).apply { update(bytes,pos,bytes.size-pos); doFinal(hash,0) }
        val comment = sig.copyOfRange(10,74) + lines[2].removePrefix("trusted comment: ").toByteArray()
        check(Ed25519.verify(sig,10,key,10,hash,0,64) &&
            Ed25519.verify(global,0,key,10,comment,0,comment.size)) { "Sunrise 目录签名无效" }
        return JSONObject(String(bytes,pos,bytes.size-pos,Charsets.UTF_8)).also { check(it.getInt("schema")==2) }
    }

    private var cached: Pair<Long,JSONObject>? = null
    @Synchronized private fun index(): JSONObject {
        val now = System.currentTimeMillis()
        cached?.takeIf { now - it.first in 0..300000L }?.let { return it.second }
        val out = ByteArrayOutputStream()
        download(SITE+"index.signed",out,16L*1024*1024)
        val data = verify(out.toByteArray())
        check(data.getLong("serial") >= (cached?.second?.getLong("serial") ?: 0))
        cached = now to data
        return data
    }

    suspend fun mods(q: CatalogQuery, offset: Int) = runInterruptible(Dispatchers.IO) {
        try { page(index(),q,offset) }
        catch (e: Exception) { throw OnlineCatalogException("Sunrise 目录读取失败：" + e.message, cause=e) }
    }

    suspend fun installedProjects() = runInterruptible(Dispatchers.IO) {
        val data = index()
        val projects = data.getJSONArray("projects")
        buildMap {
            for (i in 0 until projects.length()) {
                val p = projects.getJSONObject(i)
                val id = p.optString("mod")
                if (!modId.matches(id) || p.optString("kind") !in listOf("mod", "native-mod")) continue
                val icon = (SITE + p.optString("icon")).takeIf { iconUri(it) != null }
                put(id, CatalogProject(id, p.optString("name", id), "", 0, "", CatalogSource.MODRINTH, icon))
            }
        }
    }

    fun page(data: JSONObject, q: CatalogQuery, offset: Int): CatalogPage {
        val files = mutableMapOf<String,RustModFile>()
        val projects = data.getJSONArray("projects")
        val revoked = data.getJSONArray("revoked")
        val items = (0 until projects.length()).mapNotNull { i ->
            val p = projects.getJSONObject(i)
            val id = p.getString("mod")
            val native = p.optString("kind") == "native-mod"
            if ((!native && p.optString("kind") != "mod") || !modId.matches(id)) return@mapNotNull null
            val title = p.optString("name",id)
            val summary = p.optString("summary")
            if (!"$title $id $summary".contains(q.keyword,true)) return@mapNotNull null
            val releases = p.getJSONArray("releases")
            val r = (0 until releases.length()).reversed().map { releases.getJSONObject(it) }.firstOrNull { v ->
                val f = v.getJSONObject("file")
                val hash = f.optString("sha256")
                digest.matches(hash) && f.optLong("size") in 1L..268435456L &&
                    f.optString("url").startsWith("https://github.com/") &&
                    (0 until revoked.length()).none { j ->
                        val ban = revoked.getJSONObject(j)
                        ban.optString("project") in listOf(id,p.optString("id")) &&
                            (ban.isNull("sha256") || ban.optString("sha256") == hash)
                    }
            } ?: return@mapNotNull null
            val f = r.getJSONObject("file")
            val name = id + if (native) ".hnmod" else ".smod"
            val file = CatalogFile(name,listOf(VERSION),title+" "+r.getString("version"),
                sizeBytes=f.getLong("size"),url=f.getString("url"))
            files[id] = RustModFile(file,f.getString("sha256"),native)
            val icon = p.optString("icon").takeIf { it.startsWith("pages/") && ".." !in it }?.let { SITE+it }
            CatalogProject(id,title,summary,p.optLong("downloads"),"https://playsunrise.net/mods/"+p.getString("id"),
                CatalogSource.MODRINTH,icon,listOf(if(native) "原生模组 · 需编译" else "内容模组"),
                listOf(VERSION),updatedAt=r.optString("published"))
        }
        val sorted = when(q.sort) {
            CatalogSort.DOWNLOADS -> items.sortedByDescending { it.downloads }
            CatalogSort.UPDATED, CatalogSort.NEWEST -> items.sortedByDescending { it.updatedAt }
            else -> items.sortedBy { files[it.id]?.native }
        }
        return CatalogPage(sorted.drop(offset).take(20),items.size,(offset+20).takeIf { it < items.size },rustMods=files)
    }

    fun install(mod: RustModFile, target: File, progress: DownloadProgress) {
        val tmp = File.createTempFile("rust-", ".part",target.parentFile)
        try {
            val size = requireNotNull(mod.file.sizeBytes)
            val url = requireNotNull(mod.file.url)
            fun fetch(source: String) {
                progress.bytes.set(0)
                val md = MessageDigest.getInstance("SHA-256")
                java.security.DigestOutputStream(tmp.outputStream(),md).use {
                    download(source,it,size,progress)
                }
                if (tmp.length()!=size || md.digest().joinToString("") { "%02x".format(it) } != mod.sha256)
                    throw IOException("模组校验失败")
            }
            try { fetch(url) }
            catch (e: IOException) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                fetch("https://gh-proxy.com/$url")
            }
            synchronized(RustInstanceFiles) {
                check(!target.exists() && !File(target.path + ".disabled").exists()) { "同名模组已存在，请先移除旧版。" }
                Files.move(tmp.toPath(),target.toPath(),ATOMIC_MOVE)
                if (!mod.native) RustInstanceFiles.enable(requireNotNull(target.parentFile?.parentFile), target.nameWithoutExtension, true)
            }
        } finally { tmp.delete() }
    }
}
