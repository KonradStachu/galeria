package org.fossify.gallery.extras

import android.content.Context
import java.io.File

/** Names the model proposes for comics, from what is printed on the cover or what happens in them. */
object ComicNames {
    const val PROPOSED = 0
    const val USED = 1
    const val REFUSED = 2

    private const val LONGEST = 60

    fun questionAbout(plot: String) = "This is the cover of a comic. The comic tells this story:\n$plot\n\n" +
        "If a title is printed on the cover, write that title. If there is none, make up a short title of 2 to 5 words that fits this story. Answer with the title only."

    /** A name for a folder out of an [answer], which can also explain itself or come in quotes. Null when there is none in it. */
    fun clean(answer: String): String? {
        if (PlotTags.isRefusal(answer)) return null
        val lines = answer.lines().map { it.trim() }.filter { it.isNotEmpty() }
        // after an explanation the title comes last, in bold
        val line = lines.singleOrNull() ?: Regex("\\*\\*(.+?)\\*\\*").findAll(answer).lastOrNull()?.groupValues?.get(1) ?: lines.firstOrNull()?.takeIf { it.length <= LONGEST } ?: return null
        val name = line.replace("*", "").replace(Regex("^(?i)title:\\s*"), "").replace(Regex("\\s*:\\s*"), " - ").replace(Regex("[\\\\/?\"<>|\\p{Cntrl}“”„]"), " ")
            .replace(Regex("\\s+"), " ").trim(' ', '.', '-', '#', '\'')
        return name.takeIf { it.length in 2..LONGEST && it.any(Char::isLetterOrDigit) }
    }

    class Proposal(val path: String, val cover: String, val key: String, val name: String)

    /** Those nobody has decided about, for comics that are here. */
    fun proposals(context: Context): List<Proposal> {
        val names = Extras.dao(context).comicNames().filter { it.state == PROPOSED }.associateBy { it.ckey }
        if (names.isEmpty()) return emptyList()
        val comics = Extras.comics(context)
        val keys = Extras.index(context, comics.map { it.path })
        return comics.mapNotNull { comic -> names[keys[comic.path]]?.let { Proposal(comic.path, comic.pages.first().path, it.ckey, it.name) } }
            .filter { !it.name.equals(File(it.path).name, true) }
    }

    /** Returns the new path, or null when the folder could not be renamed. */
    fun use(context: Context, path: String, key: String, name: String): String? {
        val new = ComicMove.rename(context, path, name) ?: return null
        Extras.dao(context).putComicName(ComicName(key, name, USED))
        return new
    }
}
