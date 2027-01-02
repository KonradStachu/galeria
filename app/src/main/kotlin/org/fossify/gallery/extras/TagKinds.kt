package org.fossify.gallery.extras

import android.content.Context
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.gallery.R
import org.fossify.gallery.extensions.config

/** What a tag is about, which also decides who looks for it: the AI of photos knows words and characters, the AI of comics their plots. */
enum class TagKind(val title: Int, val one: Int, val icon: Int) {
    WORD(R.string.kind_words, R.string.kind_word, R.drawable.ic_kind_word),
    CHARACTER(R.string.library_characters, R.string.kind_character, R.drawable.ic_kind_character),
    COMIC(R.string.library_comics, R.string.library_comics, R.drawable.ic_kind_comic);

    fun color(activity: BaseSimpleActivity) = when (this) {
        WORD -> activity.getProperPrimaryColor()
        CHARACTER -> 0xFF7CC4FF.toInt()
        COMIC -> 0xFFCFA8FF.toInt()
    }
}

/** The owner has the last word. A word of plots known from the start is an ordinary one as soon as it is on a photo. */
class TagKinds(private val characters: Characters, private val comics: Set<String>, private val words: Set<String>, private val onPhotos: Set<String>) {
    fun of(tag: String) = when {
        tag in comics -> TagKind.COMIC
        tag in characters -> TagKind.CHARACTER
        tag in PlotTags.KNOWN && tag !in words && tag !in onPhotos -> TagKind.COMIC
        else -> TagKind.WORD
    }

    /** Tags to be given, sorted only once it is known which of them are new. [fallback] is for those nobody knows. */
    class Fresh(private val tags: Set<String>, private val chosen: Map<String, TagKind>, private val fallback: TagKind) {
        fun save(context: Context) {
            val unsorted = tags.filter { it !in chosen }
            if (fallback != TagKind.WORD && unsorted.isNotEmpty()) {
                val known = Library.read(context).mapTo(HashSet()) { it.tag } + Extras.dao(context).let { it.mainTags() + it.tagCounts().map { tag -> tag.tag } }
                unsorted.filter { it !in known && it !in FILE_TAGS }.forEach { move(context, it, fallback) }
            }
            tags.forEach { tag -> chosen[tag]?.let { move(context, tag, it) } }
        }
    }

    companion object {
        fun of(context: Context): TagKinds {
            val config = context.config
            return TagKinds(Characters.of(context), config.comicTags, config.wordTags, Extras.dao(context).onPhotos(PlotTags.LIBRARY).toHashSet())
        }

        fun move(context: Context, tag: String, kind: TagKind) {
            val config = context.config
            config.comicTags = if (kind == TagKind.COMIC) config.comicTags + tag else config.comicTags - tag
            config.wordTags = if (kind == TagKind.WORD && tag in PlotTags.KNOWN) config.wordTags + tag else config.wordTags - tag
            config.characterTags = if (kind == TagKind.CHARACTER) config.characterTags + tag else config.characterTags - tag
            config.notCharacterTags = if (kind == TagKind.CHARACTER) config.notCharacterTags - tag else config.notCharacterTags + tag
        }

        /** An accepted word of plots stays where it was accepted, whatever gets it later. */
        fun settle(context: Context, tag: String) {
            if (tag in PlotTags.KNOWN) move(context, tag, of(context).of(tag))
        }
    }
}
