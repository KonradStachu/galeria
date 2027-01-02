package org.fossify.gallery.extras

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.google.android.material.progressindicator.LinearProgressIndicator
import org.fossify.commons.dialogs.RadioGroupDialog
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.toast
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.models.RadioItem
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import org.fossify.gallery.extensions.config

const val GREEN = 0xFF2E7D32.toInt()

fun describe(context: Context, state: Agent.State): String = if (Agent.isStopping && state.isBusy) context.getString(R.string.agent_stopping) else when (state.phase) {
    Agent.Phase.IDLE -> ""
    Agent.Phase.LOOKING -> when {
        state.total == 0 -> context.getString(R.string.agent_preparing)
        state.secondsLeft < 0 -> context.getString(R.string.agent_looking, state.done, state.total)
        else -> context.getString(R.string.agent_looking_left, state.done, state.total, state.secondsLeft / 3600, state.secondsLeft / 60 % 60)
    }
    Agent.Phase.TAGGING -> if (state.isLearning) context.getString(R.string.agent_learning, state.done, state.total) else context.getString(R.string.agent_tagging)
    Agent.Phase.DONE -> state.sorted?.let { found ->
        if (found.isCheck) {
            context.getString(R.string.check_folder_done, found.seen, found.matches.size)
        } else {
            context.getString(R.string.sort_done, found.matches.count { it.folder != null }, found.matches.size)
        }
    } ?: state.comics?.let {
        listOfNotNull(
            context.getString(R.string.comics_done, it.comics, it.tags), it.secondsEach.takeIf { one -> one > 0 }?.let { one -> context.getString(R.string.comics_pace, one / 60, one % 60) },
            it.failed.takeIf { bad -> bad > 0 }?.let { bad -> context.getString(R.string.comics_failed, bad) },
            it.refused.takeIf { names -> names.isNotEmpty() }?.let { names -> context.getString(R.string.comics_refused, names.size, names.joinToString()) }
        ).joinToString("\n")
    } ?: state.stories?.let {
        listOfNotNull(
            if (it.stories.isNotEmpty()) context.getString(R.string.agent_stories_done, it.stories.size, it.seen) else if (it.more.isEmpty()) context.getString(R.string.agent_stories_none, it.seen) else null,
            it.more.takeIf { more -> more.isNotEmpty() }?.let { more -> context.getString(R.string.agent_more_done, more.size, more.sumOf { one -> one.photos.size }) }
        ).joinToString("\n")
    } ?: state.expanded?.let { result ->
        listOfNotNull(
            result.found.filter { it.cnt == 0 }.takeIf { it.isNotEmpty() }?.let { none ->
                context.getString(if (result.isWhole) R.string.agent_expand_none else R.string.agent_expand_stopped, none.joinToString(", ") { it.tag })
            },
            result.found.filter { it.cnt > 0 }.takeIf { it.isNotEmpty() }?.let { list -> context.getString(R.string.agent_expanded, list.joinToString(", ") { "${it.tag} (${it.cnt})" }) },
            result.strangers.takeIf { it.isNotEmpty() }?.let { context.getString(R.string.agent_expand_strangers, TagRule.MIN_EXAMPLES, it.joinToString(", ")) }
        ).joinToString("\n")
    } ?: state.checkedTags?.let { context.getString(R.string.check_tags_done, it.seen, it.doubts.size) } ?: state.report?.let { context.getString(R.string.agent_done, it.tags, it.photos) }.orEmpty()
    Agent.Phase.FAILED -> context.getString(R.string.agent_failed, state.error)
}

/** The only place where the agent is started. */
class AgentActivity : ExtrasListActivity() {
    private class Card(val view: LinearLayout, val icon: ImageView, val title: MyTextView, val text: MyTextView)

    private val timer = Handler(Looper.getMainLooper())
    private lateinit var status: MyTextView
    private lateinit var progress: LinearProgressIndicator
    private lateinit var tags: Card
    private lateinit var folders: Card
    private lateinit var checkTags: Card
    private lateinit var checkFolders: Card
    private lateinit var recipes: Card
    private lateinit var stories: Card
    private lateinit var expand: Card
    private lateinit var analyze: Card
    private lateinit var comics: Card
    private lateinit var names: Card
    private var proposedNames = 0
    private lateinit var oneSwitch: com.google.android.material.materialswitch.MaterialSwitch
    private var looked = -1
    private var wasTagging = false
    private lateinit var one: Card

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.setTitle(R.string.agent)
        bellMenu = binding.extrasToolbar.menu
        binding.extrasToolbar.menu.add(0, R.id.ai_info, 100, R.string.ai_info).setOnMenuItemClickListener {
            startActivity(android.content.Intent(this, AgentInfoActivity::class.java))
            true
        }
        listOf(R.id.comics_kinds to PlotModelActivity::class.java, R.id.agent_comic_names to ComicNamesActivity::class.java).forEachIndexed { i, (itsId, screen) ->
            binding.extrasToolbar.menu.add(0, itsId, 101 + i, if (i == 0) R.string.comics_which_model else R.string.comic_names).setOnMenuItemClickListener {
                startActivity(android.content.Intent(this, screen))
                true
            }
        }
        binding.extrasList.beGone()
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        status = MyTextView(this).apply {
            id = R.id.agent_status
            textSize = 16f
        }
        progress = LinearProgressIndicator(this).apply { beGone() }
        tags = card(R.id.agent_tags, R.drawable.ic_tag_vector, R.string.agent_assign_tags, R.string.agent_assign_tags_help) {
            AgentPickActivity.start(this, Agent.Job.TAGS)
        }
        folders = card(R.id.agent_folders, R.drawable.ic_folders_vector, R.string.agent_assign_folder, R.string.agent_assign_folder_help) {
            AgentPickActivity.start(this, Agent.Job.SORT)
        }
        checkTags = card(R.id.agent_check_tags, R.drawable.ic_tag_check_vector, R.string.agent_check_tags, R.string.agent_check_tags_help) {
            AgentPickActivity.start(this, Agent.Job.CHECK_TAGS)
        }
        checkFolders = card(R.id.agent_check_folder, R.drawable.ic_folder_check_vector, R.string.agent_check_folder, R.string.agent_check_folder_help) {
            AgentPickActivity.start(this, Agent.Job.CHECK_FOLDER)
        }
        expand = card(R.id.agent_expand, R.drawable.ic_tag_search_vector, R.string.agent_expand, R.string.agent_expand_help) {
            startActivity(android.content.Intent(this, ExpandTagsActivity::class.java))
        }
        recipes = card(R.id.agent_recipes, R.drawable.ic_tag_parts_vector, R.string.agent_recipes, R.string.agent_recipes_help) {
            startActivity(android.content.Intent(this, RecipeSuggestActivity::class.java))
        }
        stories = card(R.id.agent_stories, R.drawable.ic_story_vector, R.string.agent_stories, R.string.agent_stories_help) {
            AgentPickActivity.start(this, Agent.Job.STORIES)
        }
        comics = card(R.id.agent_comics, R.drawable.ic_comic_vector, R.string.agent_comics, R.string.agent_comics_help) {
            load({ (PlotModel.ready(this) != null) to PlotModel.isInDownloads(this) }) { (isReady, isInDownloads) ->
                if (!isReady) startActivity(android.content.Intent(this, PlotModelActivity::class.java))
                else if (isInDownloads && !config.keepsPlotModel) askToMove()
                else AgentPickActivity.start(this, Agent.Job.COMICS)
            }
        }
        names = card(R.id.agent_comic_names, R.drawable.ic_comic_vector, R.string.comic_names, R.string.comic_names_none) {
            startActivity(android.content.Intent(this, ComicNamesActivity::class.java))
        }
        one = card(R.id.agent_one_character, R.drawable.ic_agent_plain_vector, R.string.one_character, R.string.one_character_help) { oneSwitch.toggle() }
        oneSwitch = com.google.android.material.materialswitch.MaterialSwitch(this).apply {
            id = R.id.agent_one_character_switch
            contentDescription = getString(R.string.one_character)
            isChecked = config.oneCharacter
            setOnCheckedChangeListener { _, isOn -> config.oneCharacter = isOn }
        }
        one.view.addView(oneSwitch, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = margin / 2 })
        analyze = card(R.id.agent_analyze, R.drawable.ic_agent_plain_vector, R.string.agent_analyze, R.string.agent_analyze_first, ::chooseAnalysis)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(margin, margin / 2, margin, margin)
            listOf(status, progress, tags.view, expand.view, folders.view, checkTags.view, checkFolders.view, recipes.view, stories.view, comics.view, names.view, analyze.view, one.view).forEach {
                addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = margin })
            }
        }
        (binding.extrasList.parent as FrameLayout).addView(ScrollView(this).apply { addView(content) }, 0)
        binding.extrasButton.setText(R.string.agent_stop)
        binding.extrasButton.setOnClickListener {
            Agent.stop()
            binding.extrasButton.isEnabled = false
            status.text = describe(this, Agent.state)
        }
    }

    private fun card(cardId: Int, picture: Int, name: Int, help: Int, action: () -> Unit): Card {
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        val icon = ImageView(this).apply { setImageResource(picture) }
        val title = MyTextView(this).apply {
            setText(name)
            textSize = 18f
        }
        val text = MyTextView(this).apply {
            setText(help)
            alpha = 0.75f
        }
        val words = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(title)
            addView(text)
        }
        val view = LinearLayout(this).apply {
            id = cardId
            gravity = Gravity.CENTER_VERTICAL
            setPadding(margin, margin, margin, margin)
            addView(icon, LinearLayout.LayoutParams(margin * 2, margin * 2).apply { marginEnd = margin })
            addView(words, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            setOnClickListener { action() }
        }
        return Card(view, icon, title, text)
    }

    private fun paint(card: Card, isEnabled: Boolean, isGreen: Boolean = false) {
        val ink = getProperTextColor()
        card.view.background = GradientDrawable().apply {
            cornerRadius = 16 * resources.displayMetrics.density
            setColor(if (isGreen) GREEN else ink.adjustAlpha(0.08f))
        }
        card.view.isEnabled = isEnabled
        card.view.alpha = if (isEnabled) 1f else 0.35f
        card.icon.applyColorFilter(ink)
        card.title.setTextColor(ink)
        card.text.setTextColor(ink)
    }

    /** Asked until the answer is no. */
    private fun askToMove() {
        val question = getString(R.string.comics_move_question, AutoBackup.folder(this).path.substringAfter("/0/"))
        getAlertDialogBuilder().setMessage(question)
            .setPositiveButton(R.string.comics_move) { _, _ ->
                load({ PlotModel.move(this) }) { isMoved ->
                    toast(if (isMoved) R.string.comics_moved else R.string.comics_not_moved, android.widget.Toast.LENGTH_LONG)
                    AgentPickActivity.start(this, Agent.Job.COMICS)
                }
            }
            .setNegativeButton(R.string.comics_keep) { _, _ ->
                config.keepsPlotModel = true
                AgentPickActivity.start(this, Agent.Job.COMICS)
            }
            .show()
    }

    private fun chooseAnalysis() {
        if (!config.wasGalleryAnalyzed) {
            Agent.startFor(this, null, Agent.Job.ANALYZE, ::refresh)
            return
        }
        val items = arrayListOf(RadioItem(0, getString(R.string.agent_analyze_all)), RadioItem(1, getString(R.string.agent_analyze_folder)))
        RadioGroupDialog(this, items, -1, R.string.agent_analyze) {
            if (it == 0) Agent.startFor(this, null, Agent.Job.ANALYZE, ::refresh) else AgentPickActivity.start(this, Agent.Job.ANALYZE)
        }
    }

    override fun onResume() {
        super.onResume()
        load({ Extras.dao(this).lookedAt().size to ComicNames.proposals(this).size }) { (count, proposed) ->
            looked = count
            proposedNames = proposed
            refresh()
        }
        tick()
    }

    override fun onPause() {
        super.onPause()
        timer.removeCallbacksAndMessages(null)
    }

    override fun agentStateChanged() {
        refresh()
        if (!Agent.state.isBusy && Agent.state.comics != null) load({ ComicNames.proposals(this).size }) {
            proposedNames = it
            refresh()
        }
    }

    private fun tick() {
        refresh()
        timer.postDelayed(::tick, 500)
    }

    private fun refresh() {
        val state = Agent.state
        val isReady = config.wasGalleryAnalyzed
        listOf(tags, folders, checkTags, checkFolders, recipes, stories, expand, comics, names).forEach { paint(it, isReady && !state.isBusy) }
        names.view.beVisibleIf(proposedNames > 0)
        names.text.text = resources.getQuantityString(R.plurals.comic_names_waiting, proposedNames, proposedNames)
        paint(one, !state.isBusy)
        oneSwitch.isEnabled = !state.isBusy
        paint(analyze, !state.isBusy, isGreen = !isReady && !state.isBusy)
        analyze.text.setText(if (isReady) R.string.agent_analyze_again else R.string.agent_analyze_first)

        progress.beVisibleIf(state.isBusy)
        binding.extrasButton.beVisibleIf(state.isBusy)
        // a second look at some photos can be stopped as well
        if (wasTagging && state.phase == Agent.Phase.LOOKING) binding.extrasButton.isEnabled = true
        wasTagging = state.phase == Agent.Phase.TAGGING
        if (state.phase == Agent.Phase.TAGGING) binding.extrasButton.isEnabled = false else if (!state.isBusy) binding.extrasButton.isEnabled = true
        if (state.isBusy) {
            val isUnknown = state.total == 0 || state.phase == Agent.Phase.TAGGING && !state.isLearning
            if (progress.isIndeterminate != isUnknown) {
                // the view refuses to switch while it is shown
                progress.beGone()
                progress.isIndeterminate = isUnknown
                progress.beVisible()
            }
            progress.max = state.total.coerceAtLeast(1) * Agent.STEPS
            if (!isUnknown) progress.progress = state.steps
        }
        status.text = when {
            state.isBusy -> "${describe(this, state)}\n${getString(if (Agent.job == Agent.Job.TAGS || Agent.job == Agent.Job.ANALYZE) R.string.agent_busy_hint else R.string.agent_busy_short)}"
            state.phase != Agent.Phase.IDLE -> describe(this, state)
            !isReady && looked > 0 -> getString(R.string.agent_unfinished, looked)
            !isReady -> getString(R.string.agent_start_here)
            else -> ""
        }
        status.beVisibleIf(status.text.isNotEmpty())
    }
}
