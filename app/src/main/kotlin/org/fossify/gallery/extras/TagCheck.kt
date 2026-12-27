package org.fossify.gallery.extras

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Tags that the agent finds [wrong] or [missing] on one photo or comic. */
class TagDoubt(val path: String, val wrong: List<String>, val missing: List<String>)

/** The result of checking [seen] photos, kept until the next check. */
class TagCheck(val doubts: List<TagDoubt>, val seen: Int) {
    companion object {
        private fun file(context: Context) = File(context.filesDir, "agent_tag_check.json")

        fun save(context: Context, check: TagCheck) {
            val rows = JSONArray()
            check.doubts.forEach { rows.put(JSONObject().put("path", it.path).put("wrong", JSONArray(it.wrong)).put("missing", JSONArray(it.missing))) }
            file(context).writeText(JSONObject().put("seen", check.seen).put("rows", rows).toString())
        }

        /** Without what has been settled since. */
        /** The doubts stay with a photo in its new folder. [last] would leave it out, its old path is gone. */
        fun moved(context: Context, old: String, new: String) {
            val saved = file(context).takeIf { it.exists() }?.let { JSONObject(it.readText()) } ?: return
            val rows = saved.getJSONArray("rows")
            (0 until rows.length()).map(rows::getJSONObject).filter { it.getString("path") == old }.forEach { it.put("path", new) }
            file(context).writeText(saved.toString())
        }

        fun last(context: Context): TagCheck {
            val json = file(context).takeIf { it.exists() }?.let { JSONObject(it.readText()) } ?: return TagCheck(emptyList(), 0)
            fun names(list: JSONArray) = (0 until list.length()).map(list::getString)
            val rows = json.getJSONArray("rows").let { list -> (0 until list.length()).map(list::getJSONObject) }
                .map { TagDoubt(it.getString("path"), names(it.getJSONArray("wrong")), names(it.getJSONArray("missing"))) }.filter { File(it.path).exists() }
            val dao = Extras.dao(context)
            val keys = Extras.index(context, rows.map { it.path })
            val tags = Extras.tagsOf(context, rows.map { it.path })
            val settled = dao.confirmed().mapTo(HashSet()) { it.ckey to it.tag }
            val refused = dao.rejected().mapTo(HashSet()) { it.ckey to it.tag }
            val left = rows.mapNotNull { row ->
                val key = keys[row.path] ?: return@mapNotNull null
                val here = tags[row.path].orEmpty().mapTo(HashSet()) { it.tag }
                TagDoubt(row.path, row.wrong.filter { it in here && (key to it) !in settled }, row.missing.filter { it !in here && (key to it) !in refused })
                    .takeIf { it.wrong.isNotEmpty() || it.missing.isNotEmpty() }
            }
            return TagCheck(left, json.getInt("seen"))
        }

        /** The rest of a photo is fine as it is: its tags are right and those not taken do not belong there. Never asked again. */
        fun settle(context: Context, path: String, right: List<String>, notNeeded: List<String>) {
            val key = Extras.index(context, listOf(path))[path] ?: return
            // a guess of the agent that was looked at becomes an own tag
            val guessed = Extras.tagsOf(context, listOf(path)).values.flatten().filter { it.source == TAG_FROM_AGENT && it.tag in right }.map { it.tag }
            if (guessed.isNotEmpty()) Extras.changeTags(context, listOf(path), guessed.toSet(), emptySet())
            val dao = Extras.dao(context)
            dao.confirm(right.map { ConfirmedTag(key, it) })
            dao.reject(notNeeded.map { RejectedTag(key, it) })
        }
    }
}
