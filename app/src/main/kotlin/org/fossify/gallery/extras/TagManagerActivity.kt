package org.fossify.gallery.extras

import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.tabs.TabLayout
import org.fossify.commons.dialogs.ConfirmationDialog
import org.fossify.commons.dialogs.RadioGroupDialog
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beInvisible
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.hideKeyboard
import org.fossify.commons.extensions.setupDialogStuff
import org.fossify.commons.extensions.toast
import org.fossify.commons.models.RadioItem
import org.fossify.commons.views.MyEditText
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import org.fossify.gallery.extensions.config
import org.fossify.gallery.databinding.ItemTagBinding

/** Every tag with its number of photos, own ones before those of the agent. A liked tag comes first when shuffling and shows up more often in the feed. */
class TagManagerActivity : ExtrasListActivity() {
    private class Row(val tag: String, val count: Int, val isLiked: Boolean, val isMain: Boolean, val recipe: String?, val waiting: Int, val kind: TagKind, val cover: String?) {
        val isCharacter get() = kind == TagKind.CHARACTER
        val isComic get() = kind == TagKind.COMIC
    }

    private var all = emptyList<Row>()
    private var library = emptyList<LibraryTag>()
    private var found = emptyList<LibraryTag>()
    private var byTag = emptyMap<String, Row>()
    private var banned = emptySet<String>()
    private var meanings = emptyMap<String, String>()

    // on how many photos of this phone each tag was refused
    private var refusals = emptyMap<String, Int>()
    private var recipes = emptyList<RecipePart>()

    // own tags that a banned word of the AI stands for
    private var otherNames = emptySet<String>()
    private var libraryNames = emptySet<String>()

    private enum class Kind(val title: Int) { ALL(R.string.library_all), CHARACTERS(R.string.library_characters), COMICS(R.string.library_comics), BANNED(R.string.library_only_banned) }

    private var kind = Kind.ALL

    /** Own tags: characters apart from all the others, and plots of comics apart from what the AI of photos looks for. */
    private var side = TagKind.WORD
    private var areComics = false
    private var plotWords = emptyList<String>()

    // the files, which take the longest. They do not change because of what is done to tags here
    private var files: Extras.Tagged? = null
    private var filesAt = 0L
    private lateinit var sorts: LinearLayout
    private lateinit var sideNote: MyTextView

    // those the agent knows without the owner, only they can be another name of an own tag
    private var bannedKnown = emptySet<String>()
    private lateinit var kinds: LinearLayout

    // set on entering the tab: the part with something to do
    private var isAccepting: Boolean? = null
    private var waiting = emptyList<Row>()
    private var proposed = emptyList<Row>()
    private lateinit var parts: LinearLayout

    // photos to accept in folders that are not shown here
    private var closed = 0
    private lateinit var closedNote: MyTextView
    private val isAcceptance get() = isAgentTab && isAccepting == true
    private var rows = emptyList<Row>()
    private var isLoaded = false
    private var tabAt = 0

    // only tags made of others
    private var isOnlyMade = false
    private lateinit var onlyMade: MyTextView

    // tags the agent has just looked for, these go first
    private val searched by lazy { intent.getStringArrayExtra(SEARCHED).orEmpty().toSet() }
    private val isAgentTab get() = tabAt == 1
    private val isLibrary get() = tabAt == 2
    private lateinit var tabs: TabLayout
    private lateinit var search: MyEditText
    private val tagsAdapter = TagsAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.menu.add(R.string.tag_history).setOnMenuItemClickListener {
            TagHistoryActivity.start(this)
            true
        }
        binding.extrasToolbar.setTitle(R.string.tags)
        addCancel(binding.extrasToolbar)
        binding.extrasList.layoutManager = LinearLayoutManager(this)
        binding.extrasList.adapter = tagsAdapter
        setupSearch()
        setupTabs()
        setupKinds()
        setupOnlyMade()
        if (searched.isNotEmpty()) {
            isAccepting = true
            tabs.getTabAt(1)?.select()
        }
        binding.extrasToolbar.menu.add(0, R.id.tag_new, 0, R.string.recipe_new_tag).apply {
            icon = androidx.appcompat.content.res.AppCompatResources.getDrawable(this@TagManagerActivity, org.fossify.commons.R.drawable.ic_plus_vector)!!.mutate().apply { setTint(getProperTextColor()) }
            setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
            setOnMenuItemClickListener {
                addTag()
                true
            }
        }
    }

    /** Own and accepted tags apart from those the agent has added and nobody has looked at yet. */
    private fun setupTabs() {
        tabs = TabLayout(this).apply {
            id = R.id.tag_tabs
            setBackgroundColor(0)
            setSelectedTabIndicatorColor(getProperTextColor())
            setTabTextColors(getProperTextColor().adjustAlpha(0.6f), getProperTextColor())
            addTab(newTab().setText(R.string.tags_official))
            addTab(newTab().setText(R.string.tags_of_agent))
            addTab(newTab().setText(R.string.tags_library))
            addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
                override fun onTabSelected(tab: TabLayout.Tab) {
                    tabAt = tab.position
                    if (isAgentTab && isAccepting == null) isAccepting = all.any { it.isMain && it.waiting > 0 }
                    show()
                    binding.extrasList.scrollToPosition(0)
                }

                override fun onTabUnselected(tab: TabLayout.Tab) = Unit

                override fun onTabReselected(tab: TabLayout.Tab) = binding.extrasList.scrollToPosition(0)
            })
        }
        binding.extrasHeader.addView(tabs, 0, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.medium_margin)
        })
        binding.extrasToolbar.menu.add(R.string.tags_banned).setOnMenuItemClickListener {
            showBanned()
            true
        }
    }

    /** Between the title and the plus: grey with a cross shows everything, green with a check only tags made of others. */
    private fun setupOnlyMade() {
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        onlyMade = MyTextView(this).apply {
            id = R.id.tag_only_made
            setText(R.string.tags_only_made)
            textSize = 16f
            gravity = Gravity.CENTER_VERTICAL
            compoundDrawablePadding = margin / 4
            minHeight = margin * 3
            setPadding(margin / 2, 0, margin / 2, 0)
            setOnClickListener {
                isOnlyMade = !isOnlyMade
                drawOnlyMade()
                // proposals of the agent are made of nothing, so their tab is away
                if (isOnlyMade && isAgentTab) tabs.getTabAt(0)?.select() else show()
                binding.extrasList.scrollToPosition(0)
            }
        }
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        binding.extrasToolbar.addView(onlyMade, androidx.appcompat.widget.Toolbar.LayoutParams(wrap, wrap, Gravity.END or Gravity.CENTER_VERTICAL))
        drawOnlyMade()
    }

    private fun drawOnlyMade() {
        val color = if (isOnlyMade) MADE_COLOR else getProperTextColor().adjustAlpha(0.55f)
        val picture = if (isOnlyMade) org.fossify.commons.R.drawable.ic_check_vector else org.fossify.commons.R.drawable.ic_cross_vector
        val size = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin) * 5 / 4
        val icon = androidx.appcompat.content.res.AppCompatResources.getDrawable(this, picture)!!.mutate().apply {
            setTint(color)
            setBounds(0, 0, size, size)
        }
        onlyMade.setTextColor(color)
        onlyMade.setCompoundDrawablesRelative(null, null, icon, null)
        onlyMade.isSelected = isOnlyMade
    }

    private fun setupKinds() {
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        fun bar(itsId: Int) = LinearLayout(this).apply {
            id = itsId
            binding.extrasHeader.addView(this, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = margin / 2 })
        }
        kinds = bar(R.id.tag_kinds)
        drawKinds()
        parts = bar(R.id.tag_parts)
        sorts = bar(R.id.tag_sorts)
        fun note(itsId: Int) = MyTextView(this).apply {
            id = itsId
            setTextColor(getProperTextColor())
            alpha = 0.7f
            setPadding(margin / 4, margin / 2, margin / 4, 0)
            binding.extrasHeader.addView(this)
        }
        sideNote = note(R.id.tag_side_note).apply { setText(R.string.tags_comics_note) }
        closedNote = note(R.id.tag_closed_note)
    }

    private fun drawSorts(shown: TagKind, counts: Map<TagKind, Int>): Unit =
        fillSegments(sorts, TagKind.entries.filter { it != TagKind.COMIC || areComics || (counts[it] ?: 0) > 0 }.map { one ->
            Segment(getString(one.title), one == shown, one.color(this), counts[one] ?: 0, one.icon) {
                side = one
                show()
                binding.extrasList.scrollToPosition(0)
            }
        })

    /** Own tags the agent has put on photos, and words of its own that it proposes. */
    private fun drawParts(): Unit =
        fillSegments(parts, listOf(true to getString(R.string.tags_to_accept, waiting.size), false to getString(R.string.tags_proposed, proposed.size)).map { (part, name) ->
            Segment(name, part == isAcceptance, getProperTextColor()) {
                isAccepting = part
                show()
                binding.extrasList.scrollToPosition(0)
            }
        })

    private fun acceptEverywhere(row: Row) = ConfirmationDialog(this, getString(R.string.tag_accept_everywhere, row.tag, row.waiting), positive = R.string.tag_accept) {
        load({
            val dao = Extras.dao(this)
            dao.acceptGuesses(row.tag, dao.rowsWithTag(row.tag).filter { it.source == TAG_FROM_AGENT }.map { it.ckey })
        }) { reload() }
    }

    private fun drawKinds(): Unit = fillSegments(kinds, Kind.entries.filter { it != Kind.COMICS || areComics }.map { one ->
        val color = when (one) {
            Kind.ALL -> TagKind.WORD.color(this)
            Kind.CHARACTERS -> TagKind.CHARACTER.color(this)
            Kind.COMICS -> TagKind.COMIC.color(this)
            Kind.BANNED -> BAN_COLOR
        }
        Segment(getString(one.title), one == kind, color) {
            kind = one
            drawKinds()
            show()
            binding.extrasList.scrollToPosition(0)
        }
    })

    private fun showLibrary(typed: String) {
        val all = when (kind) {
            Kind.ALL -> library
            Kind.CHARACTERS -> library.filter { it.isCharacter }
            Kind.COMICS -> plotWords.map { LibraryTag(it, 0, false) }
            // also own words, which the library does not have
            Kind.BANNED -> library.filter { it.tag in banned }.associateBy { it.tag }.let { known -> banned.map { known[it] ?: LibraryTag(it, 0, false) } }
        }
        val here = if (isOnlyMade) all.filter { it.tag in meanings } else all
        found = if (typed.isEmpty()) here else Library.search(here, typed)
        if (typed.isEmpty()) return
        // in the whole library, where nearly every word is found by a few letters, only for the exact one
        val isWide = kind == Kind.BANNED || isOnlyMade
        val related = (if (isWide) tagsMadeWith(recipes, typed) + tagsMadeWith(recipes, typed, true) else recipes.filter { it.part == typed }.map { it.tag }.toSet()) + partsOfTag(recipes, typed)
        if (related.isEmpty()) return
        val byName = here.associateBy { it.tag }
        val near = related.mapNotNull(byName::get)
        found = if (isWide) (found + near).distinct() else (found.filter { it.tag == typed } + near + found).distinct()
    }

    private fun banFromLibrary(known: LibraryTag) {
        val row = byTag[known.tag]
        if (row != null && (row.isMain || row.count > 0)) {
            banTag(known.tag, row.count) { reload() }
        } else {
            // nothing is lost and the red cross takes it back
            load({ Extras.removeTag(this, known.tag) }) { reload() }
        }
    }

    private fun addFromLibrary(known: LibraryTag) {
        val row = byTag[known.tag]
        // the same word can be known to both, so it goes where it was found
        val isPlot = kind == Kind.COMICS
        if (row != null && row.count > 0) {
            acceptTag(known.tag, row.count) { reload() }
        } else {
            load({
                if (isPlot) TagKinds.move(this, known.tag, TagKind.COMIC) else if (known.tag in PlotTags.KNOWN) TagKinds.move(this, known.tag, TagKind.WORD)
                Extras.dao(this).acceptTag(known.tag, false)
            }) {
                toast(getString(R.string.library_added, known.tag), android.widget.Toast.LENGTH_LONG)
                reload()
            }
        }
    }

    private fun showBanned() = load({ Extras.dao(this).bannedTags() }) { banned ->
        if (banned.isEmpty()) {
            toast(R.string.tags_banned_none)
        } else {
            RadioGroupDialog(this, ArrayList(banned.mapIndexed { i, tag -> RadioItem(i, tag) }), -1, R.string.tags_banned) {
                val tag = banned[it as Int]
                ConfirmationDialog(this, getString(R.string.tag_unban_question, tag)) {
                    unban(tag)
                }
            }
        }
    }

    /** An own word would be nowhere to be found if it did not become official again. */
    private fun unban(tag: String) = load({
        val isOwn = tag !in FILE_TAGS && Library.read(this).none { it.tag == tag }
        if (isOwn) Extras.dao(this).acceptTag(tag, false) else Extras.dao(this).allow(listOf("*"), tag)
        isOwn
    }) { isOwn ->
        toast(getString(if (isOwn) R.string.tag_unbanned_own else R.string.tag_unbanned, tag))
        reload()
    }

    private fun setupSearch() {
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        val color = getProperTextColor()
        val clear = ImageView(this).apply {
            id = R.id.tag_search_clear
            setImageResource(org.fossify.commons.R.drawable.ic_cross_vector)
            contentDescription = getString(R.string.tag_search_clear)
            applyColorFilter(color)
            setPadding(margin * 3 / 4, margin * 3 / 4, margin * 3 / 4, margin * 3 / 4)
            beGone()
            setOnClickListener { search.setText("") }
        }
        search = MyEditText(this).apply {
            id = R.id.tag_search
            setHint(R.string.tag_search)
            setSingleLine()
            background = null
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setColors(color, getProperPrimaryColor(), getProperBackgroundColor())
            doAfterTextChanged {
                clear.beVisibleIf(it?.isNotEmpty() == true)
                show()
                binding.extrasList.scrollToPosition(0)
            }
            setOnEditorActionListener { _, _, _ ->
                hideKeyboard(this)
                true
            }
        }
        val field = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = margin * 1.5f
                setColor(color.adjustAlpha(0.1f))
            }
            setPadding(margin, 0, 0, 0)
            addView(search, LinearLayout.LayoutParams(0, margin * 3, 1f))
            addView(clear, LinearLayout.LayoutParams(margin * 3, margin * 3))
        }
        binding.extrasHeader.apply {
            // otherwise the field would open the keyboard by itself
            isFocusableInTouchMode = true
            setPadding(margin, margin / 2, margin, margin / 2)
            addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            beVisible()
        }
    }

    /** Tags beginning with the typed letters come first, those only made of such a tag last. */
    private fun show() {
        val typed = cleanTag(search.text.toString())
        val (own, guessed) = all.partition { it.isMain }
        val official = if (isOnlyMade) own.filter { it.recipe != null } else own
        // the agent's tags on photos deleted since are of no use
        proposed = guessed.filter { it.count > 0 }
        waiting = official.filter { it.waiting > 0 }.sortedWith(compareByDescending<Row> { it.tag in searched }.thenByDescending { it.waiting })
        tabs.getTabAt(1)?.text = (waiting.size + proposed.size).let { if (it > 0) getString(R.string.tags_of_agent_some, it) else getString(R.string.tags_of_agent) }
        // only now, as a new name makes a tab visible again
        tabs.getTabAt(1)?.view?.beVisibleIf(!isOnlyMade)
        kinds.beVisibleIf(isLibrary)
        sorts.beVisibleIf(!isLibrary)
        parts.beVisibleIf(isAgentTab)
        sideNote.beGone()
        closedNote.beVisibleIf(isAcceptance && closed > 0)
        closedNote.text = getString(R.string.tags_closed, closed)
        if (isAgentTab) drawParts()
        if (isLibrary) {
            showLibrary(typed)
            tagsAdapter.notifyDataSetChanged()
            binding.extrasPlaceholder.setText(if (isOnlyMade) R.string.tags_only_made_none else if (kind != Kind.BANNED) R.string.library_none else if (banned.isEmpty()) R.string.tags_banned_none else R.string.tag_search_none)
            binding.extrasPlaceholder.beVisibleIf(isLoaded && found.isEmpty())
            return
        }
        val here = if (isAcceptance) waiting else if (isAgentTab) proposed else official
        val made = tagsMadeWith(recipes, typed)
        val without = tagsMadeWith(recipes, typed, true)
        val inside = partsOfTag(recipes, typed)
        fun place(tag: String) = when {
            tag.startsWith(typed) -> 0
            tag.contains(typed) -> 1
            tag in made -> 2
            tag in without -> 3
            tag in inside -> 4
            else -> -1
        }
        rows = if (typed.isEmpty()) here else here.filter { place(it.tag) >= 0 }.sortedBy { place(it.tag) }
        val sides = rows.groupBy { it.kind }
        // a searched tag, or one to decide about, is shown also when it is only on another side
        val isOther = (typed.isNotEmpty() || isAgentTab) && side !in sides && rows.isNotEmpty()
        val shown = if (isOther) TagKind.entries.first { it in sides } else side
        rows = sides[shown].orEmpty()
        sideNote.beVisibleIf(shown == TagKind.COMIC && !isAgentTab)
        drawSorts(shown, sides.mapValues { it.value.size })
        tagsAdapter.notifyDataSetChanged()
        binding.extrasPlaceholder.setText(if (typed.isNotEmpty() && here.isNotEmpty()) R.string.tag_search_none else if (here.isNotEmpty()) R.string.tags_side_empty else if (isOnlyMade) R.string.tags_only_made_none else if (isAcceptance) R.string.tags_to_accept_none else if (isAgentTab) R.string.tags_of_agent_none else R.string.tags_empty)
        binding.extrasPlaceholder.beVisibleIf(isLoaded && rows.isEmpty())
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() = load({
        val dao = Extras.dao(this)
        val liked = dao.likedTags().toSet()
        val main = dao.mainTags().toSet()
        // only what is on this phone, a tag may also belong to photos deleted long ago
        val now = android.os.SystemClock.elapsedRealtime()
        val tagged = files?.takeIf { now - filesAt < FILES_TIME } ?: Extras.tagged(this).also {
            files = it
            filesAt = now
        }
        closed = tagged.closed
        areComics = tagged.comics.isNotEmpty()
        plotWords = PlotTags.words(this)
        // one of the files with each content, a comic has its first page
        val pages = tagged.comics.associate { it.path to it.pages.first().path }
        val pictures = HashMap<String, String>(tagged.keys.size * 2)
        tagged.keys.forEach { (path, key) -> pictures.putIfAbsent(key, pages[path] ?: path) }
        val given = dao.allTags().filter { it.ckey in pictures }
        val counts = given.groupingBy { it.tag }.eachCount()
        val undecided = given.filter { it.source == TAG_FROM_AGENT }.groupingBy { it.tag }.eachCount()
        // the same picture every time, preferably one with the tag for certain
        val best = compareBy<TagRow>({ it.source == TAG_FROM_AGENT }, { it.ckey })
        val covers = HashMap<String, TagRow>()
        given.forEach { row -> covers[row.tag] = covers[row.tag]?.let { minOf(it, row, best) } ?: row }
        refusals = dao.rejected().filter { it.ckey in pictures }.groupingBy { it.tag }.eachCount()
        recipes = dao.recipes()
        meanings = recipes.groupBy { it.tag }.mapValues { recipeText(it.value) }
        if (library.isEmpty()) library = Library.read(this)
        val sorted = TagKinds.of(this)
        (dao.tagCounts().map { it.tag } + liked + main).distinct()
            .map { Row(it, counts[it] ?: 0, it in liked, it in main, meanings[it], undecided[it] ?: 0, sorted.of(it), covers[it]?.let { row -> pictures[row.ckey] }) }
            .also { list ->
                byTag = list.associateBy { it.tag }
                banned = dao.bannedTags().toSet()
                bannedKnown = if (banned.isEmpty()) emptySet() else Concepts(knownTags(this)).let { known -> banned.filterTo(HashSet()) { known.meaningOf(it) != null } }
                libraryNames = library.mapTo(HashSet()) { it.tag }
                otherNames = recipes.filter { it.kind == PART_NEEDED && it.tag in bannedKnown }.mapTo(HashSet()) { it.part }
            }
            .sortedWith(compareByDescending<Row> { it.isMain }.thenByDescending { it.isLiked }.thenByDescending { it.count }.thenBy { it.tag })
    }) {
        all = it
        // the tag just looked for may be on the other side
        if (!isLoaded && searched.isNotEmpty()) it.filter { row -> row.tag in searched && row.waiting > 0 }.map { row -> row.kind }.distinct().singleOrNull()?.let { one -> side = one }
        isLoaded = true
        drawKinds()
        show()
    }

    private fun toggleLike(row: Row) = load({
        val dao = Extras.dao(this)
        if (row.isLiked) dao.unlikeTag(row.tag) else dao.likeTags(listOf(LikedTag(row.tag)))
    }) { reload() }

    private fun showMenu(view: View, row: Row) {
        val refused = refusals[row.tag] ?: 0
        PopupMenu(this, view).apply {
            menu.add(0, 6, 0, R.string.tag_photos)
            menu.add(0, 1, 1, org.fossify.commons.R.string.rename)
            menu.add(0, 5, 1, R.string.recipe_option)
            if (config.wasGalleryAnalyzed && row.tag !in FILE_TAGS && !row.isComic) menu.add(0, 7, 1, R.string.agent_expand)
            if (row.tag !in FILE_TAGS) listOf(Triple(TagKind.WORD, 8, R.string.tag_to_words), Triple(TagKind.CHARACTER, 10, R.string.tag_to_characters), Triple(TagKind.COMIC, 11, R.string.tag_to_comics))
                .filter { it.first != row.kind && (it.first != TagKind.COMIC || areComics) }
                .forEach { (_, id, name) -> menu.add(0, id, 1, name) }
            menu.add(0, 4, 3, R.string.tag_history)
            if (refused > 0) menu.add(0, 9, 3, getString(R.string.refused_count, refused))
            menu.add(0, 2, 2, org.fossify.commons.R.string.delete)
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> rename(row)
                    8 -> move(row, TagKind.WORD, R.string.tag_now_word)
                    10 -> move(row, TagKind.CHARACTER, R.string.tag_now_character)
                    11 -> move(row, TagKind.COMIC, R.string.tag_now_comic)
                    7 -> Agent.startFor(this@TagManagerActivity, listOf(row.tag), Agent.Job.EXPAND) { toast(R.string.agent_expand_started) }
                    5 -> RecipeDialog(this@TagManagerActivity, row.tag) { reload() }
                    9 -> RefusedActivity.start(this@TagManagerActivity, row.tag)
                    4 -> TagHistoryActivity.start(this@TagManagerActivity, row.tag)
                    6 -> TagPhotosActivity.start(this@TagManagerActivity, row.tag)
                    else -> ConfirmationDialog(this@TagManagerActivity, getString(R.string.tag_delete_question, row.tag, row.count)) {
                        load({ Extras.removeTag(this@TagManagerActivity, row.tag) }) { reload() }
                    }
                }
                true
            }
        }.show()
    }

    private fun rename(row: Row) = askName(org.fossify.commons.R.string.rename, row.tag) { name ->
        // merged with another tag it goes where that one is
        val isNew = all.none { it.tag == name }
        load({
            Extras.dao(this).renameTag(row.tag, name)
            if (isNew && (row.isComic || row.tag in config.characterTags || row.tag in config.notCharacterTags)) TagKinds.move(this, name, row.kind)
            config.comicTags -= row.tag
        }) {
            reload()
        }
    }

    /** The AI may know this character by a longer name, then it needs no examples. */
    private fun offerCharacters(tag: String) = load({ Characters.namedLike(tag, Library.read(this), Extras.dao(this).recipes()) }) { names ->
        if (names.isEmpty()) return@load
        val items = names.mapIndexed { i, name -> RadioItem(i, name) } + RadioItem(names.size, getString(R.string.character_none))
        RadioGroupDialog(this, ArrayList(items), -1, R.string.character_which) {
            val name = names.getOrNull(it as Int) ?: return@RadioGroupDialog
            load({ Characters.tie(this, tag, name) }) {
                toast(getString(R.string.character_tied, tag, name), android.widget.Toast.LENGTH_LONG)
                reload()
            }
        }
    }

    private fun move(row: Row, kind: TagKind, done: Int) = load({ TagKinds.move(this, row.tag, kind) }) {
        toast(getString(done, row.tag), android.widget.Toast.LENGTH_LONG)
        reload()
        if (kind == TagKind.CHARACTER) offerCharacters(row.tag)
    }

    /** Next to other tags of comics it is meant for them. */
    private fun addTag() {
        NewTagDialog(this, if (!isLibrary) side else if (kind == Kind.COMICS) TagKind.COMIC else TagKind.WORD) { reload() }
    }

    private fun askName(title: Int, start: String, done: (String) -> Unit) {
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.big_margin)
        val input = MyEditText(this).apply {
            id = R.id.tag_new_name
            setText(start)
            setSingleLine()
        }
        val holder = FrameLayout(this).apply {
            setPadding(margin, margin / 2, margin, 0)
            addView(input)
        }
        getAlertDialogBuilder()
            .setPositiveButton(org.fossify.commons.R.string.ok) { _, _ ->
                val name = cleanTag(input.text.toString())
                if (name.isNotEmpty()) done(name)
            }
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .apply { setupDialogStuff(holder, this, title) }
    }

    private class Holder(val views: ItemTagBinding) : RecyclerView.ViewHolder(views.root)

    private inner class TagsAdapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = if (isLibrary) found.size else rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(ItemTagBinding.inflate(layoutInflater, parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.views) {
            tagLike.isEnabled = true
            tagMenu.beVisible()
            if (isLibrary) {
                showKnown(this, found[position])
                return@with
            }
            val row = rows[position]
            val color = getProperTextColor()
            showCover(tagCover, row.cover, row.kind)
            tagName.text = row.tag
            tagName.setTextColor(color)
            // the same name is the same tag, so the owner sees which of his the agent knew from the start
            tagRecipe.text = when {
                row.recipe != null -> "= ${row.recipe}"
                row.isComic && row.isMain -> getString(if (row.count > 0) R.string.tag_looked_in_comics else R.string.tag_on_no_comic)
                !row.isMain || row.tag in FILE_TAGS -> ""
                else -> getString(if (row.tag in libraryNames || row.tag in otherNames) R.string.tag_linked else R.string.tag_not_linked)
            }
            tagRecipe.beVisibleIf(tagRecipe.text.isNotEmpty())
            tagRecipe.setTextColor(color.adjustAlpha(0.7f))
            tagCount.text = if (row.isComic) getString(R.string.count_comics, row.count) else row.count.toString()
            tagCount.setTextColor(color.adjustAlpha(0.7f))
            if (!row.isMain) {
                tagLike.setImageResource(org.fossify.commons.R.drawable.ic_plus_vector)
                tagLike.contentDescription = getString(R.string.tag_accept)
                tagLike.applyColorFilter(color)
                tagLike.setOnClickListener {
                    acceptTag(row.tag, row.count) { reload() }
                }
                tagMenu.setImageResource(org.fossify.commons.R.drawable.ic_minus_vector)
                tagMenu.contentDescription = getString(R.string.tag_ban)
                tagMenu.applyColorFilter(color)
                tagMenu.setOnClickListener { banTag(row.tag, row.count) { reload() } }
                tagHolder.setOnClickListener { TagPhotosActivity.start(this@TagManagerActivity, row.tag) }
                return@with
            }
            if (isAcceptance) {
                tagCount.text = row.waiting.toString()
                tagRecipe.beGone()
                tagLike.setImageResource(org.fossify.commons.R.drawable.ic_check_vector)
                tagLike.contentDescription = getString(R.string.tag_accept)
                tagLike.applyColorFilter(ACCEPT_COLOR)
                tagLike.setOnClickListener { acceptEverywhere(row) }
                tagMenu.beInvisible()
                tagHolder.setOnClickListener { TagPhotosActivity.start(this@TagManagerActivity, row.tag, onlyWaiting = true) }
                return@with
            }
            tagLike.contentDescription = getString(R.string.like)
            tagMenu.contentDescription = getString(R.string.tag_options)
            tagMenu.setImageResource(org.fossify.commons.R.drawable.ic_three_dots_vector)
            tagLike.setImageResource(if (row.isLiked) R.drawable.ic_heart_filled_vector else R.drawable.ic_heart_outline_vector)
            tagLike.applyColorFilter(if (row.isLiked) RandomActivity.LIKED_COLOR else color)
            tagMenu.applyColorFilter(color)
            tagLike.setOnClickListener { toggleLike(row) }
            tagMenu.setOnClickListener { showMenu(it, row) }
            tagHolder.setOnClickListener { if (row.isComic) TagPhotosActivity.start(this@TagManagerActivity, row.tag) else TagsActivity.start(this@TagManagerActivity, tag = row.tag) }
        }
    }

    /** One of the photos with the tag, or what kind of a tag it is when none has it. */
    private fun showCover(view: ImageView, path: String?, kind: TagKind) {
        val dp = resources.displayMetrics.density
        val color = kind.color(this)
        view.background = rounded(color.adjustAlpha(0.14f), 12 * dp)
        view.clipToOutline = true
        view.scaleType = if (path != null) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.CENTER
        view.showPhoto(path, (52 * dp).toInt())
        if (path != null) view.clearColorFilter() else {
            view.setImageResource(kind.icon)
            view.applyColorFilter(color)
        }
    }

    private fun showKnown(views: ItemTagBinding, known: LibraryTag) = with(views) {
        val color = getProperTextColor()
        val row = byTag[known.tag]
        val isOfficial = row?.isMain == true
        val photos = row?.count ?: 0
        showCover(tagCover, row?.cover, if (this@TagManagerActivity.kind == Kind.COMICS) TagKind.COMIC else row?.kind ?: if (known.isCharacter) TagKind.CHARACTER else TagKind.WORD)
        tagName.text = known.tag
        tagName.setTextColor(color)
        tagRecipe.text = when {
            known.tag in banned -> getString(R.string.library_banned) + meanings[known.tag]?.let { " = $it" }.orEmpty()
            kind == Kind.COMICS -> getString(R.string.library_comic_word)
            isOnlyMade && known.tag in meanings -> "= ${meanings[known.tag]}"
            known.pictures == 0 -> getString(R.string.library_built_in)
            else -> getString(if (known.isCharacter) R.string.library_character else R.string.library_word, known.pictures)
        }
        tagRecipe.beVisible()
        tagRecipe.setTextColor(color.adjustAlpha(0.7f))
        tagCount.text = if (photos > 0) photos.toString() else ""
        tagCount.setTextColor(color.adjustAlpha(0.7f))
        val isBanned = known.tag in banned && !isOfficial
        val (picture, name, tint) = when {
            isOfficial -> Triple(org.fossify.commons.R.drawable.ic_check_vector, R.string.library_is_official, ACCEPT_COLOR)
            isBanned -> Triple(org.fossify.commons.R.drawable.ic_cross_vector, R.string.library_unban, BAN_COLOR)
            else -> Triple(org.fossify.commons.R.drawable.ic_plus_vector, R.string.library_add, color)
        }
        tagLike.setImageResource(picture)
        tagLike.contentDescription = getString(name)
        tagLike.applyColorFilter(tint)
        tagLike.isEnabled = !isOfficial
        tagLike.setOnClickListener { if (isBanned) unban(known.tag) else addFromLibrary(known) }
        tagMenu.setImageResource(org.fossify.commons.R.drawable.ic_minus_vector)
        tagMenu.contentDescription = getString(R.string.tag_ban)
        tagMenu.applyColorFilter(color)
        tagMenu.setOnClickListener { banFromLibrary(known) }
        if (isBanned) tagMenu.beInvisible()
        tagHolder.setOnClickListener {
            when {
                photos > 0 -> TagPhotosActivity.start(this@TagManagerActivity, known.tag)
                isBanned && known.tag !in bannedKnown -> toast(R.string.library_banned_own, android.widget.Toast.LENGTH_LONG)
                isBanned -> banAs(known.tag) { reload() }
                else -> toast(R.string.library_no_photos)
            }
        }
    }

    companion object {
        private const val SEARCHED = "searched"
        private const val FILES_TIME = 60_000L

        fun toAccept(context: android.content.Context, tags: List<String>) =
            android.content.Intent(context, TagManagerActivity::class.java).putExtra(SEARCHED, tags.toTypedArray())

        private const val MADE_COLOR = 0xFF43A047.toInt()
        const val ACCEPT_COLOR = 0xFF66BB6A.toInt()
        const val BAN_COLOR = 0xFFE57373.toInt()
    }
}
