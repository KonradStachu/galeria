package org.fossify.gallery.extras

import android.view.inputmethod.EditorInfo
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.chip.Chip
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.setupDialogStuff
import org.fossify.commons.extensions.toast
import org.fossify.gallery.R
import org.fossify.gallery.databinding.DialogTagsBinding

/** Shows and changes the tags of one or many photos. Nothing is written until OK. */
class TagsDialog(private val activity: BaseSimpleActivity, private val paths: List<String>, private val callback: () -> Unit) {
    private val binding = DialogTagsBinding.inflate(activity.layoutInflater)
    private val editor: TagsEditor = TagsEditor(activity, binding, paths) { show() }

    private fun show() {
        val title = if (paths.size == 1) activity.getString(when {
            !java.io.File(paths[0]).isDirectory -> R.string.tags
            Folders.isAboutComicsLoaded(paths[0]) -> if (Extras.pagesOf(java.io.File(paths[0])).isEmpty()) R.string.comic_set_tags else R.string.comic_tags
            else -> R.string.folder_tags
        }) else activity.getString(if (paths.all { java.io.File(it).isDirectory }) R.string.tags_for_comics else R.string.tags_for_many, paths.size)
        activity.getAlertDialogBuilder()
            .setPositiveButton(org.fossify.commons.R.string.ok) { _, _ -> save() }
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .apply {
                activity.setupDialogStuff(binding.root, this, titleText = title) { dialog ->
                    // a touch next to the window, easy with the keyboard open, must not throw the tags away
                    dialog.setCancelable(false)
                    dialog.setCanceledOnTouchOutside(false)
                }
            }
    }

    private fun save() {
        val (add, remove) = editor.changes()
        val bans = editor.bans()
        val fresh = editor.fresh(add)
        activity.load({
            fresh.save(activity)
            Extras.changeTags(activity, paths, add, remove)
            if (bans != null) Extras.dao(activity).saveFolderBans(paths[0], bans)
        }) { callback() }
    }
}

/** Makes official tags before any photo has them. The agent knows many already, so those are offered while typing. */
class NewTagDialog(private val activity: BaseSimpleActivity, kind: TagKind = TagKind.WORD, private val callback: () -> Unit) {
    private val binding = DialogTagsBinding.inflate(activity.layoutInflater)
    private val editor: TagsEditor = TagsEditor(activity, binding, emptyList(), usual = kind) { show() }

    private fun show() {
        activity.getAlertDialogBuilder()
            .setPositiveButton(org.fossify.commons.R.string.ok) { _, _ -> save { callback() } }
            .setNeutralButton(R.string.recipe_from_others) { _, _ -> save { tags -> callback(); tags.firstOrNull()?.let { RecipeDialog(activity, it, callback) } } }
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .apply {
                activity.setupDialogStuff(binding.root, this, titleText = activity.getString(R.string.recipe_new_tag)) { it.setCanceledOnTouchOutside(false) }
            }
    }

    private fun save(done: (List<String>) -> Unit) {
        val tags = editor.changes().first.toList()
        val fresh = editor.fresh(tags.toSet())
        activity.load({
            fresh.save(activity)
            tags.forEach { Extras.dao(activity).acceptTag(it, false) }
            val known = Library.read(activity).mapTo(HashSet()) { it.tag }
            val kinds = TagKinds.of(activity)
            tags.filter { it !in known && it !in FILE_TAGS && kinds.of(it) != TagKind.COMIC }
        }) { strangers ->
            if (tags.isNotEmpty()) {
                activity.toast(if (strangers.isEmpty()) activity.getString(R.string.tag_made_known) else activity.getString(R.string.tag_made_new, strangers.joinToString()), android.widget.Toast.LENGTH_LONG)
            }
            done(tags)
        }
    }
}

/**
 * The field and the tags of [paths] in a [binding] of its own. With [isApproving] everything left on the photo counts as right,
 * also the guesses of the agent, so a tap on a guess takes it off.
 */
class TagsEditor(
    private val activity: BaseSimpleActivity, private val binding: DialogTagsBinding, private val paths: List<String>,
    private val isApproving: Boolean = false, usual: TagKind = TagKind.WORD, private val ready: () -> Unit
) {
    private companion object {
        const val HINTS_AT_ONCE = 40
    }

    private enum class State { ALL, BANNED, SOME, NONE }

    /** Tags of a folder say what belongs there, and also what does not. */
    private val isFolder = paths.size == 1 && java.io.File(paths[0]).isDirectory && !Folders.isAboutComicsLoaded(paths[0])

    private val isComic = paths.isNotEmpty() && paths.all { java.io.File(it).isDirectory && Folders.isAboutComicsLoaded(it) }

    // what a new tag is when nobody says anything else
    private val usual = if (isComic) TagKind.COMIC else usual
    // added among the tags of comics, so also words the AI of photos knows are meant for their plots
    private val isOnlyForComics = paths.isEmpty() && usual == TagKind.COMIC
    private var kinds: TagKinds? = null
    private val chosenKinds = HashMap<String, TagKind>()
    private val plotWords = PlotTags.LIBRARY.filter { !isOffLimits(it) }

    private val before = LinkedHashMap<String, State>()
    private val now = LinkedHashMap<String, State>()
    private val fromAgent = HashSet<String>()
    // tapped or typed: a guess of the agent confirmed by hand
    private val confirmed = HashSet<String>()
    private val chips = HashMap<Pair<String, ChipLook>, Chip>()
    private var library = emptyList<LibraryTag>()
    private var libraryNames = emptySet<String>()
    private var own = emptySet<String>()
    private var hints = emptyList<String>()

    init {
        activity.load({
            kinds = TagKinds.of(activity)
            val banned = if (isFolder) Extras.dao(activity).folderBans().filter { it.path.equals(paths[0], true) }.map { it.tag } else emptyList()
            Triple(Extras.tagsOf(activity, paths), Extras.dao(activity).tagCounts(), Extras.dao(activity).mainTags().toSet()) to banned
        }) { (found, banned) ->
            val (tags, counts, main) = found
            own = main
            val uses = tags.values.flatten().groupBy { it.tag }
            // tags of these photos, then own ones, then those of the agent, always the most used first
            val used = counts.sortedByDescending { it.cnt }.map { it.tag }
            // also official ones that no photo has yet
            val known = used + (main - used.toSet()).sorted()
            known.sortedWith(compareByDescending<String> { uses[it]?.size ?: 0 }.thenByDescending { it in main }).forEach { tag ->
                val rows = uses[tag].orEmpty()
                val state = if (rows.isEmpty()) State.NONE else if (rows.size >= tags.size) State.ALL else State.SOME
                before[tag] = state
                now[tag] = state
                if (rows.isNotEmpty() && rows.all { it.source == TAG_FROM_AGENT }) fromAgent.add(tag)
            }
            banned.forEach { now[it] = State.BANNED }
            show()
            activity.load({ Library.read(activity) }) {
                library = it
                libraryNames = it.mapTo(HashSet()) { known -> known.tag }
                if (binding.tagsInput.text.toString().isNotEmpty()) draw()
            }
        }
    }

    private fun show() {
        val text = activity.getProperTextColor()
        binding.tagsInput.setColors(text, activity.getProperPrimaryColor(), activity.getProperBackgroundColor())
        listOf(binding.tagsPartial, binding.tagsHereTitle, binding.tagsOthersTitle, binding.tagsLibraryTitle, binding.tagsAddAsTitle).forEach { it.setTextColor(text) }
        listOf(binding.tagsComicFirstTitle to TagKind.COMIC, binding.tagsComicLastTitle to TagKind.COMIC, binding.tagsCharactersTitle to TagKind.CHARACTER)
            .forEach { (title, kind) -> title.setTextColor(kind.color(activity)) }
        binding.tagsAdd.applyColorFilter(text)
        // nothing pops up over the field, matching tags only move to the front of the list below
        binding.tagsInput.doAfterTextChanged {
            draw()
            binding.tagsScroll.scrollTo(0, 0)
        }
        binding.tagsAdd.setOnClickListener { addTyped() }
        binding.tagsInput.setOnEditorActionListener { _, action, _ ->
            // also the Enter key of keyboards that do not send the action
            if (action == EditorInfo.IME_ACTION_DONE || action == EditorInfo.IME_NULL) addTyped()
            true
        }
        binding.tagsScroll.setOnScrollChangeListener { view, _, y, _, _ ->
            if (y + 2 * view.height > binding.tagsScroll.getChildAt(0).height) addHints()
        }
        if (paths.size == 1) binding.tagsHereTitle.setText(if (isFolder) R.string.tags_here_folder else R.string.tags_here_one)
        if (paths.isEmpty()) binding.tagsHereTitle.setText(R.string.tags_new)
        if (isApproving) binding.tagsPartial.setText(R.string.tag_session_guesses)
        draw()
        ready()
    }

    private fun addTyped() {
        // "samurai, sword" adds both
        binding.tagsInput.text.toString().split(',').map(::cleanTag).filter { it.isNotEmpty() }.forEach {
            now[it] = State.ALL
            if (fromAgent.remove(it)) confirmed.add(it)
        }
        // this also draws the tags again
        binding.tagsInput.setText("")
    }

    private fun kindOf(tag: String) = chosenKinds[tag] ?: if (tag in own || tag in before) kinds?.of(tag) ?: TagKind.WORD else when {
        isOnlyForComics -> TagKind.COMIC
        tag in libraryNames || tag in PlotTags.KNOWN -> kinds?.of(tag) ?: TagKind.WORD
        else -> usual
    }

    /** A new tag can be of any kind, the filled one is what the plus gives. */
    private fun drawNew(typed: String) {
        binding.tagsAddAs.removeAllViews()
        val isNew = typed.isNotEmpty() && typed !in now && typed !in own && typed !in FILE_TAGS
        binding.tagsAddAsTitle.beVisibleIf(isNew)
        if (!isNew) return
        binding.tagsAddAsTitle.text = activity.getString(R.string.tag_add_as, typed)
        val likely = kindOf(typed)
        (listOf(likely) + TagKind.entries.filter { it != likely }).forEach { kind ->
            binding.tagsAddAs.addView(activity.makeChip(activity.getString(kind.one), if (kind == likely) ChipLook.ON else ChipLook.OFF, kind).apply {
                setOnClickListener {
                    chosenKinds[typed] = kind
                    addTyped()
                }
            })
        }
    }

    /** What is new in [tags], to be sorted in the background before they are saved. */
    fun fresh(tags: Set<String>) = TagKinds.Fresh(tags, (if (isOnlyForComics) tags.filter { it !in own }.associateWith { TagKind.COMIC } else emptyMap()) + chosenKinds, usual)

    /** Typing leaves only what matches: tags of the photo, own ones by kinds and, apart from them, everything the agent knows. */
    private fun draw() {
        binding.tagsChips.removeAllViews()
        val comics = if (isComic || usual == TagKind.COMIC) binding.tagsComicFirst else binding.tagsComicLast
        listOf(binding.tagsOthers, binding.tagsComicFirst, binding.tagsCharacters, binding.tagsComicLast).forEach { it.removeAllViews() }
        val typed = cleanTag(binding.tagsInput.text.toString().substringAfterLast(','))
        val isTyping = typed.isNotEmpty()
        drawNew(typed)
        // guesses of the agent that nobody accepted are not own tags, they wait among those it knows
        val fits = { tag: String, state: State -> !isTyping || tag.contains(typed) && (state != State.NONE || tag in own || tag !in libraryNames) }
        now.entries.filter { fits(it.key, it.value) }.sortedWith(compareByDescending<Map.Entry<String, State>> { isTyping && it.key.startsWith(typed) }.thenBy { it.value.ordinal })
            .take(300).forEach { (tag, state) ->
                val look = when {
                    state == State.NONE -> ChipLook.OFF
                    state == State.SOME -> ChipLook.PARTIAL
                    state == State.BANNED -> ChipLook.BANNED
                    isFolder -> ChipLook.WANTED
                    tag in fromAgent -> if (tag in own) ChipLook.SOME else ChipLook.AGENT
                    else -> ChipLook.ON
                }
                // a new tag is not chosen from those there already, they only show up when typed again
                if (state == State.NONE && paths.isEmpty() && !isTyping) return@forEach
                val kind = kindOf(tag)
                // a plot is not what photos have, so these are there only when looked for
                if (state == State.NONE && kind == TagKind.COMIC && !isComic && !isTyping) return@forEach
                val group = if (state != State.NONE) binding.tagsChips else when (kind) {
                    TagKind.WORD -> binding.tagsOthers
                    TagKind.CHARACTER -> binding.tagsCharacters
                    TagKind.COMIC -> comics
                }
                // drawn on every letter, so the chips are kept
                group.addView(chips.getOrPut(tag to look) {
                    activity.makeChip(if (look == ChipLook.BANNED) "✕ $tag" else tag, look, kind).apply { setOnClickListener { toggle(tag) } }
                })
            }
        // "miku" is a stranger to the agent, "hatsune miku" is not
        binding.tagsLibrary.removeAllViews()
        if (isTyping) plotWords.filter { typed in it && it !in now && kindOf(it) == TagKind.COMIC }.forEach { comics.addView(hint(it)) }
        hints = if (isTyping) Library.search(library, typed).map { it.tag }.filter { it !in own && (now[it] ?: State.NONE) == State.NONE && kindOf(it) != TagKind.COMIC } else emptyList()
        addHints()
        binding.tagsLibraryTitle.beVisibleIf(hints.isNotEmpty())
        binding.tagsOthersTitle.setText(if (isTyping) R.string.tags_own else if (binding.tagsCharacters.childCount + comics.childCount > 0) R.string.kind_words else R.string.tags_others)
        binding.tagsComicFirstTitle.beVisibleIf(binding.tagsComicFirst.childCount > 0)
        binding.tagsComicLastTitle.beVisibleIf(binding.tagsComicLast.childCount > 0)
        binding.tagsCharactersTitle.beVisibleIf(binding.tagsCharacters.childCount > 0)
        binding.tagsHereTitle.beVisibleIf(binding.tagsChips.childCount > 0)
        binding.tagsOthersTitle.beVisibleIf(binding.tagsOthers.childCount > 0)
        if (isFolder) {
            binding.tagsPartial.setText(R.string.folder_tags_help)
        } else if (!isApproving) {
            val isWaiting = fromAgent.any { it in own && now[it] == State.ALL }
            binding.tagsPartial.text = listOfNotNull(
                if (isWaiting) activity.getString(R.string.tags_waiting) else null,
                if (now.values.any { it == State.SOME }) activity.getString(R.string.tags_partial) else null
            ).joinToString("\n")
        }
        binding.tagsPartial.beVisibleIf(if (isApproving) fromAgent.isNotEmpty() else binding.tagsPartial.text.isNotEmpty())
    }

    /** There may be thousands, so more are added on the way down. */
    private fun addHints() {
        val shown = binding.tagsLibrary.childCount
        hints.subList(shown, minOf(shown + HINTS_AT_ONCE, hints.size)).forEach { hint ->
            binding.tagsLibrary.addView(hint(hint))
        }
    }

    private fun hint(tag: String) = activity.makeChip(tag, ChipLook.OFF, kindOf(tag)).apply {
        setOnClickListener {
            now[tag] = State.ALL
            binding.tagsInput.setText("")
        }
    }

    private fun toggle(tag: String) {
        if (isFolder) {
            // belongs here, must not be here, does not matter
            now[tag] = when (now[tag]) {
                State.ALL -> State.BANNED
                State.BANNED -> State.NONE
                else -> State.ALL
            }
            fromAgent.remove(tag)
            if (binding.tagsInput.text.toString().isNotEmpty()) binding.tagsInput.setText("") else draw()
            return
        }
        // a guess of the agent looks like a tag that is not picked yet, so the first tap picks it
        if (fromAgent.remove(tag) && !isApproving) confirmed.add(tag) else now[tag] = if (now[tag] == State.ALL) State.NONE else State.ALL
        if (now[tag] == State.SOME) now[tag] = State.ALL
        // a tag found by typing is picked, the field is free for the next one
        if (binding.tagsInput.text.toString().isNotEmpty()) binding.tagsInput.setText("") else draw()
    }

    /** What must not be in this folder, null when this is not about a folder. To be asked after [changes]. */
    fun bans(): Set<String>? = if (isFolder) now.filter { it.value == State.BANNED }.keys.toSet() else null

    /** What to add and what to take off, with a tag still in the field. */
    fun changes(): Pair<Set<String>, Set<String>> {
        addTyped()
        if (isApproving) confirmed.addAll(fromAgent)
        val add = now.filter { it.value == State.ALL && (before[it.key] != State.ALL || it.key in confirmed) }.keys.toSet()
        val remove = now.filter { (it.value == State.NONE || it.value == State.BANNED) && before[it.key] != null && before[it.key] != State.NONE }.keys.toSet()
        return add to remove
    }
}
