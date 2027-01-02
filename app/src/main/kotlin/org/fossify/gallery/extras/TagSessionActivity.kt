package org.fossify.gallery.extras

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.ViewGroup
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getFilenameFromPath
import org.fossify.commons.extensions.getParentPath
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.handleDeletePasswordProtection
import org.fossify.commons.extensions.hideKeyboard
import org.fossify.commons.extensions.isVideoFast
import org.fossify.commons.extensions.rescanPaths
import org.fossify.commons.extensions.toast
import org.fossify.commons.extensions.updateTextColors
import org.fossify.commons.extensions.viewBinding
import org.fossify.commons.helpers.NavigationIcon
import org.fossify.commons.models.FileDirItem
import org.fossify.gallery.R
import org.fossify.gallery.activities.SimpleActivity
import org.fossify.gallery.activities.ViewPagerActivity
import org.fossify.gallery.databinding.ActivityTagSessionBinding
import org.fossify.gallery.databinding.DialogTagsBinding
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.fixDateTaken
import org.fossify.gallery.extensions.handleMediaManagementPrompt
import org.fossify.gallery.extensions.tryCopyMoveFilesTo
import org.fossify.gallery.extensions.updateFavoritePaths
import org.fossify.gallery.extras.FolderTree.isInside
import org.fossify.gallery.helpers.DIRECTORY
import org.fossify.gallery.helpers.MediaFetcher
import org.fossify.gallery.helpers.PATH
import java.io.File

/**
 * Goes through a folder photo by photo: look, correct the tags, approve, next. Only photos approved here count as done, no matter
 * how many tags they have. Progress is kept by the content of the photo, so it survives moving and renaming.
 *
 * With [NEW_GUESSES] it shows only approved photos that got tags from the agent since. Approving makes all guesses own tags, so
 * any guess on such a photo is a new one.
 */
class TagSessionActivity : SimpleActivity() {
    private class Item(val path: String, val key: String)

    private val binding by viewBinding(ActivityTagSessionBinding::inflate)
    private val folder by lazy { intent.getStringExtra(DIRECTORY)!! }

    private val isAboutGuesses by lazy { intent.getBooleanExtra(NEW_GUESSES, false) }

    private var items = ArrayList<Item>()
    private val done = HashSet<String>()

    // still to be shown in this round
    private val left = HashSet<String>()
    private val shownBefore = ArrayList<String>()
    private var at = -1
    private var current: Item? = null
    private var editor: TagsEditor? = null
    private var isBusy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        setupEdgeToEdge(padTopSystem = listOf(binding.sessionAppbar), padBottomImeAndSystem = listOf(binding.sessionHolder))
        binding.sessionToolbar.title = folder.getFilenameFromPath()
        binding.sessionApprove.setOnClickListener { approve() }
        binding.sessionSkip.setOnClickListener { if (!isBusy) next(isSkipping = true) }
        binding.sessionPrevious.setOnClickListener { previous() }
        binding.sessionMove.setOnClickListener { move() }
        binding.sessionPhoto.setOnClickListener { enlarge() }
        binding.sessionClose.setOnClickListener { finish() }
        binding.sessionAgain.setOnClickListener {
            left.addAll(items.map { it.key })
            at = -1
            next()
        }
        load({
            val list = photos()
            val keys = Extras.index(this, list)
            val reviewed = Extras.dao(this).reviewed().mapTo(HashSet()) { it.ckey }
            // a file that cannot be read has no key
            val all = list.mapNotNull { path -> keys[path]?.let { Item(path, it) } }
            if (isAboutGuesses) {
                val guessed = Extras.dao(this).agentTags().mapTo(HashSet()) { it.ckey }
                all.filter { it.key in reviewed && it.key in guessed } to HashSet<String>()
            } else {
                all to reviewed
            }
        }) { (list, reviewed) ->
            items = ArrayList(list)
            done.addAll(reviewed)
            left.addAll(list.map { it.key }.filter { it !in reviewed })
            next()
        }
    }

    override fun onResume() {
        super.onResume()
        setupTopAppBar(binding.sessionAppbar, NavigationIcon.Arrow, topBarColor = getProperBackgroundColor())
        updateTextColors(binding.sessionHolder)
        val text = getProperTextColor()
        listOf(binding.sessionPrevious, binding.sessionMove).forEach { it.applyColorFilter(text) }
        listOf(binding.sessionSkip, binding.sessionAgain).forEach { it.setTextColor(text) }
        listOf(binding.sessionApprove, binding.sessionClose).forEach {
            it.backgroundTintList = ColorStateList.valueOf(GREEN)
            it.setTextColor(0xFFFFFFFF.toInt())
        }
    }

    /** In the order of the folder, its subfolders after it. */
    private fun photos(): List<String> {
        val byFolder = Extras.visibleMedia(this, folder, withVideos = true).groupBy { it.parentPath }
        return byFolder.keys.sortedWith(compareBy({ !it.equals(folder, true) }, { it.lowercase() })).flatMap { path ->
            val media = ArrayList(byFolder.getValue(path))
            MediaFetcher(this).sortMedia(media, config.getFolderSorting(path))
            Folders.arrange(this, path, media)
            media.map { it.path }
        }
    }

    private fun showCount() {
        val ready = items.count { it.key in done }
        binding.sessionCount.text = getString(if (isAboutGuesses) R.string.tag_guesses_count else R.string.tag_session_count, ready, items.size)
        binding.sessionProgress.max = maxOf(1, items.size)
        binding.sessionProgress.setProgressCompat(ready, false)
    }

    /** After the last photo it starts over with those that were skipped. */
    private fun next(isSkipping: Boolean = false) {
        val here = current
        val index = (1..items.size).map { (at + it) % items.size }.firstOrNull { items[it].key in left }
        if (index == null) {
            showFinished()
            return
        }
        if (isSkipping && items[index] === here) {
            toast(R.string.tag_session_last)
            return
        }
        here?.let { shownBefore.add(it.key) }
        show(index)
    }

    private fun previous() {
        if (isBusy) return
        while (shownBefore.isNotEmpty()) {
            val key = shownBefore.removeAt(shownBefore.lastIndex)
            // one moved out of this folder is gone from here
            val index = items.indexOfFirst { it.key == key }
            if (index != -1) return show(index)
        }
        toast(R.string.tag_session_first)
    }

    private fun show(index: Int) {
        at = index
        val item = items[index]
        current = item
        showCount()
        binding.sessionFinished.beGone()
        binding.sessionPhotoHolder.beVisible()
        binding.sessionPhoto.contentDescription = item.path.getFilenameFromPath()
        binding.sessionPhoto.showPhoto(item.path)
        hideKeyboard()
        isBusy = true
        val tags = DialogTagsBinding.inflate(layoutInflater)
        editor = TagsEditor(this, tags, listOf(item.path), isApproving = true) {
            isBusy = false
            binding.sessionTags.removeAllViews()
            binding.sessionTags.addView(tags.root, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
    }

    private fun showFinished() {
        current = null
        editor = null
        showCount()
        hideKeyboard()
        binding.sessionPhotoHolder.beGone()
        binding.sessionFinished.beVisible()
        binding.sessionFinishedText.setText(
            when {
                isAboutGuesses -> R.string.tag_guesses_finished
                items.isEmpty() -> R.string.tag_session_empty
                else -> R.string.tag_session_finished
            }
        )
        binding.sessionAgain.beVisibleIf(items.isNotEmpty() && !isAboutGuesses)
    }

    private fun approve() {
        val item = current ?: return
        val (add, remove) = editor?.takeIf { !isBusy }?.changes() ?: return
        val fresh = editor?.fresh(add)
        isBusy = true
        load({
            fresh?.save(this)
            if (add.isNotEmpty() || remove.isNotEmpty()) Extras.changeTags(this, listOf(item.path), add, remove)
            val dao = Extras.dao(this)
            dao.putReviewed(listOf(Reviewed(item.key, System.currentTimeMillis())))
            // it was also seen in its folder and left there
            dao.putPlaced(listOf(Placed(item.key)))
        }) {
            isBusy = false
            done.add(item.key)
            left.remove(item.key)
            next()
        }
    }

    private fun move() {
        val item = current ?: return
        if (isBusy) return
        handleDeletePasswordProtection {
            handleMediaManagementPrompt {
                val file = arrayListOf(FileDirItem(item.path, item.path.getFilenameFromPath()))
                tryCopyMoveFilesTo(file, false) { target ->
                    config.tempFolderPath = ""
                    updateFavoritePaths(file, target)
                    runOnUiThread { moved(item, target) }
                }
            }
        }
    }

    /** The photo stays on the screen, its tags are still to be approved. It then counts as done in its new folder. */
    private fun moved(item: Item, target: String) {
        load({
            // another file of that name may have been there, then this one has a new name
            val same = File(target, item.path.getFilenameFromPath())
            val path = if (File(item.path).exists()) null else {
                (listOf(same) + File(target).listFiles().orEmpty()).firstOrNull { it.isFile && contentKey(it) == item.key }?.path
            }
            if (path != null) Extras.index(this, listOf(path))
            path
        }) { path ->
            if (path == null || current !== item) return@load
            rescanPaths(arrayListOf(path)) { fixDateTaken(arrayListOf(path), false) }
            val now = Item(path, item.key)
            current = now
            val index = items.indexOf(item)
            if (path.isInside(folder)) {
                items[index] = now
            } else {
                items.removeAt(index)
                at = index - 1
            }
            showCount()
            toast(getString(R.string.tag_session_moved, path.getParentPath().getFilenameFromPath()))
        }
    }

    private fun enlarge() {
        val path = current?.path ?: return
        if (path.isVideoFast()) {
            startActivity(Intent(this, ViewPagerActivity::class.java).putExtra(PATH, path))
        } else {
            // the tags can be changed right under the photo, where they are not written before the approval
            PeekDialog(this, listOf(path), 0, canChangeTags = false, canOpen = true).show()
        }
    }

    companion object {
        private const val NEW_GUESSES = "new_guesses"

        fun start(context: Context, folder: String, newGuesses: Boolean = false) = context.startActivity(
            Intent(context, TagSessionActivity::class.java).putExtra(DIRECTORY, folder).putExtra(NEW_GUESSES, newGuesses)
        )
    }
}
