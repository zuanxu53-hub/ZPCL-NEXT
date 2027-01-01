package dev.zpcl.nextlab

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets.UTF_8
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME
import java.time.format.DateTimeParseException
import java.util.Locale
import java.util.concurrent.TimeUnit
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

data class OnlineVersions(val release: String, val snapshot: String, val versions: List<OnlineVersion>)
data class OnlineVersion(val id: String, val kind: VersionKind, val releaseTime: String, val url: String? = null, val sha1: String? = null)
enum class VersionKind { RELEASE, SNAPSHOT, LEGACY, APRIL_FOOLS, OTHER }
enum class CatalogCategory(val label: String, internal val modrinthType: String?, internal val cfClass: Int, internal val cfPath: String) {
    MOD("Mod", "mod", 6, "mc-mods"), MODPACK("整合包", "modpack", 4471, "modpacks"), WORLD("存档", null, 17, "worlds"), RESOURCE_PACK("资源包", "resourcepack", 12, "texture-packs"), SHADER("光影包", "shader", 6552, "shaders")
}
enum class CatalogSource(val label: String, internal val api: String) {
    MODRINTH("Modrinth 官方", "https://api.modrinth.com/v2"), MODRINTH_MIRROR("Modrinth（MCIM 镜像）", "https://mod.mcimirror.top/modrinth/v2"), CURSEFORGE_MIRROR("CurseForge（MCIM 镜像）", "https://mod.mcimirror.top/curseforge/v1")
}
enum class CatalogSort(val label: String, internal val modrinthIndex: String, internal val cfField: Int?) {
    RELEVANCE("相关度", "relevance", null), DOWNLOADS("下载量", "downloads", 6), UPDATED("最近更新", "updated", 3), NEWEST("最新发布", "newest", 11)
}
enum class CatalogLoader(val label: String, internal val modrinthName: String, internal val cfType: Int) {
    FABRIC("Fabric", "fabric", 4), FORGE("Forge", "forge", 1), NEOFORGE("NeoForge", "neoforge", 6), QUILT("Quilt", "quilt", 5)
}
data class CatalogQuery(val category: CatalogCategory, val source: CatalogSource, val keyword: String = "", val gameVersion: String = "", val sort: CatalogSort = CatalogSort.RELEVANCE, val loader: CatalogLoader? = null, val tag: String = "")
data class CatalogPage(val projects: List<CatalogProject>, val total: Int, val nextOffset: Int?, val notice: String? = null, val rustMods: Map<String, RustModFile> = emptyMap())
internal fun mergeCatalogPages(results: List<Result<CatalogPage>>, offset: Int): CatalogPage {
    val pages = results.mapNotNull { it.getOrNull() }; val failure = results.firstNotNullOfOrNull { it.exceptionOrNull() }
    if (pages.isEmpty()) throw (failure as? OnlineCatalogException) ?: OnlineCatalogException(failure?.message ?: "没有获取到结果。")
    val merged = ArrayList<CatalogProject>(); for (i in 0 until pages.maxOf { it.projects.size }) for (p in pages) p.projects.getOrNull(i)?.let(merged::add)
    val next = pages.mapNotNull { it.nextOffset }.maxOrNull()
    return CatalogPage(merged, pages.sumOf { it.total }, next?.takeIf { it > offset }, failure?.let { "部分来源获取失败：${it.message ?: it.javaClass.simpleName}" })
}
data class CatalogProject(val id: String, val title: String, val summary: String, val downloads: Long, val webUrl: String, val source: CatalogSource, val iconUrl: String? = null, val tags: List<String> = emptyList(), val gameVersions: List<String> = emptyList(), val loaders: List<String> = emptyList(), val updatedAt: String? = null, val slug: String? = null)
data class CatalogFile(val name: String, val versions: List<String>, val displayName: String? = null, val loaders: List<String> = emptyList(), val sizeBytes: Long? = null, val publishedAt: String? = null, val requiredDependencies: List<CatalogRequiredDependency> = emptyList(), val url: String? = null, val sha1: String? = null)
sealed interface CatalogRequiredDependency { data class Project(val id: String) : CatalogRequiredDependency; data class ModrinthVersion(val id: String) : CatalogRequiredDependency }
class OnlineCatalogException(message: String, val httpStatus: Int? = null, val retryAfterSeconds: Long? = null, cause: Throwable? = null) : IOException(message, cause)

private const val PAGE_SIZE=20
private const val CF_RESULT_LIMIT=10_000
private const val CF_FILE_LIMIT=50
private const val DEPENDENCIES_PER_GROUP=12
private const val DEPENDENCY_PROJECT_REQUESTS=32
private const val DEPENDENCY_VERSION_REQUESTS=16
private const val REQUEST_TIMEOUT_MS=20_000L
private const val SOCKET_TIMEOUT_MS=10_000

object OnlineCatalog {
    suspend fun versions():OnlineVersions=OnlineCatalogApi.versions(::getCatalogJson)
    suspend fun searchMany(queries:List<Pair<CatalogQuery,Boolean>>,offset:Int=0):CatalogPage {
        if(queries.size==1)return search(queries[0].first,offset,queries[0].second)
        val results=coroutineScope{queries.map{(q,f)->async{try{Result.success(search(q,offset,f))}catch(e:CancellationException){throw e}catch(e:OnlineCatalogException){Result.failure(e)}}}.awaitAll()}
        return mergeCatalogPages(results,offset)
    }
    suspend fun search(query:CatalogQuery,offset:Int=0,fallbackToMirror:Boolean=false):CatalogPage {
        currentCoroutineContext().ensureActive()
        if(fallbackToMirror&&query.source==CatalogSource.MODRINTH){try{val uri=OnlineCatalogApi.searchUri(query,offset);return getCatalogJson(uri){OnlineCatalogApi.page(it,query,offset)}}catch(_:OnlineCatalogException){currentCoroutineContext().ensureActive();val q=query.copy(source=CatalogSource.MODRINTH_MIRROR);val uri=OnlineCatalogApi.searchUri(q,offset);return getCatalogJson(uri){OnlineCatalogApi.page(it,q,offset)}}}
        val uri=OnlineCatalogApi.searchUri(query,offset);return getCatalogJson(uri){OnlineCatalogApi.page(it,query,offset)}
    }
    suspend fun files(project:CatalogProject,query:CatalogQuery):List<CatalogFile>{
        currentCoroutineContext().ensureActive()
        if(project.source==CatalogSource.CURSEFORGE_MIRROR){val uri=OnlineCatalogApi.filesUri(project,query);return getCatalogJson(uri){OnlineCatalogApi.files(it,project.source)}}
        return filesWithFallback(project,query){uri,source->getCatalogJson(uri){OnlineCatalogApi.files(it,source)}}
    }
    internal suspend fun filesWithFallback(project:CatalogProject,query:CatalogQuery,fetch:suspend(URI,CatalogSource)->List<CatalogFile>):List<CatalogFile>{
        val primary=if(project.source==CatalogSource.MODRINTH)CatalogSource.MODRINTH else CatalogSource.MODRINTH_MIRROR
        val fallback=if(primary==CatalogSource.MODRINTH)CatalogSource.MODRINTH_MIRROR else CatalogSource.MODRINTH
        suspend fun from(source:CatalogSource):List<CatalogFile>{val p=project.copy(source=source);val q=query.copy(source=source);return if(source==CatalogSource.CURSEFORGE_MIRROR)fetch(OnlineCatalogApi.filesUri(p,q),source) else fetch(OnlineCatalogApi.modrinthFilesUri(p,q),source)}
        return try{from(primary)}catch(e:CancellationException){throw e}catch(first:OnlineCatalogException){currentCoroutineContext().ensureActive();try{from(fallback)}catch(e:CancellationException){throw e}catch(second:OnlineCatalogException){currentCoroutineContext().ensureActive();throw OnlineCatalogException("文件列表连接失败（${OnlineCatalogApi.sourceHost(primary)}：${first.message}；${OnlineCatalogApi.sourceHost(fallback)}：${second.message}）",cause=second)}}
    }
    internal fun dependencyResolver(project:CatalogProject,scope:CoroutineScope)=CatalogDependencyResolver(project,scope){uri->getCatalogJson(uri){it}}
}

internal class CatalogDependencyResolver(private val parent:CatalogProject,private val scope:CoroutineScope,private val fetch:suspend(URI)->JsonElement){
    private val lock=Mutex();private val requests=Semaphore(3);private val projects=mutableMapOf<String,Deferred<CatalogProject?>>();private val versions=mutableMapOf<String,Deferred<String?>>()
    suspend fun resolve(dependencies:List<CatalogRequiredDependency>):List<CatalogProject> = coroutineScope {
        val ids=dependencies.take(DEPENDENCIES_PER_GROUP).map{d->async{when(d){is CatalogRequiredDependency.Project->d.id;is CatalogRequiredDependency.ModrinthVersion->lookup(versions,d.id,DEPENDENCY_VERSION_REQUESTS){OnlineCatalogApi.dependencyVersionProject(fetch(OnlineCatalogApi.dependencyVersionUri(parent.source,d.id)),d.id)}}}}.awaitAll().filterNotNull().distinct().filterNot{it==parent.id}
        ids.map{id->async{lookup(projects,id,DEPENDENCY_PROJECT_REQUESTS){OnlineCatalogApi.dependencyProject(fetch(OnlineCatalogApi.dependencyProjectUri(parent.source,id)),parent.source,id)}}}.awaitAll().filterNotNull()
    }
    private suspend fun <T> lookup(cache:MutableMap<String,Deferred<T?>>,id:String,limit:Int,fetchValue:suspend()->T):T?{val pending=lock.withLock{cache[id]?:if(cache.size<limit)scope.async(start=CoroutineStart.LAZY){requests.withPermit{try{fetchValue()}catch(_:OnlineCatalogException){null}}}.also{cache[id]=it}else null};return pending?.await()}
}
internal fun catalogFilesForLoader(files:List<CatalogFile>,loader:String?)=if(loader==null)files else files.filter{loader in it.loaders}
internal fun catalogGroupDependencies(files:List<CatalogFile>)=files.asSequence().flatMap{it.requiredDependencies.asSequence()}.distinct().take(DEPENDENCIES_PER_GROUP).toList()

internal object OnlineCatalogApi {
 val mojangManifest=URI.create("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json")
 val bmclManifest=URI.create("https://bmclapi2.bangbang93.com/mc/game/version_manifest_v2.json")
 val fallbackManifest=URI.create("https://launchermeta.mojang.com/mc/game/version_manifest_v2.json")
 private val aprilFools=setOf("26w14a","25w14craftmine","24w14potato","23w13a_or_b","22w13oneblockatatime","20w14infinite","20w14∞","3d shareware v1.34","1.rv-pre1","15w14a","2.0_blue","2.0_red","2.0_purple")
 private val modrinthId=Regex("[A-Za-z0-9]{1,64}");private val categoryTag=Regex("[A-Za-z0-9_-]{1,80}");private val positiveId=Regex("[0-9]{1,10}");private val versionFilter=Regex("[A-Za-z0-9_. ∞-]{1,64}")
 private val modrinthLoaderLabels=CatalogLoader.entries.associate{it.modrinthName to it.label}+mapOf("babric" to "Babric","bta-babric" to "BTA (Babric)","legacy-fabric" to "Legacy Fabric","liteloader" to "LiteLoader","modloader" to "ModLoader","nilloader" to "NilLoader","ornithe" to "Ornithe","rift" to "Rift","java-agent" to "Java Agent")
 private fun isModrinthLoader(s:String)=s.lowercase(Locale.ROOT) in modrinthLoaderLabels
 suspend fun versions(fetch:suspend(URI,(JsonElement)->OnlineVersions)->OnlineVersions):OnlineVersions{currentCoroutineContext().ensureActive();try{return fetch(mojangManifest,::manifest)}catch(primary:OnlineCatalogException){currentCoroutineContext().ensureActive();try{return fetch(fallbackManifest,::manifest)}catch(fallback:OnlineCatalogException){currentCoroutineContext().ensureActive();try{return fetch(bmclManifest,::manifest)}catch(mirror:OnlineCatalogException){currentCoroutineContext().ensureActive();throw if(primary.httpStatus==429&&fallback.httpStatus!=429&&mirror.httpStatus!=429)primary else fallback}}}}
 fun versionKind(id:String,type:String)=when{id.lowercase() in aprilFools->VersionKind.APRIL_FOOLS;type=="release"->VersionKind.RELEASE;type in setOf("snapshot","pending","unobfuscated")->VersionKind.SNAPSHOT;type in setOf("old_alpha","old_beta")->VersionKind.LEGACY;else->VersionKind.OTHER}
 fun manifest(json:JsonElement):OnlineVersions{val root=json.obj();val latest=(root.get("latest")?:invalidJson()).obj();val versions=root.array("versions").map{val r=it.obj();val id=r.requiredText("id");OnlineVersion(id,versionKind(id,r.requiredText("type")),r.requiredText("releaseTime"),r.text("url").ifBlank{null},r.text("sha1").ifBlank{null})};if(versions.isEmpty())invalidJson();return OnlineVersions(latest.requiredText("release"),latest.requiredText("snapshot"),versions)}
 fun searchUri(q:CatalogQuery,offset:Int):URI{val cf=q.source==CatalogSource.CURSEFORGE_MIRROR;if(offset<0||cf&&offset>=CF_RESULT_LIMIT)throw OnlineCatalogException("搜索偏移量超出范围。");val keyword=q.keyword.trim();val version=gameVersion(q);val tag=q.tag.trim();if(keyword.length>256)throw OnlineCatalogException("搜索关键词过长。");return if(cf){if(q.loader!=null&&version.isEmpty())throw OnlineCatalogException("按加载器筛选 CurseForge 项目时，请先选择游戏版本。");val args=mutableListOf("gameId" to "432","classId" to q.category.cfClass.toString(),"index" to offset.toString(),"pageSize" to minOf(PAGE_SIZE,CF_RESULT_LIMIT-offset).toString());if(keyword.isNotEmpty())args.add("searchFilter" to keyword);addCfFilters(args,q.loader,version);q.sort.cfField?.let{args.add("sortField" to it.toString());args.add("sortOrder" to "desc")};if(tag.isNotEmpty())args.add("categoryId" to (cfId(tag)?:throw OnlineCatalogException("CurseForge 标签必须是有效的数字分类编号。")).toString());endpoint(q.source.api+"/mods/search",args)}else{val type=q.category.modrinthType?:throw OnlineCatalogException("Modrinth 不提供地图分类，请切换到 CurseForge。");if(tag.isNotEmpty()&&!categoryTag.matches(tag))throw OnlineCatalogException("Modrinth 标签无效。");val facets=JsonArray();fun facet(v:String){facets.add(jsonStrings(v))};facet("project_type:$type");if(version.isNotEmpty())facet("versions:$version");q.loader?.let{facet("categories:${it.modrinthName}")};if(tag.isNotEmpty())facet("categories:$tag");endpoint(q.source.api+"/search",listOf("query" to keyword,"offset" to offset.toString(),"limit" to PAGE_SIZE.toString(),"index" to q.sort.modrinthIndex,"facets" to facets.toString()))}}
 fun page(json:JsonElement,q:CatalogQuery,offset:Int):CatalogPage{val root=json.obj();val cf=q.source==CatalogSource.CURSEFORGE_MIRROR;val rows=root.array(if(cf)"data" else "hits");val paging=if(cf)(root.get("pagination")?:invalidJson()).obj() else root;val total=paging.count(if(cf)"totalCount" else "total_hits")?:invalidJson();paging.get(if(cf)"index" else "offset")?.let{if(it.nonnegativeLong()!=offset.toLong())invalidJson()};val cap=if(cf)minOf(PAGE_SIZE,CF_RESULT_LIMIT-offset)else PAGE_SIZE;if(rows.size()>cap)invalidJson();val projects=rows.map{val r=it.obj();if(cf){val id=r.count("id")?.takeIf{it>0}?:invalidJson();val base="https://www.curseforge.com/minecraft/${q.category.cfPath}";val slug=r.text("slug").takeIf(categoryTag::matches);val link=r.get("links")?.objectOrNull()?.text("websiteUrl");val logo=r.get("logo").objectOrNull();val ix=r.objects("latestFilesIndexes");CatalogProject(id.toString(),r.requiredText("name"),r.text("summary"),r.get("downloadCount")?.nonnegativeLong()?:0,cfWebsite(link,q.category.cfPath)?:if(slug==null)base else "$base/$slug",q.source,(logo?.text("thumbnailUrl")?.let(::catalogIconUri)?:logo?.text("url")?.let(::catalogIconUri))?.toString(),catalogLabels(r.objects("categories").filterNot{it.get("isClass")==JsonPrimitive(true)}.map{it.text("name")}),catalogLabels(ix.map{it.text("gameVersion")}),ix.mapNotNull{x->CatalogLoader.entries.firstOrNull{it.cfType==x.count("modLoader")}?.label?:when(x.count("modLoader")){2->"Cauldron";3->"LiteLoader";else->null}}.distinct(),r.date("dateModified"),slug)}else{val id=r.requiredText("project_id");if(!modrinthId.matches(id))invalidJson();val slug=r.text("slug").takeIf(categoryTag::matches);val cats=r.optionalLabels("categories");val display=r.optionalLabels("display_categories");val loaders=(cats+display+r.optionalLabels("loaders")).mapNotNull{modrinthLoaderLabels[it.lowercase(Locale.ROOT)]}.distinct();CatalogProject(id,r.requiredText("title"),r.text("description"),r.get("downloads")?.nonnegativeLong()?:0,"https://modrinth.com/project/$id",q.source,catalogIconUri(r.text("icon_url"))?.toString(),display.filterNot(::isModrinthLoader).ifEmpty{cats.filterNot(::isModrinthLoader)},r.optionalLabels("versions"),loaders,r.date("date_modified"),slug)}};val next=offset.toLong()+rows.size();val end=if(cf)minOf(total,CF_RESULT_LIMIT)else total;return CatalogPage(projects,total,if(rows.size()>0&&next<end)next.toInt()else null)}
 fun filesUri(project:CatalogProject,q:CatalogQuery):URI{val version=gameVersion(q);return if(project.source==CatalogSource.CURSEFORGE_MIRROR){val id=cfId(project.id)?:throw OnlineCatalogException("项目编号无效。");val args=mutableListOf("index" to "0","pageSize" to CF_FILE_LIMIT.toString());addCfFilters(args,q.loader,version);endpoint("${project.source.api}/mods/$id/files",args)}else modrinthFilesUri(project,q)}
 fun modrinthFilesUri(project:CatalogProject,q:CatalogQuery):URI{if(!modrinthId.matches(project.id))throw OnlineCatalogException("项目编号无效。");val args=mutableListOf("include_changelog" to "false");val version=gameVersion(q);if(version.isNotEmpty())args.add("game_versions" to jsonStrings(version).toString());q.loader?.let{args.add("loaders" to jsonStrings(it.modrinthName).toString())};return endpoint("${project.source.api}/project/${project.id}/version",args)}
 fun sourceHost(source:CatalogSource)=URI(source.api).host
 fun dependencyProjectUri(source:CatalogSource,id:String):URI=if(source==CatalogSource.CURSEFORGE_MIRROR){val n=cfId(id)?:throw OnlineCatalogException("前置项目编号无效。");URI.create("${source.api}/mods/$n")}else{if(!modrinthId.matches(id))throw OnlineCatalogException("前置项目编号无效。");URI.create("${source.api}/project/$id")}
 fun dependencyVersionUri(source:CatalogSource,id:String):URI{if(source==CatalogSource.CURSEFORGE_MIRROR||!modrinthId.matches(id))throw OnlineCatalogException("前置版本编号无效。");return URI.create("${source.api}/version/$id")}
 fun dependencyVersionProject(json:JsonElement,expectedId:String)=json.obj().let{if(it.text("id")!=expectedId)invalidJson();it.text("project_id").takeIf(modrinthId::matches)?:invalidJson()}
 fun dependencyProject(json:JsonElement,source:CatalogSource,expectedId:String):CatalogProject{val root=json.obj();if(source==CatalogSource.CURSEFORGE_MIRROR){val row=(root.get("data")?:invalidJson()).obj();if(row.count("id")?.toString()!=expectedId)invalidJson();val logo=row.get("logo").objectOrNull();val slug=row.text("slug").takeIf(categoryTag::matches);val cat=CatalogCategory.entries.firstOrNull{it.cfClass==row.count("classId")};val web=cat?.let{cfWebsite(row.get("links").objectOrNull()?.text("websiteUrl"),it.cfPath)};val ix=row.objects("latestFilesIndexes");return CatalogProject(expectedId,row.requiredText("name"),row.text("summary"),row.get("downloadCount")?.nonnegativeLong()?:0,web.orEmpty(),source,(logo?.text("thumbnailUrl")?.let(::catalogIconUri)?:logo?.text("url")?.let(::catalogIconUri))?.toString(),catalogLabels(row.objects("categories").map{it.text("name")}),catalogLabels(ix.map{it.text("gameVersion")}),ix.mapNotNull{x->CatalogLoader.entries.firstOrNull{it.cfType==x.count("modLoader")}?.label}.distinct(),row.date("dateModified"),slug)};if(root.text("id")!=expectedId)invalidJson();return CatalogProject(expectedId,root.requiredText("title"),root.text("description"),root.get("downloads")?.nonnegativeLong()?:0,"https://modrinth.com/project/$expectedId",source,catalogIconUri(root.text("icon_url"))?.toString(),root.optionalLabels("categories").filterNot(::isModrinthLoader),root.optionalLabels("game_versions"),root.optionalLabels("loaders"),root.date("updated"),root.text("slug").takeIf(categoryTag::matches))}
 fun files(json:JsonElement,source:CatalogSource):List<CatalogFile> = if(source==CatalogSource.CURSEFORGE_MIRROR){val rows=json.obj().array("data");if(rows.size()>CF_FILE_LIMIT)invalidJson();rows.map{val f=it.obj();val labels=f.array("gameVersions").texts();CatalogFile(f.requiredText("fileName"),labels.filterNot(::isModrinthLoader),f.displayFileName("displayName"),displayLoaders(labels),f.get("fileLength")?.nonnegativeLong(),f.date("fileDate"),f.objects("dependencies").filter{it.count("relationType")==3}.mapNotNull{it.count("modId")?.takeIf{x->x>0}}.distinct().take(DEPENDENCIES_PER_GROUP).map{CatalogRequiredDependency.Project(it.toString())},catalogFileUrl(f.text("downloadUrl"))?:f.count("id")?.let{id->catalogFileUrl("https://edge.forgecdn.net/files/${id/1000}/${id%1000}/"+URLEncoder.encode(f.requiredText("fileName"),"UTF-8").replace("+","%20"))},f.objects("hashes").firstOrNull{it.count("algo")==1}?.text("value")?.lowercase(Locale.ROOT)?.takeIf(sha1Hex::matches))}}else{if(!json.isJsonArray)invalidJson();json.asJsonArray.flatMap{v->val r=v.obj();val gv=r.array("game_versions").texts();val loaders=displayLoaders(r.optionalLabels("loaders"));val date=r.date("date_published");val name=r.displayFileName("name");val deps=r.objects("dependencies").filter{it.text("dependency_type")=="required"}.mapNotNull{d->val p=d.text("project_id").takeIf(modrinthId::matches);val id=d.text("version_id").takeIf(modrinthId::matches);when{p!=null->CatalogRequiredDependency.Project(p);id!=null->CatalogRequiredDependency.ModrinthVersion(id);else->null}}.distinct().take(DEPENDENCIES_PER_GROUP);r.array("files").map{f0->val f=f0.obj();val h=f.get("hashes").objectOrNull();CatalogFile(f.requiredText("filename"),gv,name,loaders,f.get("size")?.nonnegativeLong(),date,deps,catalogFileUrl(f.text("url")),h?.text("sha1")?.lowercase(Locale.ROOT)?.takeIf(sha1Hex::matches))}}}
 private val sha1Hex=Regex("[0-9a-f]{40}")
 private fun catalogFileUrl(raw:String):String?{val s=DownloadMirror.encodeSpaces(raw.trim());val u=runCatching{URI(s)}.getOrNull()?:return null;return s.takeIf{u.scheme=="https"&&!u.host.isNullOrEmpty()&&u.userInfo==null}}
 private fun displayLoaders(labels:List<String>)=labels.mapNotNull{modrinthLoaderLabels[it.lowercase(Locale.ROOT)]}.distinct()
 private fun JsonObject.displayFileName(field:String)=text(field).trim().takeIf{it.length in 1..200&&it.none(Char::isISOControl)}
 private fun cfId(value:String)=value.takeIf(positiveId::matches)?.toIntOrNull()?.takeIf{it>0}
 private fun gameVersion(q:CatalogQuery)=q.gameVersion.trim().also{if(it.isNotEmpty()&&!versionFilter.matches(it))throw OnlineCatalogException("游戏版本筛选值无效。")}
 private fun addCfFilters(args:MutableList<Pair<String,String>>,loader:CatalogLoader?,version:String){if(version.isNotEmpty())args.add("gameVersion" to version);loader?.let{args.add("modLoaderType" to it.cfType.toString())}}
 private fun cfWebsite(value:String?,expected:String):String?{if(value.isNullOrBlank())return null;val u=runCatching{URI(value)}.getOrNull()?:return null;val p="/minecraft/$expected/";return value.takeIf{u.scheme=="https"&&u.host in setOf("www.curseforge.com","curseforge.com")&&u.port==-1&&u.rawUserInfo==null&&u.rawQuery==null&&u.rawFragment==null&&u.rawPath?.startsWith(p)==true&&categoryTag.matches(u.rawPath.removePrefix(p).removeSuffix("/"))}}
 private fun jsonStrings(v:String)=JsonArray().apply{add(v)}
 private fun endpoint(base:String,args:List<Pair<String,String>>):URI=URI.create(if(args.isEmpty())base else args.joinToString("&","$base?"){(k,v)->"$k=${encode(v)}"})
 private fun encode(v:String)=URLEncoder.encode(v,"UTF-8").replace("+","%20").replace("*","%2A").replace("%7E","~")
}

private const val CATALOG_JSON_LIMIT=32L*1024*1024
private val catalogDohClient by lazy{OkHttpClient.Builder().protocols(listOf(Protocol.HTTP_1_1)).connectTimeout(5,TimeUnit.SECONDS).readTimeout(5,TimeUnit.SECONDS).build()}
private val catalogDns=object:Dns{
 private val providers=listOf("https://1.1.1.1/dns-query?name=%s&type=A" to "application/dns-json","https://8.8.8.8/resolve?name=%s&type=A" to "application/dns-json","https://223.5.5.5/resolve?name=%s&type=A" to "application/dns-json")
 private val cache=java.util.concurrent.ConcurrentHashMap<String,Pair<List<InetAddress>,Long>>()
 override fun lookup(hostname:String):List<InetAddress>{try{return Dns.SYSTEM.lookup(hostname)}catch(_:Exception){};cache[hostname]?.let{(a,t)->if(System.currentTimeMillis()-t<600000)return a else cache.remove(hostname)};var last:Exception?=null;for((template,accept)in providers){try{val req=Request.Builder().url(template.format(URLEncoder.encode(hostname,"UTF-8"))).header("Accept",accept).build();catalogDohClient.newCall(req).execute().use{r->if(!r.isSuccessful)throw IOException("DoH HTTP ${r.code}");val root=JSONObject(r.body?.string()?:throw IOException("DoH 响应为空"));if(root.optInt("Status",-1)!=0)throw IOException("DoH DNS status");val a=root.optJSONArray("Answer")?:continue;val ips=(0 until a.length()).mapNotNull{i->val row=a.optJSONObject(i)?:return@mapNotNull null;if(row.optInt("type") !in 1..28)null else runCatching{InetAddress.getByName(row.optString("data"))}.getOrNull()}.distinctBy{it.hostAddress};if(ips.isNotEmpty()){cache[hostname]=ips to System.currentTimeMillis();return ips}}}catch(e:Exception){last=e}};throw UnknownHostException("无法解析 $hostname（系统 DNS 与 DoH 均失败）").apply{last?.let(::initCause)}}
}
private val catalogHttpClient by lazy{OkHttpClient.Builder().dns(catalogDns).protocols(listOf(Protocol.HTTP_1_1)).connectTimeout(SOCKET_TIMEOUT_MS.toLong(),TimeUnit.MILLISECONDS).readTimeout(SOCKET_TIMEOUT_MS.toLong(),TimeUnit.MILLISECONDS).callTimeout(REQUEST_TIMEOUT_MS,TimeUnit.MILLISECONDS).retryOnConnectionFailure(true).build()}
private suspend fun <T:Any> getCatalogJson(uri:URI,decode:(JsonElement)->T):T=withTimeoutOrNull(REQUEST_TIMEOUT_MS){suspendCancellableCoroutine{c->val call=try{createCatalogCall(uri)}catch(e:Exception){c.resumeWith(Result.failure(e));return@suspendCancellableCoroutine};c.invokeOnCancellation{call.cancel()};call.enqueue(object:okhttp3.Callback{override fun onFailure(call:okhttp3.Call,e:IOException){if(!c.isActive)return;val msg=when(e){is SocketTimeoutException->"${uri.host} 连接超时，请检查网络后重试。";is UnknownHostException->"${uri.host} DNS 解析失败：${e.message?.take(140)?:"未知原因"}";else->"${uri.host} 连接失败：${e.message?.take(160)?:e.javaClass.simpleName}"};c.resumeWith(Result.failure(OnlineCatalogException(msg,cause=e)))};override fun onResponse(call:okhttp3.Call,response:okhttp3.Response){try{response.use{if(!c.isActive)return;if(it.code!=200)throw catalogHttpError(it.code,it.header("Retry-After"));val body=it.body?:throw OnlineCatalogException("${uri.host} 返回空响应。");if(body.contentLength()>CATALOG_JSON_LIMIT)throw responseTooLarge();val data=body.byteStream().use{input->decode(CatalogJson.read(input,true))};if(c.isActive)c.resumeWith(Result.success(data))}}catch(e:Exception){if(c.isActive)c.resumeWith(Result.failure(if(e is OnlineCatalogException)e else OnlineCatalogException("${uri.host} 响应读取失败：${e.message?.take(140)?:e.javaClass.simpleName}",cause=e)))}}})}}?:throw catalogTimeout()
private val catalogHosts=setOf("piston-meta.mojang.com","launchermeta.mojang.com","bmclapi2.bangbang93.com","api.modrinth.com","mod.mcimirror.top")
private fun createCatalogCall(uri:URI):okhttp3.Call{if(uri.scheme!="https"||uri.host !in catalogHosts||uri.port!=-1||uri.rawUserInfo!=null||uri.rawFragment!=null)throw OnlineCatalogException("在线目录请求地址无效。");return catalogHttpClient.newCall(Request.Builder().url(uri.toURL()).get().header("Accept","application/json").header("Accept-Encoding","identity").header("User-Agent","ZPCL-Next-Lab/0.19").build())}
internal fun catalogHttpError(status:Int,retryAfter:String?)=when(status){429->OnlineCatalogException("请求过于频繁，请稍后重试。",status,retryAfterSeconds(retryAfter));401,403->OnlineCatalogException("在线目录拒绝访问（HTTP $status）。",status);404->OnlineCatalogException("在线目录中未找到请求的内容（HTTP 404）。",status);in 300..399->OnlineCatalogException("在线目录返回了重定向，请换用其他来源。",status);in 500..599->OnlineCatalogException("在线目录服务暂不可用（HTTP $status）。",status);in 100..599->OnlineCatalogException("在线目录请求失败（HTTP $status）。",status);else->OnlineCatalogException("在线目录返回了无效的响应状态。")}
private fun retryAfterSeconds(raw:String?):Long?{val v=raw?.trim()?.takeIf{it.length in 1..64}?:return null;if(v.all{it in '0'..'9'})return v.toLongOrNull();return try{(ZonedDateTime.parse(v,RFC_1123_DATE_TIME).toEpochSecond()-System.currentTimeMillis()/1000).coerceAtLeast(0)}catch(_:DateTimeParseException){null}}
internal object CatalogJson{
 const val MAX_BYTES=CATALOG_JSON_LIMIT;private const val MAX_DEPTH=32
 fun read(input:InputStream,skipChangelog:Boolean=false):JsonElement{val bounded=object:FilterInputStream(input){private var remaining=MAX_BYTES;override fun read():Int{checkInterrupted();return super.read().also{if(it!=-1&&--remaining<0)throw responseTooLarge()}};override fun read(b:ByteArray,o:Int,l:Int):Int{checkInterrupted();return super.read(b,o,minOf(l.toLong(),remaining+1).toInt()).also{if(it>0)remaining-=it.toLong();if(remaining<0)throw responseTooLarge()}}};val reader=JsonReader(InputStreamReader(bounded,UTF_8.newDecoder())).apply{strictness=Strictness.STRICT};fun skip(depth:Int){if(depth>64)throw responseTooLarge();when(reader.peek()){JsonToken.BEGIN_OBJECT->{reader.beginObject();while(reader.hasNext()){reader.nextName();skip(depth+1)};reader.endObject()};JsonToken.BEGIN_ARRAY->{reader.beginArray();while(reader.hasNext())skip(depth+1);reader.endArray()};JsonToken.STRING->reader.nextString();JsonToken.NUMBER->reader.nextString();JsonToken.BOOLEAN->reader.nextBoolean();JsonToken.NULL->reader.nextNull();else->invalidJson()}};fun value(depth:Int):JsonElement{checkInterrupted();if(depth>MAX_DEPTH)throw responseTooLarge();return when(reader.peek()){JsonToken.BEGIN_OBJECT->JsonObject().apply{reader.beginObject();while(reader.hasNext()){val n=reader.nextName();if(has(n))invalidJson();if(skipChangelog&&n=="changelog")skip(depth+1)else add(n,value(depth+1))};reader.endObject()};JsonToken.BEGIN_ARRAY->JsonArray().apply{reader.beginArray();while(reader.hasNext())add(value(depth+1));reader.endArray()};JsonToken.STRING->JsonPrimitive(reader.nextString());JsonToken.NUMBER->{val raw=reader.nextString();if(raw.length>64)invalidJson();JsonPrimitive(raw.toBigDecimalOrNull()?:invalidJson())};JsonToken.BOOLEAN->JsonPrimitive(reader.nextBoolean());JsonToken.NULL->{reader.nextNull();JsonNull.INSTANCE};else->invalidJson()}};return try{value(0).also{if(reader.peek()!=JsonToken.END_DOCUMENT)invalidJson()}}catch(_:com.google.gson.stream.MalformedJsonException){invalidJson()}catch(_:java.io.EOFException){invalidJson()}catch(_:java.nio.charset.CharacterCodingException){invalidJson()}}
}
private fun checkInterrupted(){if(Thread.currentThread().isInterrupted)throw InterruptedException()}
private fun invalidJson():Nothing=throw OnlineCatalogException("在线目录响应格式无效。")
private fun responseTooLarge()=OnlineCatalogException("在线目录响应超过 32 MiB 限制。")
private fun catalogTimeout()=OnlineCatalogException("在线目录请求超时，请稍后重试。")
private fun JsonElement.obj()=if(isJsonObject)asJsonObject else invalidJson()
private fun JsonObject.array(n:String)=get(n)?.takeIf{it.isJsonArray}?.asJsonArray?:invalidJson()
private fun JsonElement.text():String?=if(isJsonPrimitive&&asJsonPrimitive.isString)asString else null
private fun JsonObject.text(n:String)=get(n)?.text().orEmpty()
private fun JsonObject.requiredText(n:String)=text(n).takeIf{it.isNotBlank()}?:invalidJson()
private fun JsonArray.texts()=map{it.text()?:invalidJson()}.distinct()
private fun JsonElement?.objectOrNull()=this?.takeIf{it.isJsonObject}?.asJsonObject
private fun JsonObject.objects(n:String)=optionalArray(n)?.mapNotNull{it.objectOrNull()}.orEmpty()
private fun JsonObject.optionalArray(n:String)=get(n)?.takeIf{it.isJsonArray}?.asJsonArray
private fun JsonObject.optionalLabels(n:String)=catalogLabels(optionalArray(n)?.mapNotNull{it.text()}.orEmpty())
private fun catalogLabels(labels:List<String>)=labels.asSequence().map(String::trim).filter{it.length in 1..80&&it.none(Char::isISOControl)}.distinct().take(256).toList()
private fun JsonObject.date(n:String):String?{val v=text(n).takeIf{it.length in 1..48}?:return null;return try{OffsetDateTime.parse(v);v}catch(_:DateTimeParseException){null}}
private fun JsonElement.nonnegativeLong():Long?{if(!isJsonPrimitive||!asJsonPrimitive.isNumber)return null;return try{asBigDecimal.longValueExact().takeIf{it>=0}}catch(_:ArithmeticException){null}}
private fun JsonObject.count(n:String)=get(n)?.nonnegativeLong()?.takeIf{it<=Int.MAX_VALUE}?.toInt()
internal fun catalogIconUri(value:String):URI?{if(value.length !in 1..1024)return null;val u=try{URI(value)}catch(_:URISyntaxException){return null};return u.takeIf{it.scheme=="https"&&it.host in setOf("cdn.modrinth.com","cdn-raw.modrinth.com","media.forgecdn.net","mediafilez.forgecdn.net","edge.forgecdn.net","mod.mcimirror.top")&&it.rawAuthority==it.host&&it.port==-1&&it.rawUserInfo==null&&it.rawQuery==null&&it.rawFragment==null&&(it.rawPath?.length?:0)>1}}
