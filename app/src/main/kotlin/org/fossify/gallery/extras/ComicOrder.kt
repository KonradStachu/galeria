package org.fossify.gallery.extras

import android.content.Context
import org.fossify.commons.helpers.AlphanumericComparator
import java.io.File
import kotlin.math.abs

/** In what order the pages of a comic go. Chosen for each comic, by names unless two chapters got mixed up. */
object ComicOrder {
    const val AUTO = 0
    const val NAMES = 1
    const val OLDEST = 2
    const val NEWEST = 3

    // kept where other folders have their shuffled order. No file can be called like this
    private const val MARK = "/order:"
    private const val SMALLEST_CHAPTER = 3

    fun of(context: Context, folder: String): Int =
        Extras.dao(context).photoOrder(folder).firstOrNull { it.name.startsWith(MARK) }?.name?.removePrefix(MARK)?.toIntOrNull() ?: AUTO

    fun set(context: Context, folder: String, order: Int) =
        if (order == AUTO) Extras.dao(context).clearPhotoOrder(folder) else Extras.dao(context).savePhotoOrder(folder, listOf(MARK + order))

    fun pages(context: Context, folder: String): List<File> = sort(Extras.pagesOf(File(folder)), of(context, folder)) { it }

    fun <T> sort(items: List<T>, order: Int, fileOf: (T) -> File): List<T> {
        val pages = items.map { Page(it, fileOf(it).name, fileOf(it).lastModified()) }.sortedWith(byName())
        return when (order) {
            OLDEST -> pages.sortedBy { it.time }
            NEWEST -> pages.sortedByDescending { it.time }
            NAMES -> pages
            else -> chapterByChapter(pages)
        }.map { it.item }
    }

    class Page<T>(val item: T, name: String, val time: Long) {
        val name = name.lowercase()
        private val base = this.name.substringBeforeLast('.')
        val numbers = Regex("\\d+").findAll(base).map { it.value.takeLast(18).toLong() }.toList()
        val pattern = base.replace(Regex("\\d+"), "#")
        var number = numbers.lastOrNull() ?: -1L
    }

    private fun <T> byName(): Comparator<Page<T>> {
        val names = AlphanumericComparator()
        return Comparator { a, b -> names.compare(a.name, b.name) }
    }

    private class Chapter<T>(val pattern: String, val pages: MutableList<Page<T>>) {
        val numbers = pages.mapTo(HashSet()) { it.number }
        val time = pages.map { it.time }.sorted()[pages.size / 2]
    }

    /**
     * Two chapters in one folder often have the same page numbers: "1.jpg" and "1 (1).jpg". By names their pages would alternate, so
     * then the chapter saved first goes first as a whole. [pages] come sorted by name, and stay so in every other case.
     */
    private fun <T> chapterByChapter(pages: List<Page<T>>): List<Page<T>> {
        val groups = pages.filter { it.numbers.isNotEmpty() }.groupBy { it.pattern }.values.flatMap { same ->
            // the number that changes the most is that of the page, the others tell the chapter
            val at = same[0].numbers.indices.maxBy { i -> same.distinctBy { it.numbers[i] }.size }
            same.forEach { it.number = it.numbers[at] }
            same.groupBy { page -> page.numbers.filterIndexed { i, _ -> i != at } }.values
        }.filter { it.size >= SMALLEST_CHAPTER }.sortedByDescending { it.size }

        val chapters = ArrayList<Chapter<T>>()
        groups.forEach { group ->
            val chapter = Chapter(group[0].pattern, group.toMutableList())
            // files of one chapter may be named in two ways too, but their numbers do not repeat
            if (chapters.isEmpty() || chapters.any { other -> chapter.numbers.count(other.numbers::contains) * 2 >= chapter.numbers.size }) chapters.add(chapter)
        }
        if (chapters.size < 2) return pages
        val owner = HashMap<Page<T>, Int>()
        chapters.forEachIndexed { i, chapter -> chapter.pages.forEach { owner[it] = i } }
        val inTurn = pages.mapNotNull(owner::get)
        if (inTurn.zipWithNext().count { (a, b) -> a != b } < chapters.size) return pages

        pages.filter { it !in owner }.forEach { page -> chapters.minBy { abs(it.time - page.time) }.pages.add(page) }
        return chapters.sortedWith(compareBy({ it.time }, { it.pattern.length })).flatMap { it.pages.sortedWith(compareBy<Page<T>> { page -> page.number }.then(byName())) }
    }
}
