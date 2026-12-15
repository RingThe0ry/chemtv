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
        Log.w(TAG, "cached feed unreadable", e)
        emptyList()
    }

    fun imageFile(p: Paper): File? = p.image?.let { File(dir, it.substringAfterLast('/')) }?.takeIf { it.exists() }

    fun loadBitmap(p: Paper): Bitmap? = imageFile(p)?.let {
        try { BitmapFactory.decodeFile(it.path) } catch (e: Exception) { null }
    }

    /** Returns the fresh list, or null if the download failed (cache is left untouched). */
    suspend fun refresh(): List<Paper>? = withContext(Dispatchers.IO) {
        try {
            val body = get("feed/feed.json") ?: return@withContext null
            val papers = parseFeed(String(body, Charsets.UTF_8))
            val wanted = papers.mapNotNull { it.image }.toSet()
            for (rel in wanted) {
                val f = File(dir, rel.substringAfterLast('/'))
                if (!f.exists()) {
                    get("feed/$rel")?.let { bytes ->
                        val tmp = File(dir, f.name + ".part")
                        tmp.writeBytes(bytes)
                        tmp.renameTo(f)
                    }
                }
            }
            val keep = wanted.map { it.substringAfterLast('/') }.toSet() + "feed.json"
            dir.listFiles()?.filter { it.name !in keep }?.forEach { it.delete() }
            val tmp = File(dir, "feed.json.part")
            tmp.writeBytes(body)
            tmp.renameTo(feedFile)
            prefs.edit().putLong("last_fetch", System.currentTimeMillis()).apply()
            papers
        } catch (e: Exception) {
            Log.w(TAG, "refresh failed", e)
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
                Log.w(TAG, "GET $path -> HTTP ${c.responseCode}")
                null
            } else c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }

    companion object { const val TAG = "ChemTV" }
}
