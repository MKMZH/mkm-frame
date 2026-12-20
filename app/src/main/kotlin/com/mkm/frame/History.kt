package com.mkm.frame

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class HistoryItem(
    val time: Long, val link: String, val postId: String, val verdict: String, val encodedType: String,
    val width: Int, val height: Int, val fps: Double, val mbps: Double, val settings: String, val source: String,
    val details: String,
)

/** Saved verification results, newest first, kept in the app's private storage. */
class History(ctx: Context) {
    private val file = File(ctx.filesDir, "history.json")

    fun load(): List<HistoryItem> = runCatching {
        val a = JSONArray(file.readText())
        List(a.length()) { i ->
            val o = a.getJSONObject(i)
            HistoryItem(o.getLong("time"), o.getString("link"), o.optString("postId"), o.getString("verdict"), o.optString("encodedType"),
                o.optInt("width"), o.optInt("height"), o.optDouble("fps"), o.optDouble("mbps"), o.optString("settings"), o.optString("source"),
                o.optString("details"))
        }
    }.getOrDefault(emptyList())

    fun save(items: List<HistoryItem>) {
        val a = JSONArray()
        items.take(200).forEach { h ->
            a.put(JSONObject().put("time", h.time).put("link", h.link).put("postId", h.postId).put("verdict", h.verdict)
                .put("encodedType", h.encodedType).put("width", h.width).put("height", h.height).put("fps", h.fps).put("mbps", h.mbps)
                .put("settings", h.settings).put("source", h.source).put("details", h.details))
        }
        file.writeText(a.toString())
    }
}
