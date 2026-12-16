package com.azad.pixelplay

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class LyricLine(val timeMs: Long, val text: String)

object LyricsRepository {
    private fun cacheKey(artist: String, title: String) =
        "lyr_" + (artist + "|" + title).lowercase().hashCode().toString()

    fun cached(context: Context, artist: String, title: String): Pair<List<LyricLine>, String?>? {
        val prefs = context.getSharedPreferences("lyrics_cache", Context.MODE_PRIVATE)
        val raw = prefs.getString(cacheKey(artist, title), null) ?: return null
        return try {
            val obj = JSONObject(raw)
            val synced = obj.optString("synced", "")
            val plain = obj.optString("plain", "").ifBlank { null }
            parseLrc(synced) to plain
        } catch (e: Exception) {
            null
        }
    }

    private fun store(context: Context, artist: String, title: String, synced: String?, plain: String?) {
        val obj = JSONObject()
        obj.put("synced", synced ?: "")
        obj.put("plain", plain ?: "")
        context.getSharedPreferences("lyrics_cache", Context.MODE_PRIVATE)
            .edit().putString(cacheKey(artist, title), obj.toString()).apply()
    }

    private fun get(url: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("User-Agent", "PixelPlay/1.0 (Android local player)")
            }
            if (conn.responseCode != 200) null
            else conn.inputStream.bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** Blocking network call - run on IO dispatcher. Returns synced lines + plain fallback. */
    fun fetch(context: Context, artist: String, title: String, durationSec: Long): Pair<List<LyricLine>, String?> {
        cached(context, artist, title)?.let { return it }
        val cleanTitle = title.replace(Regex("\\s*[\\(\\[].*?[\\)\\]]"), "").trim()
        val cleanArtist = artist.replace(Regex("(?i)\\s*(feat\\.?|ft\\.?|featuring).*$"), "").trim()
        var synced: String? = null
        var plain: String? = null

        val exactUrl = "https://lrclib.net/api/get?artist_name=${enc(cleanArtist)}&track_name=${enc(cleanTitle)}" +
            if (durationSec > 0) "&duration=$durationSec" else ""
        get(exactUrl)?.let { body ->
            try {
                val obj = JSONObject(body)
                synced = obj.optString("syncedLyrics", "").ifBlank { null }
                plain = obj.optString("plainLyrics", "").ifBlank { null }
            } catch (e: Exception) { /* fall through to search */ }
        }
        if (synced == null && plain == null) {
            val searchUrl = "https://lrclib.net/api/search?track_name=${enc(cleanTitle)}&artist_name=${enc(cleanArtist)}"
            get(searchUrl)?.let { body ->
                try {
                    val arr = JSONArray(body)
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val s = obj.optString("syncedLyrics", "").ifBlank { null }
                        val p = obj.optString("plainLyrics", "").ifBlank { null }
                        if (s != null) { synced = s; plain = p; break }
                        if (plain == null) plain = p
                    }
                } catch (e: Exception) { /* no lyrics */ }
            }
        }
        if (synced != null || plain != null) store(context, artist, title, synced, plain)
        return parseLrc(synced ?: "") to plain
    }

    fun parseLrc(lrc: String): List<LyricLine> {
        if (lrc.isBlank()) return emptyList()
        val regex = Regex("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?\\](.*)")
        val lines = mutableListOf<LyricLine>()
        for (raw in lrc.lines()) {
            val m = regex.find(raw) ?: continue
            val min = m.groupValues[1].toLong()
            val sec = m.groupValues[2].toLong()
            val frac = m.groupValues[3]
            val ms = when (frac.length) {
                0 -> 0L
                1 -> frac.toLong() * 100
                2 -> frac.toLong() * 10
                else -> frac.take(3).toLong()
            }
            val text = m.groupValues[4].trim()
            if (text.isNotEmpty()) lines.add(LyricLine(min * 60000 + sec * 1000 + ms, text))
        }
        return lines.sortedBy { it.timeMs }
    }
}
