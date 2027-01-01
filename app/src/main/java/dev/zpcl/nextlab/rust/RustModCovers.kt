package dev.zpcl.nextlab

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/** Only the artwork is borrowed. Installation always uses the signed Sunrise entry. */
internal object RustModCovers {
    private val requests = Semaphore(2)
    private val cache = linkedMapOf<Pair<String, String>, String?>()
    private var retryAt = 0L

    private fun normalize(text: String) = text.lowercase().filter { it.isLetterOrDigit() }

    fun match(mod: CatalogProject, hits: List<CatalogProject>): String? {
        val title = normalize(mod.title)
        if (title.isBlank()) return null
        val exact = hits.filter { normalize(it.title) == title }
        val best = exact.singleOrNull() ?: exact.singleOrNull { normalize(it.slug.orEmpty()) == normalize(mod.id) }
        return best?.iconUrl?.takeIf { catalogIconUri(it) != null }
    }

    suspend fun lookup(mod: CatalogProject): String? {
        val title = mod.title.trim()
        if (title.length !in 2..160) return null
        val key = mod.id to title
        synchronized(cache) { if (key in cache) return cache[key] }
        return requests.withPermit {
            synchronized(cache) {
                if (key in cache) return@withPermit cache[key]
                if (System.nanoTime() < retryAt) return@withPermit null
            }
            delay(450)
            val page = try {
                withTimeoutOrNull(6000L) {
                    OnlineCatalog.search(CatalogQuery(CatalogCategory.MOD, CatalogSource.MODRINTH, title))
                }
            } catch (e: OnlineCatalogException) {
                synchronized(cache) {
                    val seconds = e.retryAfterSeconds ?: if (e.httpStatus == 429) 60L else 10L
                    retryAt = System.nanoTime() + seconds.coerceIn(1, 3600) * 1_000_000_000L
                }
                return@withPermit null
            } ?: return@withPermit null
            val url = match(mod, page.projects)
            synchronized(cache) {
                if (cache.size >= 256) cache.remove(cache.keys.first())
                cache[key] = url
            }
            url
        }
    }
}
