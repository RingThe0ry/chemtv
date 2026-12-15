package dev.chemtv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class Paper(
    val doi: String,
    val title: String,
    val journal: String,
    val abbrev: String,
    val published: String,
    val authors: List<String>,
    val lab: String,
    val abstract: String,
    val image: String?,
    val imageRemote: String?,
    val imageRss: List<String>,
    val topics: List<String>,
    val score: Int,
    val url: String,
)

private fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else (0 until length()).map { optString(it) }.filter { it.isNotBlank() }

private fun JSONObject.str(key: String): String =
    if (isNull(key)) "" else optString(key, "")

fun parseFeed(json: String): List<Paper> {
    val root = JSONObject(json)
    val arr = root.optJSONArray("papers") ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        val doi = o.str("doi")
        if (doi.isBlank()) return@mapNotNull null
        Paper(
            doi = doi,
            title = o.str("title"),
            journal = o.str("journal"),
            abbrev = o.str("abbrev").ifBlank { o.str("journal") },
            published = o.str("published"),
            authors = o.optJSONArray("authors").strings(),
            lab = o.str("lab"),
            abstract = o.str("abstract"),
            image = o.str("image").ifBlank { null },
            imageRemote = o.str("image_remote").ifBlank { null },
            imageRss = o.optJSONArray("image_rss").strings(),
            topics = o.optJSONArray("topics").strings(),
            score = o.optInt("score", 0),
            url = o.str("url").ifBlank { "https://doi.org/$doi" },
        )
    }
}

/** Downloads feed/feed.json and its graphics from the private GitHub repo; caches on disk. */
class FeedRepository(context: Context) {
    private val dir = File(context.filesDir, "feed").apply { mkdirs() }
    private val feedFile = File(dir, "feed.json")
    private val prefs = context.getSharedPreferences("chemtv", Context.MODE_PRIVATE)

    val lastFetch: Long get() = prefs.getLong("last_fetch", 0L)

    fun cached(): List<Paper> = try {
        if (feedFile.exists()) parseFeed(feedFile.readText()) else emptyList()
    } catch (e: Exception) {
        Diag.log("cached feed unreadable" + " " + e)
        emptyList()
    }

    /** Local file name for a paper's graphic (from the repo, or fetched from the publisher). */
    private fun fileName(p: Paper): String? =
        p.image?.substringAfterLast('/')
            ?: ("r-" + p.doi.lowercase().replace(Regex("[^a-z0-9]+"), "-") + ".img")

    fun imageFile(p: Paper): File? = fileName(p)?.let { File(dir, it) }?.takeIf { it.exists() && it.length() > 0 }

    /** True if we have no graphic yet and haven't tried the browser route in the last 12 h. */
    fun needsGraphic(p: Paper): Boolean =
        imageFile(p) == null && System.currentTimeMillis() - prefs.getLong("try:${p.doi}", 0L) > 2 * 3600_000L

    fun markTried(p: Paper) = prefs.edit().putLong("try:${p.doi}", System.currentTimeMillis()).apply()

    fun saveGraphic(p: Paper, bytes: ByteArray): Boolean {
        val ok = try { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) != null } catch (e: Exception) { false }
        if (!ok) return false
        val name = fileName(p) ?: return false
        val tmp = File(dir, "$name.part")
        tmp.writeBytes(bytes)
        return tmp.renameTo(File(dir, name))
    }

    fun loadBitmap(p: Paper): Bitmap? = imageFile(p)?.let {
        try { BitmapFactory.decodeFile(it.path) } catch (e: Exception) { null }
    }

    /** Returns the fresh list, or null if the download failed (cache is left untouched). */
    suspend fun refresh(): List<Paper>? = withContext(Dispatchers.IO) {
        try {
            val body = get("feed/feed.json") ?: return@withContext null
            val papers = parseFeed(String(body, Charsets.UTF_8))
            val rssImages = HashMap<String, String>()
            val rssDone = HashSet<String>()
            val keep = HashSet<String>()
            keep.add("feed.json")
            for (p in papers) {
                val name = fileName(p) ?: continue
                keep.add(name)
                val f = File(dir, name)
                if (f.exists()) continue
                val bytes = when {
                    p.image != null -> get("feed/${p.image}")
                    p.imageRemote != null -> getRemote(p.imageRemote, p.doi)
                    p.imageRss.isNotEmpty() -> {
                        for (u in p.imageRss) if (rssDone.add(u)) rssImages.putAll(tocImagesFromRss(u))
                        rssImages[p.doi.lowercase()]?.let { getRemote(it, p.doi) }
                    }
                    else -> null
                } ?: continue
                val tmp = File(dir, "$name.part")
                tmp.writeBytes(bytes)
                tmp.renameTo(f)
            }
            dir.listFiles()?.filter { it.name !in keep }?.forEach { it.delete() }
            val tmp = File(dir, "feed.json.part")
            tmp.writeBytes(body)
            tmp.renameTo(feedFile)
            prefs.edit().putLong("last_fetch", System.currentTimeMillis()).apply()
            papers
        } catch (e: Exception) {
            Diag.log("refresh failed" + " " + e)
            null
        }
    }

    private fun get(path: String): ByteArray? {
        val url = URL("https://api.github.com/repos/${BuildConfig.FEED_REPO}/contents/$path?ref=main")
        val c = url.openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.setRequestProperty("Accept", "application/vnd.github.raw")
        c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        c.setRequestProperty("User-Agent", "ChemTV")
        if (BuildConfig.FEED_TOKEN.isNotBlank()) {
            c.setRequestProperty("Authorization", "Bearer ${BuildConfig.FEED_TOKEN}")
        }
        return try {
            if (c.responseCode != 200) {
                Diag.log("GET $path -> HTTP ${c.responseCode}")
                null
            } else c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }

    /** Reads a journal RSS feed (from the home network) and maps DOI -> TOC graphic URL. */
    private fun tocImagesFromRss(url: String): Map<String, String> = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.setRequestProperty("User-Agent", BROWSER_UA)
        c.setRequestProperty("Accept", "application/rss+xml, application/xml;q=0.9, */*;q=0.8")
        val text = try {
            if (c.responseCode == 200) c.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
            else { Diag.log("rss $url -> HTTP ${c.responseCode}"); "" }
        } finally { c.disconnect() }
        val plain = text.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&")
        val doiRe = Regex("""10\.\d{4,9}/[A-Za-z0-9._\-]+""")
        val imgRe = Regex("""<img[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        val out = HashMap<String, String>()
        for (item in plain.split("<item").drop(1)) {
            val doi = doiRe.find(item)?.value?.trimEnd('.')?.lowercase() ?: continue
            var img = imgRe.find(item)?.groupValues?.get(1) ?: continue
            if (img.startsWith("/")) img = "https://pubs.acs.org$img"
            out[doi] = img
        }
        out
    } catch (e: Exception) {
        Diag.log("rss failed $url" + " " + e)
        emptyMap()
    }

    /** Publisher image hosts often block cloud servers but allow home networks. */
    private fun getRemote(url: String, doi: String): ByteArray? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", BROWSER_UA)
        c.setRequestProperty("Accept", "image/avif,image/webp,image/png,image/*;q=0.8")
        c.setRequestProperty("Referer", "https://doi.org/$doi")
        try {
            val type = c.contentType ?: ""
            if (c.responseCode == 200 && type.startsWith("image")) c.inputStream.use { it.readBytes() }
            else { Diag.log("remote image $url -> HTTP ${c.responseCode} $type"); null }
        } finally { c.disconnect() }
    } catch (e: Exception) {
        Diag.log("remote image failed $url" + " " + e)
        null
    }

    companion object {
        const val TAG = "ChemTV"
        const val BROWSER_UA = "Mozilla/5.0 (Linux; Android 11; Smart TV) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0 Safari/537.36"
    }
}
