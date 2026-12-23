package org.fossify.gallery.extras

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.internalStoragePath
import org.fossify.commons.extensions.sdCardPath
import org.fossify.commons.helpers.SORT_BY_NAME
import org.fossify.commons.helpers.SORT_USE_NUMERIC_VALUE
import org.fossify.commons.helpers.VIEW_TYPE_GRID
import org.fossify.gallery.helpers.getDefaultFileFilter
import org.fossify.commons.views.MySearchMenu
import org.fossify.gallery.R
import org.fossify.gallery.databinding.GalleryBottomBarBinding
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extras.FolderTree.isInside
import org.fossify.gallery.helpers.FOLDER_STYLE_ROUNDED_CORNERS

/** Sent back through the opened folders until the one that shows [GO_TO] is on top. */
const val RESULT_GO_TO = 77
const val GO_TO = "go_to"

/** Dark, without accents. Applied once, colors can still be changed in the settings afterwards. */
fun applyDarkLook(context: Context) {
    val config = context.config
    if (!config.wereMenusSimplified) {
        // the menus for these are gone, so nothing may stay switched on
        config.wereMenusSimplified = true
        config.showAll = false
        config.displayFileNames = false
        config.defaultFolder = ""
        config.pinnedFolders = emptySet()
        config.filterMedia = getDefaultFileFilter()
        config.viewTypeFolders = VIEW_TYPE_GRID
        config.viewTypeFiles = VIEW_TYPE_GRID
    }
    if (config.wasDarkLookApplied) return
    config.wasDarkLookApplied = true
    config.isGlobalThemeEnabled = false
    config.isSystemThemeEnabled = false
    config.backgroundColor = 0xFF0D0D0D.toInt()
    config.textColor = 0xFFF2F2F2.toInt()
    config.primaryColor = 0xFFE6E6E6.toInt()
    config.accentColor = 0xFFE6E6E6.toInt()
    config.folderStyle = FOLDER_STYLE_ROUNDED_CORNERS
    config.dirColumnCnt = 3
    config.thumbnailSpacing = 4
    // "Part 2" before "Part 10"
    if (config.directorySorting and SORT_BY_NAME != 0) {
        config.directorySorting = config.directorySorting or SORT_USE_NUMERIC_VALUE
    }
}

/** Folders above [path], outermost first, as names with their paths. */
fun ancestorsOf(path: String, roots: List<String>): List<Pair<String, String>> {
    val root = roots.filter { it.isNotEmpty() && path.isInside(it) }.maxByOrNull { it.length } ?: return emptyList()
    val names = path.drop(root.length).split('/').filter { it.isNotEmpty() }
    return names.indices.toList().dropLast(1).map { i -> names[i] to "$root/${names.take(i + 1).joinToString("/")}" }
}

/** Turns the search field into a plain title with the path of parent folders under it. */
class TitleBar(private val menu: MySearchMenu, private val goTo: (String) -> Unit) {
    private val activity = menu.context as Activity
    private val title = TextView(activity).apply {
        id = R.id.gallery_title
        textSize = 24f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
    }
    private val path = LinearLayout(activity)
    private val pathScroll = HorizontalScrollView(activity).apply {
        isHorizontalScrollBarEnabled = false
        addView(path)
    }
    private val margin = activity.resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)

    init {
        with(menu.binding) {
            topToolbarSearch.beGone()
            val place = RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            place.addRule(RelativeLayout.START_OF, topToolbar.id)
            place.addRule(RelativeLayout.END_OF, topToolbarSearchIcon.id)
            place.marginStart = margin / 2
            toolbarContainer.addView(title, place)
            searchBarContainer.setPadding(margin / 2, 0, 0, 0)
            topToolbarSearchIcon.setPadding(margin / 2, 0, margin / 4, 0)
        }
        path.setPadding(margin, 0, margin, margin / 2)
        menu.addView(pathScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    fun show(name: String, folder: String, hasArrow: Boolean) {
        val text = activity.getProperTextColor()
        menu.binding.toolbarContainer.background = null
        menu.binding.topToolbarSearchIcon.beVisibleIf(hasArrow)
        title.text = name
        title.setTextColor(text)

        val above = ancestorsOf(folder, listOf(activity.internalStoragePath, activity.sdCardPath))
        path.removeAllViews()
        above.forEach { (label, target) ->
            path.addView(TextView(activity).apply {
                this.text = "$label  ›  "
                textSize = 14f
                setTextColor(text.adjustAlpha(0.7f))
                minHeight = margin * 2
                gravity = Gravity.CENTER_VERTICAL
                setOnClickListener { goTo(target) }
            })
        }
        pathScroll.beVisibleIf(above.isNotEmpty())
        pathScroll.post { pathScroll.fullScroll(HorizontalScrollView.FOCUS_RIGHT) }
    }
}

/** The first icon swaps between the folders and all photos with tags. */
fun GalleryBottomBarBinding.setup(activity: Activity, isTagView: Boolean = false, swap: () -> Unit) {
    val color = activity.getProperTextColor()
    root.setBackgroundColor(activity.getProperBackgroundColor())
    barHome.applyColorFilter(color)
    barHome.setImageResource(if (isTagView) R.drawable.ic_folders_vector else R.drawable.ic_photo_plain_vector)
    val name = activity.getString(if (isTagView) R.string.view_folders else R.string.view_tags)
    barHome.contentDescription = name
    androidx.appcompat.widget.TooltipCompat.setTooltipText(barHome, name)
    listOf(barFeed, barTags, barAgent).forEach { it.applyColorFilter(color.adjustAlpha(0.65f)) }
    barHome.setOnClickListener { swap() }
    barFeed.setOnClickListener { activity.startActivity(android.content.Intent(activity, FeedActivity::class.java)) }
    barAgent.setOnClickListener { activity.startActivity(android.content.Intent(activity, AgentNotesActivity::class.java)) }
    barTags.setOnClickListener { activity.startActivity(android.content.Intent(activity, TagManagerActivity::class.java)) }
}
