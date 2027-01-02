package org.fossify.gallery.extras

import android.app.Activity
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Environment
import android.os.Looper
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import androidx.viewpager.widget.ViewPager
import org.fossify.gallery.R
import org.fossify.gallery.activities.MainActivity
import org.fossify.gallery.activities.MediaActivity
import org.fossify.gallery.databases.GalleryDatabase
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.createDirectoryFromMedia
import org.fossify.gallery.extensions.directoryDB
import org.fossify.commons.helpers.FAVORITES
import org.fossify.gallery.extensions.favoritesDB
import org.fossify.gallery.extensions.mediaDB
import org.fossify.gallery.extensions.updateFavorite
import org.fossify.gallery.helpers.DIRECTORY
import org.fossify.gallery.helpers.SKIP_AUTHENTICATION
import org.fossify.gallery.models.Directory
import org.fossify.gallery.models.Medium
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowEnvironment
import java.io.File
import java.util.concurrent.Executors

/** Runs the real screens on a simulated Android with real files. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [ScreensTest.AllFilesAllowed::class, ScreensTest.NoNativeWebp::class, ScreensTest.PlainGlide::class],
    instrumentedPackages = ["com.bumptech.glide"], application = ScreensTest.TestApp::class, qualifiers = "pl-w393dp-h851dp-xxhdpi")
class ScreensTest {
    // the real App sets up Picasso once per process, which cannot be repeated for every test
    class TestApp : org.fossify.commons.FossifyApp() {
        override val isAppLockFeatureAvailable = true
    }

    @Implements(Environment::class)
    class AllFilesAllowed : ShadowEnvironment() {
        companion object {
            @JvmStatic
            @Implementation
            fun isExternalStorageManager() = true
        }
    }

    // its native library exists only for phones
    @Implements(com.bumptech.glide.integration.webp.WebpBitmapFactory::class)
    class NoNativeWebp {
        companion object {
            @JvmStatic
            @Implementation
            fun __staticInitializer__() = Unit
        }
    }

    // the same for JPEG XL and AVIF
    @Implements(className = "com.bumptech.glide.GeneratedAppGlideModuleImpl")
    class PlainGlide {
        @Implementation
        @Suppress("UNUSED_PARAMETER")
        fun registerComponents(context: Context, glide: com.bumptech.glide.Glide, registry: com.bumptech.glide.Registry) = Unit
    }

    /** Stands in for the system list of media files. */
    class FakeMediaStore : ContentProvider() {
        override fun onCreate() = true
        override fun getType(uri: Uri) = null
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor {
            val columns = projection ?: arrayOf(MediaStore.Images.Media.DATA)
            val cursor = MatrixCursor(columns)
            if (selection?.contains("title", true) == true) return cursor
            files().forEachIndexed { i, file ->
                cursor.addRow(columns.map {
                    when (it) {
                        MediaStore.Images.Media.DATA -> file.path
                        MediaStore.Images.Media.DISPLAY_NAME -> file.name
                        MediaStore.Images.Media._ID -> i + 1L
                        MediaStore.Images.Media.SIZE -> file.length()
                        MediaStore.Images.Media.DATE_MODIFIED -> file.lastModified() / 1000
                        else -> file.lastModified()
                    }
                }.toTypedArray())
            }
            return cursor
        }

        companion object {
            fun files() = Environment.getExternalStorageDirectory().walk().filter { it.extension == "png" }.sortedBy { it.path }.toList()
        }
    }

    private val app: Context get() = ApplicationProvider.getApplicationContext()
    private val dcim get() = File(Environment.getExternalStorageDirectory(), "DCIM")
    private val controllers = ArrayList<ActivityController<*>>()

    @Before
    fun setUp() {
        Robolectric.buildContentProvider(FakeMediaStore::class.java).create("media")
        shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).grantPermissions(
            "android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO", "android.permission.ACCESS_MEDIA_LOCATION",
            "android.permission.READ_MEDIA_VISUAL_USER_SELECTED", "android.permission.READ_EXTERNAL_STORAGE", "android.permission.WRITE_EXTERNAL_STORAGE"
        )
        app.config.appRunCount = 5
        // files made here one after another have dates that say nothing
        app.config.usualComicOrder = ComicOrder.AUTO
        // the simulated gallery is small
        Agent.leastPhotos = 1
        Upkeep.isOn = false
        applyDarkLook(app)
        app.config.avoidShowingAllFilesPrompt = true
        picture("DCIM/rynek_01.png", 1, 600, 800)
        picture("DCIM/rynek_02.png", 2, 800, 600)
        picture("DCIM/Samuraje/zbroja 1.png", 3, 600, 900)
        picture("DCIM/Samuraje/zbroja 2.png", 4, 600, 600)
        picture("DCIM/Samuraje/zbroja 10.png", 5, 600, 700)
        picture("DCIM/Ninja/cien.png", 6, 700, 700)
        picture("DCIM/Ninja/dach.png", 7, 900, 600)
        File(dcim, "Ninja/cien.png").copyTo(File(dcim, "Samuraje/kopia.png"))
        background { fillGalleryCache() }
        check(background { Extras.visibleMedia(app).size } == 8) { "the simulated phone shows ${background { org.fossify.gallery.helpers.MediaFetcher(app).getFoldersToScan() }}" }
    }

    @After
    fun tearDown() {
        controllers.reversed().forEach { runCatching { it.pause().stop().destroy() } }
        settle()
        ExtrasDatabase.closeForTests()
        AgentNotes.forgetForTests()
        TagProgress.forgetForTests()
        GalleryDatabase.destroyInstance()
        Folders.forget()
    }

    private fun picture(path: String, seed: Int, width: Int, height: Int) {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val hue = seed * 47f % 360
        val paint = Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, height.toFloat(), Color.HSVToColor(floatArrayOf(hue, .35f, .95f)), Color.HSVToColor(floatArrayOf(hue + 40, .8f, .4f)), Shader.TileMode.CLAMP)
        }
        Canvas(bitmap).apply {
            drawPaint(paint)
            drawText("$seed", width * .35f, height * .6f, Paint().apply { color = Color.WHITE; textSize = 300f })
        }
        val file = File(Environment.getExternalStorageDirectory(), path)
        file.parentFile!!.mkdirs()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        file.setLastModified(1_700_000_000_000 + seed * 1000)
    }

    private fun fillGalleryCache() {
        val files = FakeMediaStore.files()
        app.mediaDB.insertAll(files.map { Medium(null, it.name, it.path, it.parent!!, it.lastModified(), it.lastModified(), it.length(), 1, 0, false, 0L, 0L) })
        files.groupBy { it.parentFile!! }.forEach { (folder, inside) ->
            app.directoryDB.insert(Directory(null, folder.path, inside[0].path, folder.name, inside.size, 1, 1, 1, 1, 1, folder.name))
        }
    }

    private fun <T> background(work: () -> T): T = Executors.newSingleThreadExecutor().submit(work).get()

    private fun settle(ms: Long = 1500) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
    }

    /** A busy computer may need longer than usual. */
    private fun <T> waitFor(look: () -> T?): T? {
        repeat(50) {
            look()?.let { return it }
            // the simulated clock stands still on its own, and without it nothing is laid out again
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100))
            settle(100)
        }
        return null
    }

    private fun <T : Activity> open(type: Class<T>, intent: Intent = Intent(app, type)): T {
        val controller = Robolectric.buildActivity(type, intent)
        controllers.add(controller)
        controller.setup()
        settle()
        return controller.get()
    }

    private fun shoot(activity: Activity, name: String) = shoot(activity.window.decorView, name)

    private fun shoot(view: View, name: String) {
        finishAnimations(view)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val out = File(System.getProperty("java.io.tmpdir"), "shots").apply { mkdirs() }
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun finishAnimations(view: View) {
        view.clearAnimation()
        (view as? ViewGroup)?.layoutAnimation = null
        if (view is ViewGroup) (0 until view.childCount).forEach { finishAnimations(view.getChildAt(it)) }
    }

    private fun RecyclerView.Adapter<*>.actMode() = generateSequence(javaClass as Class<*>) { it.superclass }.flatMap { it.declaredFields.asSequence() }
        .first { it.type.name.endsWith("ActionMode") }.apply { isAccessible = true }.get(this) as android.view.ActionMode?

    private fun path(name: String) = File(dcim, name).path

    private fun <T : View> find(root: View, type: Class<T>, match: (T) -> Boolean): T? {
        if (type.isInstance(root) && match(type.cast(root)!!)) return type.cast(root)
        return (root as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it), type, match) } }
    }

    private fun texts(root: View): List<String> = when {
        !root.isShown -> emptyList()
        root is TextView -> listOf(root.text.toString())
        root is ViewGroup -> (0 until root.childCount).flatMap { texts(root.getChildAt(it)) }
        else -> emptyList()
    }

    private fun makeStoryAndTags() = background {
        val keys = Extras.index(app, listOf(path("rynek_02.png"), path("rynek_01.png"), path("Ninja/dach.png")))
        Extras.saveStory(app, null, "Wyprawa", listOf("rynek_02.png", "rynek_01.png", "Ninja/dach.png").map { keys.getValue(path(it)) })
        Extras.changeTags(app, listOf(path("Samuraje/zbroja 1.png")), setOf("samurai", "sword", "hood"), emptySet())
        Extras.changeTags(app, listOf(path("Samuraje/zbroja 2.png")), setOf("samurai", "hat"), emptySet())
        Extras.changeTags(app, listOf(path("Ninja/dach.png")), setOf("ninja", "sword"), emptySet())
    }

    @Test
    fun photosAreDeletedFromTheListOfStories() {
        makeStoryAndTags()
        app.config.useRecycleBin = true
        val screen = open(StoriesActivity::class.java)
        settle(1000)
        fun dialog() = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val photos = screen.findViewById<RecyclerView>(R.id.extras_list).getChildAt(0).findViewById<RecyclerView>(R.id.story_photos)
        val button = screen.findViewById<TextView>(R.id.photos_delete)
        assertTrue("nothing marked", !button.isShown && "Przytrzymaj zdjęcie, aby zaznaczyć je do usunięcia." in texts(screen.window.decorView))
        photos.getChildAt(0).performLongClick()
        settle(200)
        assertEquals("Usuń 1 zdjęcie" to true, button.text.toString() to button.isShown)
        // now a tap marks as well, and does not open the story
        photos.getChildAt(1).performClick()
        settle(200)
        assertEquals("Usuń 2 zdjęcia", button.text.toString())
        assertTrue(photos.getChildAt(0).isSelected && photos.getChildAt(1).isSelected && !photos.getChildAt(2).isSelected && shadowOf(screen).nextStartedActivity == null)
        shoot(screen, "stories_marked")
        photos.getChildAt(1).performClick()
        button.performClick()
        settle(300)
        assertTrue("${texts(dialog().window!!.decorView)}", "Przenieść to zdjęcie do kosza? Zniknie też z historii." in texts(dialog().window!!.decorView))
        // a copy of the photo keeps its place in the story, without one the story is shorter
        fun size() = background { Extras.dao(app).allStoryItems() }.size
        val first = path("rynek_02.png")
        background {
            val key = Extras.index(app, listOf(first)).getValue(first)
            File(first).copyTo(File(path("Ninja/kopia rynku.png")))
            Extras.index(app, listOf(path("Ninja/kopia rynku.png")))
            File(first).delete()
            screen.forgetInStories(setOf(key))
            assertEquals(3, Extras.dao(app).allStoryItems().size)
            File(path("Ninja/kopia rynku.png")).delete()
            screen.forgetInStories(setOf(key))
        }
        assertEquals(2, size())

        // on the full screen, but not among pages of a comic
        val story = background { Extras.dao(app).allStories() }.single().id
        RandomActivity.startStory(screen, story)
        val viewer = open(RandomActivity::class.java, shadowOf(screen).nextStartedActivity)
        settle(800)
        shoot(viewer, "story_delete")
        viewer.findViewById<View>(R.id.random_delete).let { assertTrue(it.isShown && it.hasOnClickListeners()) }
        assertEquals("1/2", viewer.findViewById<TextView>(R.id.random_title).text.toString())
        makeComics()
        RandomActivity.startComic(screen, path("komiksy/akcja/akcja1"))
        val comic = open(RandomActivity::class.java, shadowOf(screen).nextStartedActivity)
        settle(800)
        assertTrue(!comic.findViewById<View>(R.id.random_delete).isShown)
    }

    @Test
    fun appOpensTheOnlyFolderByItself() {
        val main = open(MainActivity::class.java)
        settle(2500)
        val next = shadowOf(main).nextStartedActivity
        assertNotNull("nothing opened", next)
        assertEquals(MediaActivity::class.java.name, next.component!!.className)
        assertEquals(dcim.path, next.getStringExtra(DIRECTORY))
        assertTrue(next.getBooleanExtra(IS_START_FOLDER, false))
        shoot(main, "main")
    }

    @Test
    fun appStartsInDcimAndGoingBackShowsAllFolders() {
        picture("Download/inne.png", 9, 500, 500)
        background { fillGalleryCache() }
        val main = open(MainActivity::class.java)
        settle(2500)
        assertEquals(dcim.path, shadowOf(main).nextStartedActivity.getStringExtra(DIRECTORY))
        controllers.last().pause().resume()
        settle(2000)
        assertEquals("opened again after going back", null, shadowOf(main).nextStartedActivity)
        val shown = texts(main.findViewById(R.id.directories_grid))
        assertTrue("$shown", shown.any { it.startsWith("DCIM") } && shown.any { it.startsWith("Download") } && shown.none { it.startsWith("Ninja") })
        shoot(main, "main_two")
    }

    @Test
    fun appStartsInDcimEvenWithoutPhotosOfItsOwn() {
        listOf("rynek_01.png", "rynek_02.png").forEach { File(path(it)).delete() }
        picture("Download/inne.png", 9, 500, 500)
        background {
            app.directoryDB.deleteDirPath(dcim.path)
            fillGalleryCache()
        }
        val main = open(MainActivity::class.java)
        settle(2500)
        val grid = main.findViewById<View>(R.id.directories_grid)
        assertTrue("${texts(grid)}", texts(grid).any { it.startsWith("Ninja") } && texts(grid).none { it.startsWith("Download") })
        main.onBackPressedDispatcher.onBackPressed()
        settle()
        assertTrue("${texts(grid)}", texts(grid).any { it.startsWith("Download") } && !main.isFinishing)
    }

    @Test
    fun onlyPhotoSetsCanBeShuffledAndTagged() {
        listOf("Naruto", "Bleach").forEach { picture("DCIM/Anime/$it/a.png", 11, 300, 300) }
        makeComics()
        background { Folders.types(app) }
        fun kind(name: String): Int {
            val known = background { app.directoryDB.getAll() }.firstOrNull { it.path == path(name) }
            val folder = known ?: Directory(null, path(name), "", name, 0, 1, 1, 1, 1, 1, name).also { it.containsMediaFilesDirectly = false }
            return Folders.effectiveKind(folder)
        }
        assertEquals(Folders.PHOTOS, kind("Ninja"))
        assertEquals(Folders.PHOTO_SET, kind("Anime"))
        assertEquals(Folders.COMIC_SET, kind("komiksy/akcja"))
        assertEquals(Folders.COMIC, kind("komiksy/akcja/akcja1"))
        background {
            Extras.changeTags(app, listOf(path("Ninja")), setOf("ninja", "night"), emptySet())
            assertTrue("tags of a folder are not tags of its photos", Extras.tagsOf(app, listOf(path("Ninja/cien.png"))).values.flatten().isEmpty())
            File(path("Ninja")).renameTo(File(path("Shinobi")))
            Folders.renamed(app, path("Ninja"), path("Shinobi"))
            assertEquals(setOf("ninja", "night"), Extras.tagsOf(app, listOf(path("Shinobi"))).values.flatten().map { it.tag }.toSet())
        }
        val photoOnly = setOf("Losuj zdjęcia", "Zmień Kolejność Losowo", "Tagi folderu")
        listOf("Samuraje" to dcim.path, "komiksy/akcja" to path("komiksy"), "Anime" to dcim.path).forEach { (name, parent) ->
            val screen = open(MainActivity::class.java, Intent(app, MainActivity::class.java).putExtra(MANAGE_FOLDER, parent).putExtra(SELECT_FOLDER, path(name)))
            // the simulated clock stands still on its own, and opening the menu may need a second try
            repeat(5) {
                settle(500)
                shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(200))
            }
            settle(500)
            waitFor {
                screen.findViewById<RecyclerView>(R.id.directories_grid).adapter?.actMode()?.menu
            }
            val menu = screen.findViewById<RecyclerView>(R.id.directories_grid).adapter!!.actMode()!!.menu
            val shown = (0 until menu.size()).map(menu::getItem).filter { it.isVisible }.map { it.title.toString() }
            assertTrue("$shown", "Typ folderu" in shown && shown.none { "AI" in it && it != "Przejrzyj nowe tagi AI" } && "Tagi komiksu" !in shown && shown.none { it.startsWith("Ukryj") || it.startsWith("Przypnij") })
            assertEquals("$shown", when (name) {
                "Samuraje" -> photoOnly
                "Anime" -> setOf("Tagi folderu")
                else -> emptySet<String>()
            }, photoOnly.filter { it in shown }.toSet())
            assertEquals("$shown", name == "Samuraje" || name == "Anime", "Przejrzyj nowe tagi AI" in shown)
            assertEquals("$shown", name.startsWith("komiksy"), "Tagi komiks\u00f3w w tym folderze" in shown)
            assertEquals("$shown", name == "Samuraje", "Nadaj tagi zdjęciom" in shown)
            val check = find(screen.window.decorView, View::class.java) { it.id == R.id.dir_check && it.isShown }!!
            val held = generateSequence(check.parent as View) { it.parent as? View }.firstNotNullOf { it.findViewById<TextView>(R.id.dir_name) }
            assertTrue(held.text.toString(), held.text.startsWith(File(name).name))
            shoot(screen, "hold_${File(name).name}")
        }
    }

    private fun chip(screen: Activity, name: String) =
        find(screen.window.decorView, com.google.android.material.chip.Chip::class.java) { it.isShown && it.text.contains(name) }

    private fun shownNames(screen: Activity) =
        (screen.findViewById<RecyclerView>(R.id.tags_grid).adapter as org.fossify.gallery.adapters.MediaAdapter).media.filterIsInstance<Medium>().map { it.name }

    @Test
    fun theFirstIconSwapsFoldersAndTags() {
        val folder = open(MediaActivity::class.java, Intent(app, MediaActivity::class.java).putExtra(DIRECTORY, dcim.path).putExtra(SKIP_AUTHENTICATION, true))
        folder.findViewById<View>(R.id.bar_home).performClick()
        assertEquals(TagsActivity::class.java.name, shadowOf(folder).nextStartedActivity.component!!.className)
        val tags = open(TagsActivity::class.java)
        assertEquals("all photos at first", 8, shownNames(tags).size)
        shoot(tags, "tags_all")
        assertEquals("8", tags.findViewById<TextView>(R.id.tags_count).text.toString())
        assertTrue("the keyboard must not open by itself", !tags.findViewById<View>(R.id.tags_field).hasFocus())
        tags.findViewById<View>(R.id.bar_home).performClick()
        assertTrue(tags.isFinishing)
    }

    @Test
    fun allPhotosCanBeShuffledWithStoriesKeptTogether() {
        makeStoryAndTags()
        val screen = open(TagsActivity::class.java)
        val toolbar = screen.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.extras_toolbar)
        val newest = shownNames(screen)
        val orders = (1..6).map {
            toolbar.menu.performIdentifierAction(R.id.shuffle, 0)
            settle(200)
            shownNames(screen)
        }
        assertTrue("$orders", orders.toSet().size > 3)
        (orders + listOf(newest)).forEach {
            assertEquals(8, it.toSet().size)
            val at = it.indexOf("rynek_02.png")
            assertEquals(listOf("rynek_02.png", "rynek_01.png", "dach.png"), it.subList(at, at + 3))
        }
        shoot(screen, "tags_shuffled")
        screen.findViewById<RecyclerView>(R.id.tags_grid).findViewHolderForAdapterPosition(0)!!.itemView.performClick()
        val next = shadowOf(screen).nextStartedActivity
        assertEquals("the viewer follows the shuffled order", orders.last(), next.getStringArrayListExtra("paths")!!.map { File(it).name })
        toolbar.menu.performIdentifierAction(R.id.order_newest, 0)
        settle(200)
        assertEquals(newest, shownNames(screen))
    }

    @Test
    fun agentTagsAreSeparateUntilAccepted() {
        makeStoryAndTags()
        background {
            val key = Extras.index(app, listOf(path("Ninja/cien.png"))).values.single()
            Extras.dao(app).putTags(listOf(TagRow(key, "night", TAG_FROM_AGENT)))
        }
        val screen = open(TagsActivity::class.java)
        screen.findViewById<View>(R.id.tags_arrow).performClick()
        settle(300)
        assertTrue("${texts(screen.window.decorView)}", "Tagi od AI" in texts(screen.window.decorView))
        shoot(screen, "tags_panel")
        val method = com.google.android.material.chip.Chip::class.java.getMethod("performCloseIconClick")
        method.invoke(chip(screen, "night"))
        settle(500)
        assertTrue("${texts(screen.window.decorView)}", "Tagi od AI" !in texts(screen.window.decorView))
        background {
            assertTrue("night" in Extras.dao(app).mainTags())
            assertEquals("still known as a guess on that photo", TAG_FROM_AGENT, Extras.dao(app).rowsWithTag("night").single().source)
            Extras.dao(app).renameTag("night", "dark")
            assertTrue("dark" in Extras.dao(app).mainTags() && "night" !in Extras.dao(app).mainTags())
        }
        // typing narrows the list down
        screen.findViewById<TextView>(R.id.tags_field).text = "sam"
        settle(200)
        assertTrue(chip(screen, "samurai") != null && chip(screen, "sword") == null)
        screen.onBackPressedDispatcher.onBackPressed()
        settle(300)
        assertTrue("back closes the tags first", !screen.isFinishing && chip(screen, "samurai") == null)
    }

    /** Sees "sword" as the model would, and something of its own in every photo from the Ninja folder. */
    private fun shootDialog(dialog: androidx.appcompat.app.AlertDialog, name: String) = dialog.window!!.decorView.let { view ->
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(picture))
        File("/tmp/shots/$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private class FakeEyes(private val names: List<String>, private val seen: ArrayList<String>) : Eyes {
        override fun look(path: String): Sight? {
            seen.add(File(path).name)
            if (path.endsWith("rynek_01.png")) return null
            // the folder of the simulated phone has another name every time
            val random = kotlin.random.Random(path.substringAfter("/DCIM/").hashCode())
            val isNinja = path.contains("Ninja")
            val features = FloatArray(768) { random.nextFloat() - 0.5f + if (it < 60 && isNinja) 1.5f else 0f }
            val scores = FloatArray(names.size)
            scores[names.indexOf("sword")] = if (path.contains("zbroja")) 0.9f else 0.1f
            scores[names.indexOf("armor")] = if (path.contains("zbroja")) 0.8f else 0f
            scores[names.indexOf("solo")] = 0.99f
            return Sight(features, scores)
        }

        override fun close() = Unit
    }

    @Test
    fun filmsAndGifsAreMarkedByTheAppAndNeverTeachTheAgent() {
        (1..12).forEach { picture("DCIM/Ninja/n$it.png", it, 60, 60) }
        // only the ending of the name matters here
        (1..6).forEach { File(dcim, "Ninja/ruch $it.gif").writeText("gif $it") }
        (1..2).forEach { File(dcim, "Ninja/film $it.mp4").writeText("film $it") }
        background { fillGalleryCache() }
        val gifs = (1..6).map { path("Ninja/ruch $it.gif") }
        val film = path("Ninja/film 1.mp4")
        fun tags(path: String) = background { Extras.tagsOf(app, listOf(path)).values.flatten() }.associate { it.tag to it.source }
        // the way he did it by hand before, enough to be learned if it were an ordinary tag
        background { Extras.changeTags(app, gifs, setOf("video"), emptySet()) }
        background { Extras.refresh(app) }
        assertEquals(mapOf("gif" to TAG_FROM_FILE, "video" to TAG_FROM_USER), tags(gifs[0]))
        assertEquals(mapOf("video" to TAG_FROM_FILE), tags(film))
        assertTrue(tags(path("Ninja/n1.png")).isEmpty())
        assertTrue("one of the main tags", background { Extras.dao(app).mainTags() }.containsAll(listOf("gif", "video")))

        // seen by an earlier version, so once more now, and only once
        background { Extras.dao(app).putLooks(gifs.map { Look(Extras.index(app, listOf(it)).getValue(it), ByteArray(0), "") }) }
        val seen = ArrayList<String>()
        val names = knownTags(app).map { it.name }
        fun run() = background { Agent.work(app, null, Agent.Job.ANALYZE) { FakeEyes(names, seen) } }.also { assertEquals(Agent.state.error, Agent.Phase.DONE, Agent.state.phase) }
        run()
        assertTrue("$seen", seen.containsAll(gifs.map { File(it).name } + "film 1.mp4"))
        assertTrue("${Agent.state.report!!.learned}", Agent.state.report!!.learned.isEmpty())
        (1..12).forEach { assertTrue(tags(path("Ninja/n$it.png")).keys.none { tag -> tag in FILE_TAGS }) }
        seen.clear()
        run()
        assertTrue("$seen", seen.isEmpty())

        // a "video" of his own, taken off or deleted before, kept the tag away from films
        background {
            Extras.changeTags(app, listOf(film), emptySet(), setOf("video"))
            Extras.dao(app).removeTag("video")
        }
        background { Extras.refresh(app) }
        assertEquals(mapOf("video" to TAG_FROM_FILE), tags(film))
        assertEquals(mapOf("video" to TAG_FROM_FILE), tags(path("Ninja/film 2.mp4")))
    }

    @Test
    fun holdingAPhotoWhileSelectingShowsItLarger() {
        val screen = open(MediaActivity::class.java, Intent(app, MediaActivity::class.java).putExtra(DIRECTORY, path("Samuraje")).putExtra(SKIP_AUTHENTICATION, true))
        settle(2500)
        val grid = screen.findViewById<RecyclerView>(R.id.media_grid)
        val adapter = grid.adapter as org.fossify.gallery.adapters.MediaAdapter
        fun view(at: Int) = grid.findViewHolderForAdapterPosition(at)!!.itemView
        fun name(at: Int) = (adapter.media[at] as Medium).path
        fun selected() = (0 until adapter.itemCount).filter { name(it).hashCode() in adapter.selected() }
        fun dialog() = org.robolectric.shadows.ShadowDialog.getLatestDialog() as? PeekDialog
        fun finger(action: Int, at: Int, slip: Float = 0f) {
            val target = view(at)
            val event = android.view.MotionEvent.obtain(0, 0, action, target.x + target.width / 2f + slip, target.y + target.height / 2f + slip, 0)
            grid.dispatchTouchEvent(event)
            event.recycle()
            settle(200)
        }

        view(0).performLongClick()
        finger(android.view.MotionEvent.ACTION_UP, 0)
        assertEquals("the first one is only selected", listOf(0), selected())
        background { Extras.changeTags(app, listOf(name(2)), setOf("samurai", "armor"), emptySet()) }
        assertEquals(null, dialog())

        // a finger is never quite still, and may even slip onto the photo next to it
        finger(android.view.MotionEvent.ACTION_DOWN, 3)
        view(3).performLongClick()
        finger(android.view.MotionEvent.ACTION_MOVE, 3, 3f)
        finger(android.view.MotionEvent.ACTION_MOVE, 3, -5f)
        assertTrue("a trembling finger does not close it", dialog()!!.isShowing)
        // three in a row, so the first one is right above
        assertEquals(view(0).x, view(3).x, 1f)
        finger(android.view.MotionEvent.ACTION_MOVE, 0)
        assertTrue("nor does one that slips onto the next photo", dialog()!!.isShowing)
        finger(android.view.MotionEvent.ACTION_UP, 0)
        dialog()!!.findViewById<View>(R.id.peek_outside).performClick()
        assertTrue("nor does a finger that loses touch for a moment", dialog()!!.isShowing)
        settle(800)
        val shown = dialog()!!
        assertTrue(shown.isShowing)
        assertEquals("looking does not select", listOf(0), selected())
        val pager = shown.findViewById<ViewPager>(R.id.peek_pager)
        assertEquals(3, pager.currentItem)
        assertTrue(pager.findViewWithTag<ViewGroup>(3).findViewById<android.widget.ImageView>(R.id.peek_photo).drawable != null)
        fun shownTags() = shown.findViewById<ViewGroup>(R.id.peek_tags).let { group -> (0 until group.childCount).map { (group.getChildAt(it) as TextView).text.toString() } }
        assertEquals(listOf("Brak tagów"), shownTags())
        // the next photo, chosen from there
        pager.currentItem = 2
        settle(800)
        assertEquals(listOf("armor", "samurai"), shownTags())
        shown.findViewById<View>(R.id.peek_select).performClick()
        settle(300)
        assertEquals(listOf(0, 2), selected())
        assertTrue("stays open for the next ones", shown.isShowing)
        assertEquals("Odznacz", shown.findViewById<TextView>(R.id.peek_select).text.toString())
        shown.window!!.decorView.let { view ->
            val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            screen.window.decorView.draw(Canvas(picture))
            view.draw(Canvas(picture))
            File("/tmp/shots/peek.png").apply { parentFile!!.mkdirs() }.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
        shown.findViewById<View>(R.id.peek_select).performClick()
        settle(300)
        assertEquals("Zaznacz", shown.findViewById<TextView>(R.id.peek_select).text.toString())
        pager.findViewWithTag<View>(2).performClick()
        settle(300)
        assertTrue(!shown.isShowing)
        assertEquals(listOf(0), selected())
        view(1).performClick()
        settle(300)
        assertEquals("a tap still selects", listOf(0, 1), selected())
        view(1).performClick()
        settle(300)
        assertEquals(listOf(0), selected())

        view(3).performLongClick()
        finger(android.view.MotionEvent.ACTION_UP, 3)
        dialog()!!.findViewById<View>(R.id.peek_select).performClick()
        dialog()!!.findViewById<View>(R.id.peek_cancel).performClick()
        assertTrue(!dialog()!!.isShowing)
        settle(300)
        assertEquals("chosen from the large photo", listOf(0, 3), selected())

        // from the third photo two places back
        view(3).performClick()
        settle(300)
        finger(android.view.MotionEvent.ACTION_DOWN, 3)
        view(3).performLongClick()
        val dragged = dialog()!!
        assertTrue(dragged.isShowing)
        finger(android.view.MotionEvent.ACTION_MOVE, 2)
        finger(android.view.MotionEvent.ACTION_MOVE, 1)
        finger(android.view.MotionEvent.ACTION_MOVE, 1, 2f)
        assertTrue("dragging on still selects", !dragged.isShowing)
        assertEquals(listOf(0, 1, 2, 3), selected())
        finger(android.view.MotionEvent.ACTION_UP, 1)
        view(1).performClick()
        settle(300)
        assertEquals("taps work as before", listOf(0, 2, 3), selected())
    }

    @Suppress("UNCHECKED_CAST")
    private fun org.fossify.gallery.adapters.MediaAdapter.selected() = org.fossify.commons.adapters.MyRecyclerViewAdapter::class.java
        .getDeclaredField("selectedKeys").apply { isAccessible = true }.get(this) as Set<Int>

    @Test
    fun tagsCanBeSearched() {
        background { Extras.changeTags(app, listOf(path("Ninja/dach.png")), setOf("samurai", "woman", "man", "sword"), emptySet()) }
        val screen = open(TagManagerActivity::class.java)
        settle(800)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        fun shown() = (0 until list.childCount).map { list.getChildAt(it).findViewById<TextView>(R.id.tag_name).text.toString() }
        val field = screen.findViewById<TextView>(R.id.tag_search)
        assertEquals(4, shown().size)
        assertTrue("the keyboard waits for a tap", !field.isFocused)
        field.text = "Man"
        settle(500)
        assertEquals("the beginning of a tag matters more", listOf("man", "woman"), shown())
        shoot(screen, "tag_search")
        field.text = "xyz"
        settle(500)
        assertTrue(shown().isEmpty())
        assertEquals("Nie ma takiego tagu", screen.findViewById<TextView>(R.id.extras_placeholder).let { if (it.isShown) it.text.toString() else "" })
        screen.findViewById<View>(R.id.tag_search_clear).performClick()
        settle(500)
        assertEquals(4, shown().size)
    }

    @Test
    fun aNewTagIsMadeOfOthersAndGivenByTheAgent() {
        background { Extras.changeTags(app, listOf(path("Ninja/dach.png")), setOf("human"), emptySet()) }
        val screen = open(TagManagerActivity::class.java)
        settle(800)
        fun dialog() = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        fun ok() {
            dialog().getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            settle(800)
        }
        screen.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.extras_toolbar).menu.performIdentifierAction(R.id.tag_new, 0)
        settle(300)
        settle(800)
        dialog().findViewById<TextView>(R.id.tags_input)!!.text = "Zbrojny"
        dialog().getButton(android.content.DialogInterface.BUTTON_NEUTRAL).performClick()
        settle(1500)
        fun chip(label: String) = find(dialog().window!!.decorView, com.google.android.material.chip.Chip::class.java) { it.text.toString() == label }
        fun field() = dialog().findViewById<TextView>(R.id.tags_input)!!
        fun type(text: String) {
            field().text = text
            settle(300)
        }
        fun press(id: Int) {
            dialog().findViewById<View>(id)!!.performClick()
            settle(300)
        }
        fun summary() = dialog().findViewById<TextView>(R.id.tags_partial)!!.text.toString().substringBefore("\n")
        assertTrue("own tags are offered at once", chip("human") != null)
        // typed, a space ends the rule
        type("sword/bow (weapon) ")
        assertEquals("zbrojny = sword / bow (weapon)", summary())
        type("japanese ")
        assertEquals("inside a longer name it does not", "japanese ", field().text.toString())
        type("-european armour  ")
        assertEquals("nobody knows it", "-european armor", field().text.toString())
        assertTrue("similar ones are offered", chip("plate armor") != null)
        chip("plate armor")!!.performClick()
        assertEquals("-plate armor", field().text.toString())
        type("-plate armor ")
        assertEquals("zbrojny = sword / bow (weapon) \u2212 plate armor", summary())
        // the same with taps
        type("armo")
        chip("armor")!!.performClick()
        press(R.id.recipe_add)
        type("hat")
        press(R.id.recipe_ban)
        type("male")
        press(R.id.recipe_either)
        assertEquals("male/", field().text.toString())
        type("male/fema")
        chip("female")!!.performClick()
        assertEquals("male/female", field().text.toString())
        press(R.id.recipe_add)
        assertEquals("zbrojny = armor + sword / bow (weapon) + male / female \u2212 plate armor \u2212 hat", summary())
        // a rule can be taken back to the field, or away
        chip("male / female")!!.performClick()
        settle(300)
        assertEquals("male/female", field().text.toString())
        type("")
        chip("\u2212 hat")!!.performCloseIconClick()
        settle(300)
        assertEquals("zbrojny = armor + sword / bow (weapon) \u2212 plate armor", summary())
        dialog().window!!.decorView.let { view ->
            val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(picture))
            File("/tmp/shots/recipe.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
        ok()
        assertEquals(4, background { Extras.dao(app).recipes() }.size)
        assertTrue(texts(screen.findViewById(R.id.extras_list)).any { it == "= armor + sword / bow (weapon) \u2212 plate armor" })
        shoot(screen, "recipe_list")

        // sword and armor are seen on the photos called "zbroja"
        val names = knownTags(app).map { it.name }
        background { Agent.work(app, null, Agent.Job.ANALYZE) { FakeEyes(names, ArrayList()) } }
        assertEquals(Agent.state.error, Agent.Phase.DONE, Agent.state.phase)
        val given = background { Extras.dao(app).rowsWithTag("zbrojny") }.map { it.ckey }.toSet()
        val expected = background { Extras.index(app, listOf(1, 2, 10).map { path("Samuraje/zbroja $it.png") }) }.values.toSet()
        assertEquals("without a single example", expected, given)

        background { Extras.dao(app).renameTag("armor", "pancerz") }
        assertTrue(background { Extras.dao(app).recipes() }.any { it.tag == "zbrojny" && it.part == "pancerz" && it.kind == PART_NEEDED })
        background { Extras.dao(app).removeTag("zbrojny") }
        assertTrue(background { Extras.dao(app).recipes() }.isEmpty())
    }

    @Test
    fun newTagIsOfficialAtOnce() {
        val screen = open(TagManagerActivity::class.java)
        settle(800)
        screen.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.extras_toolbar).menu.performIdentifierAction(R.id.tag_new, 0)
        settle(1000)
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        dialog.findViewById<TextView>(R.id.tags_input)!!.text = "Moja Postać, Human"
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        settle(1500)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        val rows = (0 until list.childCount).associate { at ->
            list.getChildAt(at).let { it.findViewById<TextView>(R.id.tag_name).text.toString() to it.findViewById<TextView>(R.id.tag_recipe).text.toString() }
        }
        assertEquals(mapOf("human" to "połączony z biblioteką, AI go zna", "moja postać" to "AI uczy się go tylko z Twoich zdjęć"), rows)
        shoot(screen, "tag_new_made")
    }

    @Test
    fun typingATagHintsAtWhatTheAgentKnows() {
        background { Extras.dao(app).acceptTag("frieren", false) }
        val screen = open(TagManagerActivity::class.java)
        val photo = path("Ninja/dach.png")
        TagsDialog(screen, listOf(photo)) {}
        settle(1000)
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        fun labels(id: Int) = dialog.findViewById<ViewGroup>(id)!!.let { group -> (0 until group.childCount).map { (group.getChildAt(it) as TextView).text.toString() } }
        assertTrue("official, though no photo has it yet", "frieren" in labels(R.id.tags_characters))
        assertTrue("nothing typed, no hints", labels(R.id.tags_library).isEmpty())
        val field = dialog.findViewById<TextView>(R.id.tags_input)!!
        field.text = "Miku"
        settle(300)
        val hints = labels(R.id.tags_library)
        assertTrue("$hints", hints.first() == "hatsune miku")
        assertTrue("typing hides the rest", labels(R.id.tags_characters).isEmpty())
        shoot(dialog.window!!.decorView, "tag_hints")
        dialog.findViewById<ViewGroup>(R.id.tags_library)!!.getChildAt(hints.indexOf("hatsune miku")).performClick()
        settle(300)
        assertEquals("", field.text.toString())
        assertEquals(listOf("hatsune miku"), labels(R.id.tags_chips))
        field.text = "frieren"
        settle(300)
        assertEquals("own tags apart from the library", listOf("frieren"), labels(R.id.tags_characters))
        assertTrue(labels(R.id.tags_library).toString(), "frieren" !in labels(R.id.tags_library) && "fern (sousou no frieren)" in labels(R.id.tags_library))
        shoot(dialog.window!!.decorView, "tag_hints_own")
        // no limit, more come on the way down
        field.text = "hair"
        settle(500)
        val scroll = dialog.findViewById<android.widget.ScrollView>(R.id.tags_scroll)!!
        val first = labels(R.id.tags_library).size
        repeat(40) {
            scroll.scrollTo(0, scroll.getChildAt(0).height)
            settle(100)
        }
        assertEquals(background { Library.read(app) }.count { "hair" in it.tag }, labels(R.id.tags_library).toSet().size)
        assertTrue("$first", first < labels(R.id.tags_library).size)
        field.text = ""
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        settle(800)
        background {
            assertEquals(listOf("hatsune miku" to TAG_FROM_USER), Extras.tagsOf(app, listOf(photo)).values.flatten().map { it.tag to it.source })
            assertTrue("hatsune miku" in Extras.dao(app).mainTags())
        }
    }

    @Test
    fun libraryShowsWhatTheAgentAlreadyKnows() {
        background {
            Extras.changeTags(app, listOf(path("Ninja/dach.png")), setOf("katana", "moj tag"), emptySet())
            Extras.dao(app).removeTag("samurai")
        }
        val screen = open(TagManagerActivity::class.java)
        settle(800)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        val field = screen.findViewById<TextView>(R.id.tag_search)
        fun search(text: String) {
            field.text = text
            settle(500)
        }
        fun rows() = (0 until list.childCount).map { list.getChildAt(it) }
        fun names() = rows().map { it.findViewById<TextView>(R.id.tag_name).text.toString() }
        fun line(name: String) = rows()[names().indexOf(name)].findViewById<TextView>(R.id.tag_recipe).text.toString()
        assertTrue(!screen.findViewById<View>(R.id.tag_kinds).isShown)
        screen.findViewById<com.google.android.material.tabs.TabLayout>(R.id.tag_tabs).getTabAt(2)!!.select()
        settle(500)
        assertTrue("${list.adapter!!.itemCount}", list.adapter!!.itemCount > 10_000)
        shoot(screen, "library")
        search("frieren")
        assertEquals("frieren", names().first())
        assertEquals("postać, AI poznało na 4045 obrazkach", line("frieren"))
        assertTrue("fern (sousou no frieren)" in names() && "stark (sousou no frieren)" in names())
        shoot(screen, "library_search")
        search("samurai")
        assertEquals("zbanowany", line("samurai"))
        shoot(screen, "library_banned")
        fun look(id: Int) = rows()[names().indexOf("samurai")].findViewById<View>(id)
        look(R.id.tag_like).performClick()
        settle(1000)
        assertTrue("the cross takes the ban off", background { Extras.dao(app).bannedTags() }.isEmpty())
        assertTrue("but does not make it official", "samurai" !in background { Extras.dao(app).mainTags() })
        look(R.id.tag_menu).performClick()
        settle(1000)
        assertEquals("the minus bans", listOf("samurai"), background { Extras.dao(app).bannedTags() })
        search("male")
        assertEquals("made in the app, but known all the same", "male", names().first())
        search("moj tag")
        assertTrue("only what the agent knew before", names().isEmpty() && screen.findViewById<View>(R.id.extras_placeholder).isShown)
        search("katana")
        assertEquals("1", rows().first().findViewById<TextView>(R.id.tag_count).text.toString())
        assertTrue("already official", !rows().first().findViewById<View>(R.id.tag_like).isEnabled)

        val kinds = screen.findViewById<ViewGroup>(R.id.tag_kinds)
        find(kinds, TextView::class.java) { it.text.toString() == "Postacie" }!!.performClick()
        search("fern")
        assertEquals(listOf("fern (sousou no frieren)"), names())
        rows().first().findViewById<View>(R.id.tag_like).performClick()
        settle(1000)
        assertTrue("fern (sousou no frieren)" in background { Extras.dao(app).mainTags() })
        assertTrue(!rows().first().findViewById<View>(R.id.tag_like).isEnabled)
        search("")
        // back to the usual rows
        screen.findViewById<com.google.android.material.tabs.TabLayout>(R.id.tag_tabs).getTabAt(0)!!.select()
        settle(500)
        assertEquals(setOf("katana", "moj tag"), names().toSet())
        fun sorts() = screen.findViewById<ViewGroup>(R.id.tag_sorts).let { group -> (0 until group.childCount).map { group.getChildAt(it) as TextView } }
        assertEquals(listOf("Zwykłe (2)", "Postacie (1)"), sorts().map { it.contentDescription.toString() })
        shoot(screen, "tags_words")
        search("fern")
        assertEquals("found on the other side too", listOf("fern (sousou no frieren)"), names())
        search("")
        assertEquals("and back", 2, names().size)
        sorts()[1].performClick()
        settle(500)
        assertEquals(listOf("fern (sousou no frieren)"), names())
        assertTrue(rows().all { it.findViewById<View>(R.id.tag_like).isEnabled && it.findViewById<View>(R.id.tag_menu).isShown })
    }

    @Test
    fun aCopyOfAStoryPhotoDoesNotShowUpAlone() {
        // "kopia" is the same photo as "cien"
        val keys = background { Extras.index(app, listOf(path("Ninja/cien.png"), path("Ninja/dach.png"))) }
        background { Extras.saveStory(app, null, "", keys.values.toList()) }
        val items = background { Extras.feedItems(app) }
        assertTrue(items.none { path("Samuraje/kopia.png") in it.unit.paths })
        val feed = open(FeedActivity::class.java)
        settle(1000)
        val posts = feed.findViewById<RecyclerView>(R.id.extras_list)
        // the order is random and only the posts on the screen have their photos
        fun storyPost() = (0 until posts.childCount).map(posts::getChildAt).firstOrNull { (it.findViewById<RecyclerView>(R.id.feed_pages).adapter?.itemCount ?: 0) > 1 }
        waitFor { storyPost() ?: null.also { posts.scrollBy(0, 900) } }
        assertEquals("Historia \u00B7 1/2", storyPost()!!.findViewById<TextView>(R.id.feed_position).text.toString())
        shoot(feed, "feed_story")
        assertEquals(setOf(path("Ninja/cien.png"), path("Ninja/dach.png")), items.single { it.unit.isStory }.unit.paths.toSet())
        val screen = open(TagsActivity::class.java)
        settle(1000)
        assertEquals(7, shownNames(screen).size)
        assertTrue("kopia.png" !in shownNames(screen))
        // in its own folder the copy is still there, it is a real file
        assertTrue(background { Extras.visibleMedia(app, path("Samuraje")) }.any { it.name == "kopia.png" })
        assertEquals("a folder with only the copy still plays the story", 1, background { Extras.playUnits(app, path("Samuraje")) }.count { it.isStory })
    }

    @Test
    fun aFolderSaysWhatMustNotBeInIt() {
        (1..6).forEach { picture("DCIM/Ninja/n$it.png", it, 60, 60) }
        (1..6).forEach { picture("DCIM/Samuraje/s$it.png", 20 + it, 60, 60) }
        (1..6).forEach { picture("DCIM/Inne/i$it.png", 40 + it, 60, 60) }
        picture("Download/nowy.png", 61, 60, 60)
        val download = File(Environment.getExternalStorageDirectory(), "Download")
        background {
            fillGalleryCache()
            Extras.changeTags(app, listOf(path("Ninja")), setOf("hood"), emptySet())
        }
        val screen = open(AgentBellActivity::class.java)
        fun dialog() = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        fun chip(label: String) = find(dialog().window!!.decorView, com.google.android.material.chip.Chip::class.java) { it.text.toString() == label && it.isShown }
        TagsDialog(screen, listOf(path("Ninja"))) {}
        settle(1000)
        assertEquals(GREEN, chip("hood")!!.chipBackgroundColor!!.defaultColor)
        dialog().findViewById<TextView>(R.id.tags_input)!!.text = "sword"
        dialog().findViewById<View>(R.id.tags_add)!!.performClick()
        settle(200)
        assertEquals("first green", GREEN, chip("sword")!!.chipBackgroundColor!!.defaultColor)
        chip("sword")!!.performClick()
        assertEquals("then red", BANNED_RED, chip("\u2715 sword")!!.chipBackgroundColor!!.defaultColor)
        settle(300)
        shoot(dialog().window!!.decorView, "folder_bans")
        chip("\u2715 sword")!!.performClick()
        settle(200)
        assertTrue("then neither", chip("sword")!!.chipBackgroundColor!!.defaultColor != GREEN && chip("\u2715 sword") == null)
        chip("sword")!!.performClick()
        chip("sword")!!.performClick()
        dialog().getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        settle(800)
        assertEquals(listOf(FolderBan(path("Ninja"), "sword")), background { Extras.dao(app).folderBans() })
        assertEquals(setOf("hood"), background { Extras.tagsOf(app, listOf(path("Ninja"))) }.values.flatten().map { it.tag }.toSet())

        val names = background { knownTags(app) }.map { it.name }
        // looks like a photo from Ninja in every way, only with a sword
        val eyes = object : Eyes {
            override fun look(path: String): Sight {
                val random = kotlin.random.Random(path.substringAfterLast('/').hashCode())
                val at = if (path.contains("Ninja") || path.contains("nowy")) 0 else if (path.contains("Samuraje")) 100 else 200
                val scores = FloatArray(names.size)
                if (path.contains("nowy") || path.contains("n3")) scores[names.indexOf("sword")] = 0.9f
                return Sight(FloatArray(768) { random.nextFloat() - 0.5f + if (it in at until at + 60) 1.5f else 0f }, scores)
            }

            override fun close() = Unit
        }
        fun sorted() = background {
            Agent.work(app, listOf(download.path), Agent.Job.SORT) { eyes }
            FolderMatcher.last(app)!!.matches.single()
        }
        val match = sorted()
        assertTrue("${match.folder} ${match.options}", match.folder != path("Ninja") && path("Ninja") !in match.options)
        background { Agent.work(app, listOf(path("Ninja")), Agent.Job.CHECK_FOLDER) { eyes } }
        // other photos may be asked about too, that depends on the examples drawn
        assertTrue("already there against the rule", "n3.png" in background { FolderMatcher.last(app)!! }.matches.map { File(it.path).name })
        background { Extras.dao(app).saveFolderBans(path("Ninja"), emptySet()) }
        assertEquals("without the rule it goes there", path("Ninja"), sorted().folder)
        background {
            Extras.dao(app).saveFolderBans(path("Ninja"), setOf("sword"))
            Folders.renamed(app, path("Ninja"), path("Shinobi"))
            assertEquals(listOf(path("Shinobi")), Extras.dao(app).folderBans().map { it.path })
        }
    }

    @Test
    fun bannedWordsStayInTagsMadeOfThem() {
        background {
            val dao = Extras.dao(app)
            dao.saveRecipe("miku", listOf(RecipePart("miku", "hatsune miku", PART_NEEDED), RecipePart("miku", "moje slowo", PART_NEEDED)))
            Extras.removeTag(app, "hatsune miku")
            assertEquals(listOf("hatsune miku"), dao.bannedTags())
            assertTrue(dao.recipes().any { it.part == "hatsune miku" })
            // nobody could tell any more what this one means
            Extras.removeTag(app, "moje slowo")
            assertEquals(listOf("hatsune miku"), dao.recipes().map { it.part })
            val vocabulary = knownTags(app)
            val index = vocabulary.first { it.name == "hatsune miku" }.index
            assertEquals(0.9f, Concepts(vocabulary, dao.recipes()).meaningOf("miku")!!(mapOf(index to 0.9f)), 0.001f)
            // the tag itself deleted, what it is made of stays for later
            Extras.removeTag(app, "miku")
            assertEquals(listOf("miku" to "hatsune miku"), dao.recipes().map { it.tag to it.part })
            assertTrue("but its parts do not matter now", Concepts.partsInUse(vocabulary, dao.recipes(), dao.bannedTags().toSet()).isEmpty())
            dao.acceptTag("miku", false)
            assertEquals(setOf("hatsune miku"), Concepts.partsInUse(vocabulary, dao.recipes(), dao.bannedTags().toSet()))
            // one that only says what must not be there
            dao.saveRecipe("inny", listOf(RecipePart("inny", "knight", PART_BANNED)))
            Extras.removeTag(app, "inny")
            assertTrue(dao.recipes().any { it.tag == "inny" })
            // another tag takes over the name
            dao.acceptTag("nowy", false)
            dao.renameTag("nowy", "inny")
            assertTrue("inny" in dao.mainTags() && "inny" !in dao.bannedTags() && dao.recipes().none { it.tag == "inny" })
        }
    }

    @Test
    fun charactersAreKnownByTheirNamesPartsAndTheOwner() {
        val library = listOf(LibraryTag("ahri (lol)", 9, true), LibraryTag("miku", 9, true), LibraryTag("hat", 9, false), LibraryTag("sword", 9, false))
        val recipes = listOf(
            RecipePart("ahri (lol)", "ahri", PART_NEEDED), RecipePart("moja miku", "miku", PART_NEEDED), RecipePart("moja miku", "hat", PART_NEEDED),
            RecipePart("inna", "miku", PART_BANNED), RecipePart("inna", "sword", PART_NEEDED)
        )
        fun found(banned: Set<String>, chosen: Set<String> = emptySet(), refused: Set<String> = emptySet()) =
            Characters(library, recipes, banned, chosen, refused).let { all -> listOf("ahri", "miku", "moja miku", "inna", "hat", "sword").filter { it in all } }
        assertEquals(listOf("ahri", "miku", "moja miku"), found(setOf("ahri (lol)")))
        assertEquals("the owner decides", listOf("miku", "inna"), found(emptySet(), setOf("inna"), setOf("moja miku")))
        app.config.characterTags = setOf("inna")
        val file = background { Extras.exportJson(app) }
        app.config.characterTags = emptySet()
        background { Extras.importJson(app, file) }
        assertEquals(setOf("inna"), app.config.characterTags)
        app.config.characterTags = emptySet()
    }

    @Test
    fun aTagIsMovedToCharactersAndBackFromItsMenu() {
        background { listOf("moj", "drugi").forEach { Extras.dao(app).acceptTag(it, false) } }
        val screen = open(TagManagerActivity::class.java)
        settle(800)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        fun rows() = (0 until list.childCount).map { list.getChildAt(it) }
        fun names() = rows().map { it.findViewById<TextView>(R.id.tag_name).text.toString() }
        fun sorts() = screen.findViewById<ViewGroup>(R.id.tag_sorts).let { group -> (0 until group.childCount).map { group.getChildAt(it) as TextView } }
        fun titles() = sorts().map { it.contentDescription.toString() }
        fun press(tag: String, title: String) {
            rows()[names().indexOf(tag)].findViewById<View>(R.id.tag_menu).performClick()
            val popup = org.robolectric.shadows.ShadowPopupMenu.getLatestPopupMenu()
            val items = (0 until popup.menu.size()).map { popup.menu.getItem(it) }
            val item = items.firstOrNull { it.title.toString() == title } ?: throw AssertionError("$title not in ${items.map { it.title }}")
            shadowOf(popup).onMenuItemClickListener.onMenuItemClick(item)
            settle(1000)
        }
        assertEquals(listOf("Zwykłe (2)", "Postacie (0)"), titles())
        press("moj", "Przenieś do postaci")
        assertEquals(listOf("Zwykłe (1)", "Postacie (1)"), titles())
        assertEquals(listOf("drugi"), names())
        sorts()[1].performClick()
        settle(500)
        assertEquals(listOf("moj"), names())
        shoot(screen, "tags_characters")
        // under a new name it stays a character
        press("moj", screen.getString(org.fossify.commons.R.string.rename))
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        dialog.findViewById<TextView>(R.id.tag_new_name)!!.text = "bohater"
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        settle(1500)
        assertEquals(listOf("bohater"), names())
        press("bohater", "Przenieś do zwykłych")
        assertEquals(listOf("Zwykłe (2)", "Postacie (0)"), titles())
        assertTrue(names().isEmpty())
        assertEquals("Tu nie ma jeszcze żadnego tagu", screen.findViewById<TextView>(R.id.extras_placeholder).text.toString())
        shoot(screen, "tags_characters_none")
        app.config.characterTags = emptySet()
        app.config.notCharacterTags = emptySet()
    }

    @Test
    fun aPhotoIsAboutOneCharacter() {
        (1..4).forEach { picture("DCIM/Ninja/n$it.png", it, 60, 60) }
        val vocabulary = knownTags(app)
        val (ahri, jinx, girls) = listOf("ahri (league of legends)", "jinx (league of legends)", "multiple girls").map { name -> vocabulary.first { it.name == name }.index }
        val seen = ArrayList<String>()
        fun sight(vararg scores: Pair<Int, Float>) = Sight(FloatArray(768) { 0.1f }, FloatArray(vocabulary.size).also { all -> scores.forEach { all[it.first] = it.second } })
        val eyes = object : Eyes {
            override fun look(path: String) = when (File(path).name) {
                "n1.png", "n3.png" -> sight(ahri to 0.8f, jinx to 0.9f)
                "n2.png" -> sight(ahri to 0.9f, jinx to 0.93f, girls to 0.95f)
                "n4.png" -> sight(jinx to 0.9f)
                else -> sight()
            }

            override fun lookAtMiddle(path: String): Sight? {
                seen.add(File(path).name)
                return if (path.endsWith("n1.png")) sight(ahri to 0.9f, jinx to 0.1f) else if (path.endsWith("n2.png")) sight(ahri to 0.9f, jinx to 0.9f) else null
            }

            override fun close() = Unit
        }
        val names = setOf("ahri (league of legends)", "jinx (league of legends)")
        fun tags(at: Int) = background { Extras.tagsOf(app, listOf(path("Ninja/n$at.png"))).values.flatten() }.map { it.tag }.filter { it in names }.toSet()
        fun run() = background { Agent.work(app, null, Agent.Job.ANALYZE) { eyes } }
        background {
            fillGalleryCache()
            names.forEach { Extras.dao(app).acceptTag(it, false) }
        }
        run()
        assertEquals("the one in the middle", setOf("ahri (league of legends)"), tags(1))
        assertEquals("both are as clear", names, tags(2))
        assertEquals("the surer one", setOf("jinx (league of legends)"), tags(3))
        assertEquals(setOf("jinx (league of legends)"), tags(4))
        assertEquals("only where it is needed", setOf("n1.png", "n2.png", "n3.png"), seen.toSet())
        background {
            val key = Extras.index(app, listOf(path("Ninja/n1.png"))).values.first()
            assertEquals("it may be there, so nothing is learned", setOf(key), PassedOver.all(app)["jinx (league of legends)"])
            assertTrue(Extras.dao(app).rejected().isEmpty())
        }
        seen.clear()
        run()
        assertTrue("each middle is looked at once", "n1.png" !in seen && "n2.png" !in seen)
        // looking for one tag knows about the others
        background { Agent.work(app, listOf("jinx (league of legends)"), Agent.Job.EXPAND) { eyes } }
        assertEquals(setOf("ahri (league of legends)"), tags(1))
        // what the owner has put there counts most
        background { Extras.changeTags(app, listOf(path("Ninja/n4.png")), setOf("ahri (league of legends)"), emptySet()) }
        run()
        assertEquals(setOf("ahri (league of legends)"), tags(4))

        val screen = open(AgentActivity::class.java)
        settle(500)
        screen.findViewById<View>(R.id.agent_one_character).performClick()
        assertTrue(!app.config.oneCharacter)
        shoot(screen, "one_character")
        run()
        assertEquals(names, tags(1))
        assertTrue(background { PassedOver.all(app) }.isEmpty())
        app.config.oneCharacter = true
    }

    @Test
    fun anOwnCharacterIsKnownFromExamplesAndNotFromLooksAlone() {
        (1..30).forEach { picture("DCIM/Ninja/n$it.png", it, 60, 60) }
        val vocabulary = knownTags(app)
        val girl = vocabulary.first { it.name == "1girl" }.index
        // all are girls, the first fifteen are her
        val eyes = object : Eyes {
            override fun look(path: String): Sight {
                val at = File(path).name.filter(Char::isDigit).toIntOrNull() ?: 0
                val random = kotlin.random.Random(at)
                return Sight(FloatArray(768) { random.nextFloat() - 0.5f + if (it < 100 && at in 1..15) 1.5f else if (it in 100..200) 1.5f else 0f }, FloatArray(vocabulary.size).also { it[girl] = 0.95f })
            }

            override fun close() = Unit
        }
        fun photos(range: IntRange) = range.map { path("Ninja/n$it.png") }
        fun has(at: Int) = background { Extras.tagsOf(app, photos(at..at)).values.flatten() }.any { it.tag == "moja" }
        background {
            fillGalleryCache()
            Extras.dao(app).acceptTag("moja", false)
            Extras.dao(app).saveRecipe("moja", listOf(RecipePart("moja", "female", PART_NEEDED)))
        }
        app.config.characterTags = setOf("moja")
        background { Agent.work(app, null, Agent.Job.ANALYZE) { eyes } }
        assertTrue("every girl would be her", (1..30).none(::has))
        background {
            Extras.changeTags(app, photos(1..10), setOf("moja"), emptySet())
            Extras.changeTags(app, photos(16..25), setOf("inna"), emptySet())
            Agent.work(app, null, Agent.Job.ANALYZE) { eyes }
        }
        assertEquals("others are found", (1..15).toList(), (1..15).filter(::has))
        assertEquals("and nobody else", emptyList<Int>(), (16..30).filter(::has))
        app.config.characterTags = emptySet()
    }

    @Test
    fun charactersAreTiedToWhatTheAgentKnowsAndNeedMoreCertainty() {
        (1..2).forEach { picture("DCIM/Ninja/n$it.png", it, 60, 60) }
        val vocabulary = knownTags(app)
        val ahri = vocabulary.first { it.name == "ahri (league of legends)" }
        val sword = vocabulary.first { it.name == "sword" }
        val eyes = object : Eyes {
            override fun look(path: String) = Sight(FloatArray(768) { 0.1f }, FloatArray(vocabulary.size).also {
                it[ahri.index] = if (path.endsWith("n1.png")) 0.8f else if (path.endsWith("n2.png")) 0.62f else 0f
                it[sword.index] = if (path.endsWith("n2.png")) 0.62f else 0f
            })

            override fun close() = Unit
        }
        fun tags(at: Int) = Extras.tagsOf(app, listOf(path("Ninja/n$at.png"))).values.flatten().map { it.tag }.toSet()
        background {
            fillGalleryCache()
            listOf("ahri", "sword").forEach { Extras.dao(app).acceptTag(it, false) }
            val library = Library.read(app)
            assertEquals("ahri (league of legends)", Characters.namedLike("ahri", library, emptyList()).first())
            assertEquals("the best known first", "hatsune miku", Characters.namedLike("miku", library, emptyList()).first())
            assertTrue("whole words only", Characters.namedLike("ahr", library, emptyList()).none { it.startsWith("ahri") })
            assertTrue(Characters.namedLike("moj wymyslony", library, emptyList()).isEmpty())
        }
        val screen = open(TagManagerActivity::class.java)
        settle(800)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        fun rows() = (0 until list.childCount).map { list.getChildAt(it) }
        fun names() = rows().map { it.findViewById<TextView>(R.id.tag_name).text.toString() }
        rows()[names().indexOf("ahri")].findViewById<View>(R.id.tag_menu).performClick()
        val popup = org.robolectric.shadows.ShadowPopupMenu.getLatestPopupMenu()
        val item = (0 until popup.menu.size()).map { popup.menu.getItem(it) }.first { it.title.toString() == "Przenieś do postaci" }
        shadowOf(popup).onMenuItemClickListener.onMenuItemClick(item)
        settle(2000)
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val choices = dialog.findViewById<android.widget.RadioGroup>(org.fossify.commons.R.id.dialog_radio_group)!!
        assertEquals("ahri (league of legends)", (choices.getChildAt(0) as TextView).text.toString())
        assertEquals("Żadna z nich", (choices.getChildAt(choices.childCount - 1) as TextView).text.toString())
        shootDialog(dialog, "character_which")
        choices.getChildAt(0).performClick()
        settle(2000)
        background {
            val dao = Extras.dao(app)
            assertEquals(listOf("ahri (league of legends)"), dao.bannedTags())
            assertTrue("ahri" in dao.mainTags() && "ahri" in Characters.of(app))
            assertTrue("asked once", Characters.namedLike("ahri", Library.read(app), dao.recipes()).isEmpty())
            Agent.work(app, null, Agent.Job.ANALYZE) { eyes }
            // the game is known by any of its characters
            assertEquals("no examples needed", setOf("ahri", "league of legends"), tags(1))
            assertEquals("sure enough for a word, not for a character", setOf("sword", "league of legends"), tags(2))
        }
        // both kinds of guesses have their side on the tab of the agent
        val again = open(TagManagerActivity::class.java)
        settle(800)
        again.findViewById<com.google.android.material.tabs.TabLayout>(R.id.tag_tabs).getTabAt(1)!!.select()
        settle(500)
        val found = again.findViewById<RecyclerView>(R.id.extras_list)
        fun waiting() = (0 until found.childCount).map { found.getChildAt(it).findViewById<TextView>(R.id.tag_name).text.toString() }
        fun sorts() = again.findViewById<ViewGroup>(R.id.tag_sorts).let { group -> (0 until group.childCount).map { group.getChildAt(it) as TextView } }
        assertEquals(listOf("Zwykłe (1)", "Postacie (1)"), sorts().map { it.contentDescription.toString() })
        assertEquals(listOf("sword"), waiting())
        sorts()[1].performClick()
        settle(500)
        assertEquals(listOf("ahri"), waiting())
        shoot(again, "tags_agent_characters")
        // chosen photos get less certain words too, the owner looks through them anyway, but not less certain characters
        background {
            Agent.work(app, listOf(path("Ninja/n2.png")), Agent.Job.TAGS) { eyes }
            assertEquals(setOf("sword", "league of legends"), tags(2))
            // a long name the owner uses himself is not taken away
            Extras.dao(app).acceptTag("miku", false)
            Extras.changeTags(app, listOf(path("Ninja/n1.png")), setOf("hatsune miku"), emptySet())
            Characters.tie(app, "miku", "hatsune miku")
            assertTrue("hatsune miku" in tags(1) && "hatsune miku" !in Extras.dao(app).bannedTags())
            assertTrue(Extras.dao(app).recipes().any { it.tag == "miku" && it.part == "hatsune miku" })
        }
        app.config.characterTags = emptySet()
        app.config.notCharacterTags = emptySet()
    }

    @Test
    fun searchingAlsoFindsTagsMadeOfTheWord() {
        makeStoryAndTags()
        background {
            val dao = Extras.dao(app)
            Extras.changeTags(app, listOf(path("Ninja/cien.png")), setOf("wojowniczka", "ronin"), emptySet())
            dao.saveRecipe("wojowniczka", listOf(RecipePart("wojowniczka", "female", PART_NEEDED), RecipePart("wojowniczka", "long sword", PART_EITHER, 1), RecipePart("wojowniczka", "bow", PART_EITHER, 1)))
            dao.saveRecipe("ronin", listOf(RecipePart("ronin", "samurai", PART_NEEDED), RecipePart("ronin", "bow", PART_BANNED, 1)))
            assertEquals(setOf("wojowniczka"), tagsMadeWith(dao.recipes(), "swor"))
            assertEquals(setOf("wojowniczka"), tagsMadeWith(dao.recipes(), "bow"))
            assertEquals("what must not be there is found apart", setOf("ronin"), tagsMadeWith(dao.recipes(), "bow", true))
            assertEquals(listOf("samurai", "bow"), partsOfTag(dao.recipes(), "ronin").toList())
            assertEquals("female is not male", emptySet<String>(), tagsMadeWith(dao.recipes(), "male"))
            assertEquals(emptySet<String>(), tagsMadeWith(dao.recipes(), ""))
        }
        val screen = open(TagManagerActivity::class.java)
        settle(800)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        fun names() = (0 until list.childCount).map { list.getChildAt(it).findViewById<TextView>(R.id.tag_name).text.toString() }
        screen.findViewById<TextView>(R.id.tag_search).text = "samurai"
        settle(500)
        assertEquals("the tag itself first", listOf("samurai", "ronin"), names())
        screen.findViewById<TextView>(R.id.tag_search).text = "bow"
        settle(500)
        assertTrue("with a minus too: ${names()}", names().containsAll(listOf("wojowniczka", "ronin")))
        screen.findViewById<TextView>(R.id.tag_search).text = "ronin"
        settle(500)
        assertEquals("and what it is made of", listOf("ronin", "samurai"), names().take(2))
        val tags = open(TagsActivity::class.java)
        settle(800)
        tags.findViewById<View>(R.id.tags_arrow).performClick()
        settle(300)
        assertTrue("Mają to w składzie" !in texts(tags.window.decorView))
        tags.findViewById<TextView>(R.id.tags_field).text = "samurai"
        settle(300)
        assertTrue("${texts(tags.window.decorView)}", "Mają to w składzie" in texts(tags.window.decorView))
        assertTrue(chip(tags, "ronin") != null && chip(tags, "wojowniczka") == null)
        tags.findViewById<TextView>(R.id.tags_field).text = "ronin"
        settle(300)
        assertTrue("Składa się z" in texts(tags.window.decorView) && chip(tags, "samurai") != null)
        tags.findViewById<TextView>(R.id.tags_field).text = "bow"
        settle(300)
        assertTrue("Mają to w składzie z minusem" in texts(tags.window.decorView) && chip(tags, "ronin") != null)
        tags.findViewById<TextView>(R.id.tags_field).text = "samurai"
        settle(300)
        shoot(tags, "tags_made_with")
    }

    @Test
    fun onlyTagsMadeOfOthersCanBeShown() {
        background {
            val dao = Extras.dao(app)
            listOf("moj", "drugi").forEach { dao.acceptTag(it, false) }
            dao.saveRecipe("wojowniczka", listOf(RecipePart("wojowniczka", "female", PART_NEEDED), RecipePart("wojowniczka", "sword", PART_NEEDED)))
            dao.saveRecipe("fanka", listOf(RecipePart("fanka", "hatsune miku", PART_NEEDED)))
            dao.saveRecipe("knight", listOf(RecipePart("knight", "armor", PART_NEEDED)))
            dao.saveRecipe("samurai", listOf(RecipePart("samurai", "katana", PART_NEEDED)))
            listOf("samurai", "frieren").forEach { Extras.removeTag(app, it) }
        }
        val screen = open(TagManagerActivity::class.java)
        settle(800)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        fun rows() = (0 until list.childCount).map { list.getChildAt(it) }
        fun names() = rows().map { it.findViewById<TextView>(R.id.tag_name).text.toString() }.toSet()
        fun line(name: String) = rows().first { it.findViewById<TextView>(R.id.tag_name).text.toString() == name }.findViewById<TextView>(R.id.tag_recipe).text.toString()
        val tabs = screen.findViewById<com.google.android.material.tabs.TabLayout>(R.id.tag_tabs)
        val switch = screen.findViewById<TextView>(R.id.tag_only_made)
        fun press(view: View) {
            view.performClick()
            settle(500)
        }
        assertEquals("Składnia", switch.text.toString())
        assertTrue(switch.isShown && !switch.isSelected && tabs.getTabAt(1)!!.view.isShown)
        assertEquals("everything at first", setOf("moj", "drugi", "wojowniczka", "knight"), names())
        shoot(screen, "tags_only_made_off")
        tabs.getTabAt(1)!!.select()
        settle(500)
        press(switch)
        assertEquals("away from the tab that is gone", 0, tabs.selectedTabPosition)
        assertTrue(switch.isSelected && !tabs.getTabAt(1)!!.view.isShown && tabs.getTabAt(2)!!.view.isShown)
        assertEquals("Moje", tabs.getTabAt(0)!!.text.toString())
        assertEquals(setOf("wojowniczka", "knight"), names())
        shoot(screen, "tags_only_made")
        press(screen.findViewById<ViewGroup>(R.id.tag_sorts).getChildAt(1))
        assertEquals(setOf("fanka"), names())
        tabs.getTabAt(2)!!.select()
        settle(500)
        val kinds = screen.findViewById<ViewGroup>(R.id.tag_kinds)
        assertEquals(setOf("knight", "samurai"), names())
        assertEquals("= armor", line("knight"))
        press(kinds.getChildAt(2))
        assertEquals("a banned tag made of nothing is left out", setOf("samurai"), names())
        press(kinds.getChildAt(1))
        assertEquals("Nie ma tu tagów, które się z czegoś składają", screen.findViewById<TextView>(R.id.extras_placeholder).text.toString())
        press(kinds.getChildAt(2))
        press(switch)
        assertEquals("the second tap shows everything", setOf("samurai", "frieren"), names())
        assertTrue(!switch.isSelected && tabs.getTabAt(1)!!.view.isShown)
    }

    @Test
    fun bannedTagsHaveTheirPlaceInTheLibrary() {
        background {
            val dao = Extras.dao(app)
            dao.acceptTag("moj", false)
            dao.saveRecipe("wojowniczka", listOf(RecipePart("wojowniczka", "female", PART_NEEDED), RecipePart("wojowniczka", "sword", PART_NEEDED)))
            listOf("wojowniczka", "samurai", "frieren").forEach { Extras.removeTag(app, it) }
        }
        val screen = open(TagManagerActivity::class.java)
        settle(800)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        fun rows() = (0 until list.childCount).map { list.getChildAt(it) }
        fun names() = rows().map { it.findViewById<TextView>(R.id.tag_name).text.toString() }
        fun row(name: String) = rows()[names().indexOf(name)]
        fun line(name: String) = row(name).findViewById<TextView>(R.id.tag_recipe).text.toString()
        screen.findViewById<com.google.android.material.tabs.TabLayout>(R.id.tag_tabs).getTabAt(2)!!.select()
        settle(500)
        val kinds = screen.findViewById<ViewGroup>(R.id.tag_kinds)
        assertEquals(listOf("Wszystkie", "Postacie", "Zbanowane"), (0 until kinds.childCount).map { (kinds.getChildAt(it) as TextView).text.toString() })
        kinds.getChildAt(2).performClick()
        settle(500)
        assertEquals(listOf("frieren", "samurai", "wojowniczka"), names())
        assertEquals("what it is made of is still there", "zbanowany = female + sword", line("wojowniczka"))
        shoot(screen, "library_only_banned")
        val field = screen.findViewById<TextView>(R.id.tag_search)
        field.text = "samu"
        settle(500)
        assertEquals(listOf("samurai"), names())
        field.text = "sword"
        settle(500)
        assertEquals(listOf("wojowniczka"), names())
        field.text = ""
        settle(500)

        // a tap makes it another name of an own tag
        row("samurai").performClick()
        settle(1500)
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        dialog.findViewById<TextView>(R.id.tags_input)!!.text = "moj"
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        settle(2000)
        assertEquals("zbanowany = moj", line("samurai"))
        assertEquals(listOf("frieren", "samurai", "wojowniczka"), background { Extras.dao(app).bannedTags() })

        // the AI could never see an own word
        row("wojowniczka").performClick()
        settle(800)
        assertTrue(org.robolectric.shadows.ShadowToast.getTextOfLatestToast().startsWith("To Twoje słowo"))
        row("wojowniczka").findViewById<View>(R.id.tag_like).performClick()
        settle(1000)
        assertEquals(listOf("frieren", "samurai"), names())
        background {
            assertTrue("wojowniczka" in Extras.dao(app).mainTags())
            assertEquals(2, Extras.dao(app).recipes().count { it.tag == "wojowniczka" })
        }
        listOf("frieren", "samurai").forEach {
            row(it).findViewById<View>(R.id.tag_like).performClick()
            settle(1000)
        }
        assertTrue("a word of the AI does not become official", background { Extras.dao(app).mainTags() }.none { it == "frieren" || it == "samurai" })
        assertEquals("Nie ma zbanowanych tagów", screen.findViewById<TextView>(R.id.extras_placeholder).text.toString())
        assertTrue(screen.findViewById<View>(R.id.extras_placeholder).isShown)
    }

    @Test
    fun aBannedWordCanBeAnotherNameOfAnOwnTag() {
        (1..2).forEach { picture("DCIM/Ninja/n$it.png", it, 60, 60) }
        val vocabulary = knownTags(app)
        val word = vocabulary.first { it.canPropose && !it.isCharacter }
        val eyes = object : Eyes {
            override fun look(path: String) = Sight(FloatArray(768) { 0.1f }, FloatArray(vocabulary.size).also { if (path.endsWith("n1.png")) it[word.index] = 0.8f })

            override fun close() = Unit
        }
        fun tags(at: Int) = Extras.tagsOf(app, listOf(path("Ninja/n$at.png"))).values.flatten().map { it.tag }.toSet()
        background {
            fillGalleryCache()
            Extras.dao(app).acceptTag("moj", false)
            Agent.work(app, null, Agent.Job.ANALYZE) { eyes }
            assertEquals(setOf(word.name), tags(1))
        }
        val screen = open(TagManagerActivity::class.java)
        settle(800)
        fun dialog() = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        fun press(button: Int) {
            dialog().getButton(button).performClick()
            settle(1500)
        }
        screen.banTag(word.name, 1) {}
        settle(1000)
        assertEquals("To samo co mój tag…", dialog().getButton(android.content.DialogInterface.BUTTON_NEUTRAL).text.toString())
        shootDialog(dialog(), "ban_as")
        press(android.content.DialogInterface.BUTTON_NEUTRAL)
        dialog().findViewById<TextView>(R.id.tags_input)!!.text = "moj"
        press(android.content.DialogInterface.BUTTON_POSITIVE)
        assertEquals("Zbanowano: ${word.name} = moj", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
        background {
            assertEquals(listOf(word.name), Extras.dao(app).bannedTags())
            assertEquals(emptySet<String>(), tags(1))
            Agent.work(app, null, Agent.Job.ANALYZE) { eyes }
            assertEquals("the own tag instead", setOf("moj"), tags(1))
            assertEquals(emptySet<String>(), tags(2))
        }
    }

    @Test
    fun aKindCanHaveTheWholeItBelongsTo() {
        picture("DCIM/Ninja/n1.png", 1, 60, 60)
        val photo = path("Ninja/n1.png")
        background {
            fillGalleryCache()
            val dao = Extras.dao(app)
            listOf("stwor", "psia", "kocia").forEach { dao.acceptTag(it, false) }
            dao.saveRecipe("stwor", listOf(RecipePart("stwor", "psia", PART_EITHER), RecipePart("stwor", "kocia", PART_EITHER), RecipePart("stwor", "female", PART_NEEDED, 1)))
        }
        RecipeDialog(open(TagManagerActivity::class.java), "psia") {}
        settle(1500)
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        dialog.findViewById<TextView>(R.id.tags_input)!!.text = "stwor"
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        settle(1000)
        background {
            assertEquals(listOf("stwor" to PART_NEEDED), Extras.dao(app).recipes().filter { it.tag == "psia" }.map { it.part to it.kind })
            Extras.changeTags(app, listOf(photo), setOf("psia"), emptySet())
            assertEquals(setOf("psia", "stwor", "female"), Extras.tagsOf(app, listOf(photo)).values.flatten().map { it.tag }.toSet())
        }
    }

    @Test
    fun partsComeTogetherWithTheirTag() {
        (1..6).forEach { picture("DCIM/Ninja/n$it.png", it, 60, 60) }
        val photos = (1..6).map { path("Ninja/n$it.png") }
        fun tagsOf(at: Int) = Extras.tagsOf(app, listOf(photos[at])).values.flatten().associate { it.tag to it.source }
        background {
            fillGalleryCache()
            val dao = Extras.dao(app)
            // already tagged before it was said what the tag is made of
            Extras.changeTags(app, listOf(photos[0]), setOf("moja"), emptySet())
            dao.saveRecipe("moja", listOf(RecipePart("moja", "pani", PART_NEEDED), RecipePart("moja", "szabla", PART_NEEDED), RecipePart("moja", "luk", PART_BANNED)))
            assertEquals(setOf("moja"), tagsOf(0).keys)

            // by hand, but not against what the owner has taken off
            Extras.changeTags(app, listOf(photos[1]), setOf("moja"), emptySet())
            assertEquals(mapOf("moja" to TAG_FROM_USER, "pani" to TAG_FROM_USER, "szabla" to TAG_FROM_USER), tagsOf(1))
            Extras.changeTags(app, listOf(photos[1]), emptySet(), setOf("szabla"))
            Extras.changeTags(app, listOf(photos[1]), setOf("moja"), emptySet())
            assertEquals(setOf("moja", "pani"), tagsOf(1).keys)
            Extras.changeTags(app, listOf(path("Ninja")), setOf("moja"), emptySet())
            assertEquals("a folder is not a photo", setOf("moja"), Extras.tagsOf(app, listOf(path("Ninja"))).values.flatten().map { it.tag }.toSet())

            // an accepted guess, where one of the parts was guessed too
            val key = Extras.index(app, photos).getValue(photos[2])
            dao.putTags(listOf(TagRow(key, "moja", TAG_FROM_AGENT), TagRow(key, "pani", TAG_FROM_AGENT)))
            dao.acceptGuesses("moja", listOf(key))
            assertEquals(mapOf("moja" to TAG_FROM_USER, "pani" to TAG_FROM_USER, "szabla" to TAG_FROM_USER), tagsOf(2))

            // the agent completes the old ones, to be accepted
            val names = knownTags(app).map { it.name }
            Agent.work(app, null, Agent.Job.ANALYZE) { FakeEyes(names, ArrayList()) }
            assertEquals(TAG_FROM_USER, tagsOf(0)["moja"])
            assertEquals(TAG_FROM_AGENT to TAG_FROM_AGENT, tagsOf(0)["pani"] to tagsOf(0)["szabla"])
            assertTrue("still not wanted", "szabla" !in tagsOf(1))
        }
    }

    @Test
    fun aTagCanBeSaidOnlyByWhatIsNotThere() {
        (1..8).forEach { picture("DCIM/Ninja/n$it.png", it, 60, 60) }
        (1..8).forEach { picture("DCIM/Targ/t$it.png", 20 + it, 60, 60) }
        picture("DCIM/Ninja/zbroja 7.png", 41, 60, 60)
        picture("DCIM/Ninja/n9.png", 42, 60, 60)
        val ninjas = (1..8).map { path("Ninja/n$it.png") }
        background {
            fillGalleryCache()
            val dao = Extras.dao(app)
            listOf("moje", "obce", "mlode moje").forEach { dao.acceptTag(it, false) }
            // both made by the owner, and both have something to do with "moje" already
            dao.saveRecipe("obce", listOf(RecipePart("obce", "moje", PART_BANNED)))
            dao.saveRecipe("mlode moje", listOf(RecipePart("mlode moje", "moje", PART_NEEDED)))
        }
        val screen = open(TagManagerActivity::class.java)
        settle(800)
        fun dialog() = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        fun chip(label: String) = find(dialog().window!!.decorView, com.google.android.material.chip.Chip::class.java) { it.text.toString() == label }
        fun field() = dialog().findViewById<TextView>(R.id.tags_input)!!
        fun edit() {
            RecipeDialog(screen, "moje") {}
            settle(1500)
        }
        fun type(text: String) {
            field().text = text
            settle(300)
        }
        fun save() {
            dialog().getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            settle(1000)
        }
        edit()
        type("-obc")
        assertTrue("forbids this one itself", chip("obce") != null)
        type("mlode")
        assertTrue("made of this one", chip("mlode moje") != null)
        type("mlode moje")
        dialog().findViewById<View>(R.id.recipe_add)!!.performClick()
        settle(300)
        assertTrue(org.robolectric.shadows.ShadowToast.getTextOfLatestToast().contains("tylko wykluczyć"))
        dialog().findViewById<View>(R.id.recipe_ban)!!.performClick()
        settle(300)
        type("-obce ")
        shootDialog(dialog(), "recipe_minus")
        save()
        assertEquals("AI nie zna jeszcze", "Zapisane. AI nie zna jeszcze \u201Emoje\u201D: zacznie go nadawa\u0107, gdy otagujesz 5 zdj\u0119\u0107 (teraz 0) albo dodasz sk\u0142adnik bez minusa.", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
        assertEquals(setOf("obce" to PART_BANNED, "mlode moje" to PART_BANNED), background { Extras.dao(app).recipes() }.filter { it.tag == "moje" }.map { it.part to it.kind }.toSet())

        // learned from photos, but never where a sword is
        val names = background { knownTags(app) }.map { it.name }
        fun given() = background {
            Agent.work(app, null, Agent.Job.ANALYZE) { FakeEyes(names, ArrayList()) }
            val dao = Extras.dao(app)
            dao.rowsWithTag("moje").filter { it.source == TAG_FROM_AGENT }.flatMap { dao.pathsOf(it.ckey) }.map { it.substringAfterLast('/') }.toSet()
        }
        background {
            Extras.changeTags(app, ninjas, setOf("moje"), emptySet())
            Extras.changeTags(app, (1..8).map { path("Targ/t$it.png") }, setOf("targowe"), emptySet())
            Extras.dao(app).saveRecipe("moje", emptyList())
        }
        assertTrue("${given()}", given().containsAll(setOf("zbroja 7.png", "n9.png")))
        background { Extras.dao(app).saveRecipe("moje", listOf(RecipePart("moje", "sword", PART_BANNED))) }
        given().let { assertTrue("$it", "n9.png" in it && "zbroja 7.png" !in it) }
        // the same with a word learned from photos only
        background {
            Extras.dao(app).saveRecipe("moje", listOf(RecipePart("moje", "inne", PART_BANNED)))
            Extras.changeTags(app, ninjas, setOf("inne"), emptySet())
        }
        given().let { assertTrue("$it", "n9.png" !in it) }
    }

    @Test
    fun decidedWordsLeaveRoomForNewOnes() {
        picture("DCIM/Ninja/n1.png", 1, 60, 60)
        val photo = path("Ninja/n1.png")
        val vocabulary = knownTags(app)
        val words = vocabulary.filter { it.canPropose && !it.isCharacter }.take(16)
        val eyes = object : Eyes {
            // each a bit less sure than the one before
            override fun look(path: String) = Sight(FloatArray(768) { 0.1f }, FloatArray(vocabulary.size).also { all ->
                if (path.endsWith("n1.png")) words.forEachIndexed { i, word -> all[word.index] = 0.95f - i * 0.02f }
            })

            override fun close() = Unit
        }
        fun guesses() = background {
            Agent.work(app, null, Agent.Job.ANALYZE) { eyes }
            Extras.tagsOf(app, listOf(photo)).values.flatten().filter { it.source == TAG_FROM_AGENT }.map { it.tag }.toSet()
        }
        background { fillGalleryCache() }
        val first = guesses()
        assertEquals(10, first.size)
        background {
            Extras.changeTags(app, listOf(photo), emptySet(), first.take(8).toSet())
            first.drop(8).forEach { Extras.dao(app).acceptTag(it, false) }
            Extras.changeTags(app, listOf(photo), first.drop(8).toSet(), emptySet())
        }
        assertEquals("the six that had no room before", words.map { it.name }.toSet() - first, guesses())
    }

    @Test
    fun aTagIsNotGivenWithoutWhatItIsMadeOf() {
        (1..30).forEach { picture("DCIM/Ninja/n$it.png", it, 60, 60) }
        val vocabulary = knownTags(app)
        val (sword, hat, bow) = listOf("sword", "hat", "bow (weapon)").map { name -> vocabulary.first { it.name == name }.index }
        // "moje" looks alike on 1 to 20, a hat is only on some of them
        val eyes = object : Eyes {
            override fun look(path: String): Sight {
                val at = File(path).name.filter(Char::isDigit).toIntOrNull() ?: 0
                val random = kotlin.random.Random(at)
                return Sight(FloatArray(768) { random.nextFloat() - 0.5f + if (it < 100 && at in 1..20) 1.5f else if (it in 100..200) 1.5f else 0f }, FloatArray(vocabulary.size).also {
                    if (at in 1..15) it[hat] = 0.9f
                    if (at in 1..18) it[sword] = 0.9f
                })
            }

            override fun close() = Unit
        }
        fun photos(range: IntRange) = range.map { path("Ninja/n$it.png") }
        fun guessed(tag: String) = background {
            val dao = Extras.dao(app)
            dao.rowsWithTag(tag).filter { it.source == TAG_FROM_AGENT }.flatMap { dao.pathsOf(it.ckey) }.filter { "/Ninja/n" in it }.map { File(it).name.filter(Char::isDigit).toInt() }.toSet()
        }
        fun analyze() = background { Agent.work(app, null, Agent.Job.ANALYZE) { eyes } }
        background {
            fillGalleryCache()
            Extras.changeTags(app, photos(1..10), setOf("moje"), emptySet())
            Extras.changeTags(app, photos(21..30), setOf("inne"), emptySet())
            listOf("moje", "sword").forEach { Extras.dao(app).acceptTag(it, false) }
        }
        analyze()
        assertEquals("by its looks alone", (11..20).toSet(), guessed("moje"))
        assertTrue(18 in guessed("sword"))
        // one of these has to be there, for a word learned from photos and for one the model knows
        val either = listOf("hat", "bow (weapon)", "nieznane")
        background { listOf("moje", "sword").forEach { tag -> Extras.dao(app).saveRecipe(tag, either.map { RecipePart(tag, it, PART_EITHER) }) } }
        analyze()
        assertEquals((11..15).toSet(), guessed("moje"))
        assertEquals((1..15).toSet(), guessed("sword"))
        background { Agent.work(app, listOf("moje"), Agent.Job.EXPAND) { eyes } }
        assertEquals("also when it is looked for alone", (11..15).toSet(), guessed("moje"))
        // a part that the model does not know counts when it was put there by hand
        background {
            Extras.changeTags(app, photos(17..17), setOf("nieznane"), emptySet())
            Agent.work(app, listOf("moje"), Agent.Job.EXPAND) { eyes }
        }
        assertEquals((11..15).toSet() + 17, guessed("moje"))
        assertTrue(bow != hat)
    }

    @Test
    fun allTagsOfAnEnlargedPhotoCanBeReached() {
        val photo = path("Ninja/dach.png")
        background { Extras.changeTags(app, listOf(photo), (1..60).map { "dosyc dlugi tag $it" }.toSet(), emptySet()) }
        val host = open(AgentBellActivity::class.java)
        val dialog = PeekDialog(host, listOf(photo), 0).apply { show() }
        settle(1500)
        val outside = dialog.findViewById<ViewGroup>(R.id.peek_outside)!!
        val tags = dialog.findViewById<ViewGroup>(R.id.peek_tags)!!
        val scroll = tags.parent as android.widget.ScrollView
        assertEquals(60, tags.childCount)
        // bars of the system take a part of the screen
        androidx.core.view.ViewCompat.dispatchApplyWindowInsets(outside, androidx.core.view.WindowInsetsCompat.Builder().setInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars(), androidx.core.graphics.Insets.of(0, 40, 0, 90)).build())
        settle(500)
        assertEquals(90, outside.paddingBottom)
        assertTrue("above the bar", scroll.bottom <= outside.height - 90)
        assertEquals("no empty space while tags do not fit", 0, outside.getChildAt(0).height)
        scroll.scrollTo(0, 100_000)
        settle(300)
        val last = tags.getChildAt(tags.childCount - 1)
        assertTrue("the last one is seen whole: ${last.bottom} of ${tags.height}, ${scroll.scrollY} + ${scroll.height}", last.bottom - scroll.scrollY <= scroll.height && scroll.scrollY > 0)
        dialog.dismiss()
    }

    @Test
    fun settingsSayWhichVersionItIs() {
        val screen = open(org.fossify.gallery.activities.SettingsActivity::class.java)
        settle(500)
        assertEquals("Galeryon, wersja ${org.fossify.gallery.BuildConfig.VERSION_NAME}", screen.findViewById<TextView>(R.id.settings_version).text.toString())
    }

    @Test
    fun partsOfOwnTagsAreStillProposed() {
        val names = background { knownTags(app) }.map { it.name }
        fun given() = background {
            Agent.work(app, null, Agent.Job.ANALYZE) { FakeEyes(names, ArrayList()) }
            Extras.dao(app).agentTags().map { it.tag }.toSet()
        }
        // too plain to be proposed otherwise
        assertTrue("solo" !in given())
        background { Extras.dao(app).saveRecipe("sam", listOf(RecipePart("sam", "solo", PART_NEEDED))) }
        assertTrue(given().containsAll(setOf("sam", "solo")))
        background { Extras.removeTag(app, "solo") }
        assertEquals("banned from the photos, still known", setOf("sam"), given() intersect setOf("sam", "solo"))
    }

    @Test
    fun ownTagsFromTheAgentAreAcceptedPhotoByPhoto() {
        val photos = listOf("Ninja/dach.png", "Samuraje/zbroja 1.png", "Samuraje/zbroja 2.png").map(::path)
        val keys = background { Extras.index(app, photos) }
        fun sources(path: String) = background { Extras.tagsOf(app, listOf(path)).values.flatten() }.associate { it.tag to it.source }
        background {
            Extras.dao(app).acceptTag("ninja", false)
            Extras.dao(app).putTags(photos.map { TagRow(keys.getValue(it), "ninja", TAG_FROM_AGENT) } + TagRow(keys.getValue(photos[0]), "mask", TAG_FROM_AGENT))
        }
        val screen = open(TagManagerActivity::class.java)
        settle(800)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        fun names() = (0 until list.childCount).map { list.getChildAt(it).findViewById<TextView>(R.id.tag_name).text.toString() }
        fun part(start: String) = find(screen.findViewById(R.id.tag_parts), TextView::class.java) { it.text.startsWith(start) }!!
        screen.findViewById<com.google.android.material.tabs.TabLayout>(R.id.tag_tabs).getTabAt(1)!!.select()
        settle(500)
        assertEquals("Akceptacja (1)" to "Propozycje (1)", part("Akc").text.toString() to part("Prop").text.toString())
        assertEquals(listOf("ninja"), names())
        shoot(screen, "tags_acceptance")
        part("Prop").performClick()
        settle(300)
        assertEquals(listOf("mask"), names())
        part("Akc").performClick()
        settle(300)

        // waiting in orange on the photo
        TagsDialog(screen, photos.take(1)) {}
        settle(1000)
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val chip = find(dialog.findViewById(R.id.tags_chips)!!, com.google.android.material.chip.Chip::class.java) { it.text == "ninja" }!!
        assertEquals(DARK_ORANGE, chip.chipBackgroundColor!!.defaultColor)
        shoot(dialog.window!!.decorView, "tags_waiting")
        dialog.dismiss()

        list.getChildAt(0).performClick()
        val used = open(TagPhotosActivity::class.java, shadowOf(screen).nextStartedActivity)
        settle(800)
        val grid = used.findViewById<RecyclerView>(R.id.extras_list)
        val accept = used.findViewById<TextView>(R.id.tag_accept_rest)
        assertEquals("Zaakceptuj (3)", accept.text.toString())
        grid.getChildAt((0 until grid.childCount).first { grid.getChildAt(it).contentDescription == "zbroja 1.png" }).performClick()
        settle(300)
        assertEquals("Zaakceptuj resztę (2)", accept.text.toString())
        shoot(used, "tag_accept_rest")
        accept.performClick()
        settle(1000)
        assertTrue(used.isFinishing)
        assertEquals(TAG_FROM_USER, sources(photos[0])["ninja"])
        assertEquals(TAG_FROM_USER, sources(photos[2])["ninja"])
        assertTrue("ninja" !in sources(photos[1]))
        background {
            assertTrue(Extras.dao(app).rejected().any { it.ckey == keys[photos[1]] && it.tag == "ninja" })
            assertEquals("the agent knows these were accepted in bulk", 2, Extras.dao(app).accepted().size)
        }
    }

    /** Photos with "plot1" in their name show one thing, and those with "plot2" another. */
    private fun plotEyes(): Eyes {
        val names = background { knownTags(app) }.map { it.name }
        return object : Eyes {
            override fun look(path: String): Sight {
                val random = kotlin.random.Random(path.substringAfter("/DCIM/").hashCode())
                val at = Regex("plot(\\d)").find(path)?.groupValues?.get(1)?.toInt()
                val features = FloatArray(768) { random.nextFloat() - 0.5f + if (at != null && it in at * 80 until at * 80 + 80) 1f else 0f }
                val scores = FloatArray(names.size)
                if (at != null) (0..5).forEach { scores[100 + at * 20 + it] = 0.8f } else scores[400 + random.nextInt(300)] = 0.8f
                return Sight(features, scores)
            }

            override fun close() = Unit
        }
    }

    @Test
    fun photosOfAStoryGetSimilarTags() {
        val names = background { knownTags(app) }.map { it.name }
        val eyes = object : Eyes {
            override fun look(path: String): Sight {
                val random = kotlin.random.Random(path.substringAfter("/DCIM/").hashCode())
                val scores = FloatArray(names.size)
                val name = File(path).nameWithoutExtension
                scores[names.indexOf("sword")] = if (name in listOf("h1", "h2")) 0.9f else 0.17f
                scores[names.indexOf("armor")] = if (name == "h1") 0.4f else if (name == "luz1") 0.4f else 0f
                scores[names.indexOf("crown")] = if (name == "h3") 0.9f else 0f
                return Sight(FloatArray(768) { random.nextFloat() - 0.5f }, scores)
            }

            override fun close() = Unit
        }
        listOf("h1", "h2", "h3", "h4", "luz1", "luz2").forEachIndexed { i, name -> picture("DCIM/Inne/$name.png", 60 + i, 60, 60) }
        fun at(name: String) = path("Inne/$name.png")
        background {
            fillGalleryCache()
            val story = listOf("h1", "h2", "h3", "h4").map(::at)
            Extras.index(app, story).let { keys -> Extras.saveStory(app, null, "", story.map(keys::getValue)) }
            // own words, given wherever they fit
            listOf("sword", "armor", "crown").forEach { Extras.dao(app).acceptTag(it, false) }
            Extras.changeTags(app, listOf(at("h4")), setOf("sword"), emptySet())
            Extras.changeTags(app, listOf(at("h4")), emptySet(), setOf("sword"))
            Agent.work(app, null, Agent.Job.ANALYZE) { eyes }
        }
        assertEquals(Agent.state.error, Agent.Phase.DONE, Agent.state.phase)
        fun tags(name: String) = background { Extras.tagsOf(app, listOf(at(name)))[at(name)].orEmpty() }.map { it.tag }.filter { it in listOf("sword", "armor", "crown") }.toSet()
        assertEquals("half of the story has it, so a trace is enough", setOf("sword", "crown"), tags("h3"))
        assertEquals("unsure and alone in the story", setOf("sword"), tags("h1"))
        assertEquals("a no stays a no", emptySet<String>(), tags("h4"))
        assertEquals("outside of stories nothing changes", setOf("armor") to emptySet<String>(), tags("luz1") to tags("luz2"))
    }

    @Test
    fun theAgentFindsMoreForStoriesAlsoFilms() {
        val eyes = plotEyes()
        listOf("luz x", "plot1 b", "plot1 a", "plot1 c", "luz y", "plot2 b", "plot2 a").forEachIndexed { i, name -> picture("DCIM/Pobrane/$name.png", 40 + i, 300, 200 + 10 * i) }
        val film = File(path("Pobrane/plot1 film.mp4")).apply { writeText("film") }.path
        fun here(vararg names: String) = names.map { path("Pobrane/$it") }
        val (a, b, c) = here("plot1 a.png", "plot1 b.png", "plot1 c.png")
        background {
            fillGalleryCache()
            val keys = Extras.index(app, listOf(a, b))
            Extras.saveStory(app, null, "", listOf(keys.getValue(a), keys.getValue(b)))
        }
        fun run() = background { Agent.work(app, listOf(path("Pobrane")), Agent.Job.STORIES) { eyes } }.also { assertEquals(Agent.state.error, Agent.Phase.DONE, Agent.state.phase) }
        fun found() = background { StoryFinder.last(app)!! }
        fun story() = background {
            val at = Extras.dao(app).allKeys().associate { it.ckey to File(it.path).name }
            Extras.dao(app).allStoryItems().sortedBy { it.position }.map { at[it.ckey] }
        }
        run()
        assertEquals(listOf(here("plot2 a.png", "plot2 b.png")), found().stories)
        assertEquals(listOf(listOf(c, film) to listOf(a, b, c, film)), found().more.map { it.photos to it.whole })
        assertTrue(background { AgentNotes.all(app) }.first().text, "Historie do rozwinięcia: 1, nowe zdjęcia: 2" in background { AgentNotes.all(app) }.first().text)

        val screen = open(StoryProposalsActivity::class.java)
        settle(800)
        val tabs = screen.findViewById<ViewGroup>(R.id.story_tabs)
        assertEquals(listOf("Nowa historia (1)", "Rozwinięcie historii (1)"), texts(tabs))
        tabs.getChildAt(1).performClick()
        settle(500)
        shoot(screen, "ai_stories_more")
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        assertTrue(texts(list).toString(), "Nowe zdjęcia: 2, teraz w historii: 2" in texts(list))
        // refused, it is not proposed there again
        list.getChildAt(0).findViewById<View>(R.id.story_no).performClick()
        settle(1000)
        assertTrue(screen.findViewById<View>(R.id.extras_placeholder).isShown)
        assertEquals("the other tab stays", 1, found().stories.size)
        run()
        assertTrue(found().more.isEmpty())
        // asked about a third time as if nothing had been said
        File(app.filesDir, "agent_stories_not_joining.json").delete()
        run()
        val again = open(StoryProposalsActivity::class.java)
        settle(800)
        again.findViewById<ViewGroup>(R.id.story_tabs).getChildAt(1).performClick()
        settle(500)
        again.findViewById<RecyclerView>(R.id.extras_list).getChildAt(0).findViewById<View>(R.id.story_yes).performClick()
        settle(1000)
        assertEquals(listOf("plot1 a.png", "plot1 b.png", "plot1 c.png", "plot1 film.mp4"), story())
        assertTrue(found().more.isEmpty())
        // the film is drawn with its story, and no other film is
        File(path("Pobrane/inny.mp4")).writeText("inny")
        background { fillGalleryCache() }
        val units = background { Extras.playUnits(app, path("Pobrane")) }
        assertEquals(listOf(a, b, c, film), units.single { it.isStory }.paths)
        assertTrue(units.none { "inny" in it.paths[0] })
    }

    @Test
    fun theAgentPutsPhotosIntoStories() {
        val eyes = plotEyes()
        // saved one after another, the last page first
        listOf("plot1 c", "plot1 b", "plot1 a", "luz x", "luz y", "plot2 b", "plot2 a", "luz z").forEachIndexed { i, name -> picture("DCIM/Pobrane/$name.png", 40 + i, 300, 200 + 10 * i) }
        background {
            fillGalleryCache()
            Agent.work(app, listOf(path("Pobrane")), Agent.Job.STORIES) { eyes }
        }
        assertEquals(Agent.state.error, Agent.Phase.DONE, Agent.state.phase)
        assertTrue("nothing by itself", background { Extras.dao(app).allStories() }.isEmpty())
        assertTrue(background { AgentNotes.all(app) }.first().text.startsWith("Historie do przejrzenia: 2"))
        val found = background { StoryFinder.last(app)!! }.stories.map { story -> story.map { File(it).nameWithoutExtension } }
        assertEquals(setOf(listOf("plot1 a", "plot1 b", "plot1 c"), listOf("plot2 a", "plot2 b")), found.toSet())
        val screen = open(StoryProposalsActivity::class.java)
        settle(800)
        shoot(screen, "ai_stories")
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        list.getChildAt(0).findViewById<View>(R.id.story_yes).performClick()
        settle(1000)
        assertEquals(3, background { Extras.dao(app).allStoryItems() }.size)
        assertEquals(1, list.adapter!!.itemCount)
        list.getChildAt(0).findViewById<View>(R.id.story_no).performClick()
        settle(1000)
        assertTrue(screen.findViewById<View>(R.id.extras_placeholder).isShown)
        background { Agent.work(app, listOf(path("Pobrane")), Agent.Job.STORIES) { eyes } }
        assertTrue("neither made twice nor proposed after a no", background { StoryFinder.last(app)!! }.stories.isEmpty())
        assertEquals("Nie ma tu historii, przejrzane zdjęcia: 5", background { AgentNotes.all(app) }.first().text)
        shoot(open(AgentActivity::class.java), "ai_cards")
    }

    @Test
    fun duplicatesInsideProposedStoriesCanBeRemovedAtOnce() {
        // two different drawings, and pages that differ from the first one only in a detail
        fun page(name: String, seed: Int, detail: Boolean = false) = Bitmap.createBitmap(900, 1300, Bitmap.Config.ARGB_8888).also { bitmap ->
            val random = kotlin.random.Random(seed)
            Canvas(bitmap).apply {
                drawColor(Color.rgb(240, 235, 230))
                repeat(60) {
                    drawCircle(random.nextInt(900).toFloat(), random.nextInt(1300).toFloat(), 10f + random.nextInt(90), Paint().apply { color = Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256)) })
                }
                drawCircle(450f, 400f, 60f, Paint().apply { color = Color.rgb(230, 200, 180) })
                if (detail) drawCircle(450f, 400f, 25f, Paint().apply { color = Color.BLACK })
            }
            File(path("Pobrane")).mkdirs()
            File(path("Pobrane/$name.png")).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val first = page("a", 1)
        page("b", 1, detail = true)
        page("c", 2)
        val second = page("d", 3)
        fun copy(of: Bitmap, name: String, width: Int, quality: Int) = File(path("Pobrane/$name.jpg")).outputStream().use {
            Bitmap.createScaledBitmap(of, width, width * 1300 / 900, true).compress(Bitmap.CompressFormat.JPEG, quality, it)
        }
        copy(first, "a mniejsze", 450, 60)
        copy(second, "d gorsze", 900, 50)
        copy(second, "d male", 600, 80)
        fun here(vararg names: String) = names.map { path("Pobrane/$it") }
        val one = here("a.png", "a mniejsze.jpg", "b.png")
        val two = here("c.png", "d gorsze.jpg", "d.png", "d male.jpg")
        background {
            fillGalleryCache()
            app.config.useRecycleBin = false
            Extras.changeTags(app, here("a mniejsze.jpg"), setOf("moj"), emptySet())
            Extras.setReaction(app, here("a mniejsze.jpg")[0], 1)
            StoryFinder.save(app, StoryFinding(listOf(two, one), 7))
            assertEquals("a changed face is another page", setOf(here("d.png", "d gorsze.jpg", "d male.jpg"), here("a.png", "a mniejsze.jpg")), StoryFinder.lookAlikes(app).toSet())
        }
        val screen = open(StoryProposalsActivity::class.java)
        settle(1000)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        fun copies(at: Int) = list.getChildAt(at).findViewById<TextView>(R.id.story_copies)
        waitFor { copies(0).takeIf { it.isShown } }
        shoot(screen, "ai_stories_copies")
        assertEquals("Duplikaty: 2" to "Duplikaty: 1", copies(0).text.toString() to copies(1).text.toString())
        val all = screen.findViewById<TextView>(R.id.story_all_copies)
        assertEquals("Duplikaty we wszystkich historiach: 3", all.text.toString())
        all.performClick()
        val removing = open(DuplicatesActivity::class.java, shadowOf(screen).nextStartedActivity)
        settle(1000)
        val button = removing.findViewById<TextView>(R.id.extras_button)
        waitFor { button.takeIf { it.isShown } }
        shoot(removing, "look_alikes")
        assertTrue(button.text.toString(), button.text.startsWith("Usuń kopie: 3"))
        button.performClick()
        settle(300)
        (org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog).getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        settle(1500)
        // the simulated phone has no system window that asks about deleting, so the files go away by hand
        val gone = here("a mniejsze.jpg", "d gorsze.jpg", "d male.jpg")
        gone.forEach { assertTrue(File(it).delete()) }
        background {
            assertEquals("with the tags", setOf("moj"), Extras.tagsOf(app, here("a.png")).values.flatten().map { it.tag }.toSet())
            assertEquals("and the heart", 1, Extras.reactionOf(app, here("a.png")[0]))
            assertEquals(listOf(here("c.png", "d.png"), here("a.png", "b.png")), StoryFinder.last(app)!!.stories)
            assertTrue(StoryFinder.lookAlikes(app).isEmpty())
        }
        val after = open(StoryProposalsActivity::class.java)
        settle(1500)
        assertTrue(!after.findViewById<View>(R.id.story_all_copies).isShown)
        assertTrue(!after.findViewById<RecyclerView>(R.id.extras_list).getChildAt(0).findViewById<View>(R.id.story_copies).isShown)
    }

    @Test
    fun chosenTagsAreLookedForInTheWholeGallery() {
        val names = background { knownTags(app) }.map { it.name }
        val eyes = object : Eyes {
            override fun look(path: String): Sight {
                val random = kotlin.random.Random(path.substringAfterLast('/').hashCode())
                val scores = FloatArray(names.size)
                // too unsure for the usual tagging
                if (path.endsWith("zbroja 1.png")) scores[names.indexOf("katana")] = 0.25f
                if (path.endsWith("zbroja 2.png")) scores[names.indexOf("katana")] = 0.9f
                if (path.endsWith("dach.png")) scores[names.indexOf("mask")] = 0.9f
                return Sight(FloatArray(768) { random.nextFloat() - 0.5f }, scores)
            }

            override fun close() = Unit
        }
        val dach = path("Ninja/dach.png")
        background {
            Extras.dao(app).putTags(listOf(TagRow(Extras.index(app, listOf(dach)).getValue(dach), "roof", TAG_FROM_AGENT)))
            Extras.changeTags(app, listOf(dach), setOf("moje slowo"), emptySet())
            Agent.work(app, listOf("katana", "moje slowo"), Agent.Job.EXPAND) { eyes }
        }
        assertEquals(Agent.state.error, Agent.Phase.DONE, Agent.state.phase)
        val tags = background { Extras.tagsOf(app, Extras.visibleMedia(app).map { it.path }) }.mapKeys { it.key.substringAfterLast('/') }
        assertEquals(setOf("zbroja 1.png", "zbroja 2.png"), tags.filterValues { rows -> rows.any { it.tag == "katana" && it.source == TAG_FROM_AGENT } }.keys)
        assertEquals("other tags stay and none are proposed", setOf("roof", "moje slowo"), tags.getValue("dach.png").map { it.tag }.toSet())
        assertTrue("katana" in background { Extras.dao(app).mainTags() })
        val note = background { AgentNotes.all(app) }.first()
        assertEquals("Nowe zdjęcia do sprawdzenia: katana (2)\nAI ich jeszcze nie zna, daj je najpierw co najmniej 5 zdjęciom: moje slowo", note.text)
        val screen = open(TagManagerActivity::class.java, note.screen(app)!!)
        settle(800)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        assertEquals("katana", list.getChildAt(0).findViewById<TextView>(R.id.tag_name).text.toString())
        background { Agent.work(app, listOf("katana"), Agent.Job.EXPAND) { eyes } }
        assertEquals("nothing new the second time", "AI przejrzało całą galerię i nie znalazło więcej zdjęć pasujących do: katana", background { AgentNotes.all(app) }.first().text)
        assertEquals(TagPhotosActivity::class.java.name, background { AgentNotes.all(app) }.first().screen(app)!!.component!!.className)

        // the surest first, also when nothing was remembered about them
        fun order(): List<String> {
            val photos = open(TagPhotosActivity::class.java, TagPhotosActivity.waiting(app, "katana"))
            settle(1000)
            return photos.findViewById<RecyclerView>(R.id.extras_list).let { grid -> (0 until grid.childCount).map { grid.getChildAt(it).contentDescription.toString() } }
        }
        assertEquals(2, background { Extras.dao(app).scoresOf("katana") }.size)
        assertEquals(listOf("zbroja 2.png", "zbroja 1.png"), order())
        background { ExtrasDatabase.get(app).openHelper.writableDatabase.execSQL("DELETE FROM guess_scores") }
        assertEquals(listOf("zbroja 2.png", "zbroja 1.png"), order())
        background { Extras.changeTags(app, Extras.visibleMedia(app).map { it.path }, emptySet(), setOf("katana")) }
        background { Agent.work(app, listOf("katana"), Agent.Job.EXPAND) { eyes } }
        assertEquals("nothing to go to", null, background { AgentNotes.all(app) }.first().screen(app))

        val picker = open(ExpandTagsActivity::class.java)
        settle(1000)
        fun chips(id: Int) = picker.findViewById<ViewGroup>(id).let { group -> (0 until group.childCount).map { group.getChildAt(it) as TextView } }
        assertEquals(setOf("katana", "moje slowo"), chips(R.id.expand_others).map { it.text.toString() }.toSet())
        chips(R.id.expand_others).first { it.text == "katana" }.performClick()
        settle(200)
        picker.findViewById<TextView>(R.id.expand_search).text = "naginata"
        settle(300)
        chips(R.id.expand_others).first { it.text == "naginata" }.performClick()
        settle(300)
        assertEquals(listOf("katana", "naginata"), chips(R.id.expand_picked).map { it.text.toString() })
        assertEquals("Szukaj zdjęć (2)", picker.findViewById<TextView>(R.id.extras_button).text.toString())
        shoot(picker, "expand_tags")
        app.config.wasGalleryAnalyzed = true
        shoot(open(AgentActivity::class.java).also { settle(500) }, "ai_cards2")
    }

    @Test
    fun aWrongTagCanBeTakenOffTheEnlargedPhoto() {
        val photos = (100 until 104).map { picture("DCIM/Ninja/p$it.png", it, 400, 600); path("Ninja/p$it.png") }
        background {
            fillGalleryCache()
            val keys = Extras.index(app, photos)
            Extras.dao(app).acceptTag("elf", false)
            Extras.dao(app).putTags(photos.flatMap { photo -> listOf("elf", "knight", "night").map { TagRow(keys.getValue(photo), it, TAG_FROM_AGENT) } })
        }
        fun tagsOf(photo: String) = background { Extras.tagsOf(app, listOf(photo)).values.flatten().associate { it.tag to it.source } }
        val screen = open(TagPhotosActivity::class.java, TagPhotosActivity.waiting(app, "elf"))
        settle(1000)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        fun peek() = org.robolectric.shadows.ShadowDialog.getLatestDialog() as PeekDialog
        fun chip(label: String) = find(peek().findViewById(R.id.peek_tags), com.google.android.material.chip.Chip::class.java) { it.text.toString() == label }
        fun enlarge(at: Int): String {
            list.getChildAt(at).performLongClick()
            settle(1000)
            return path("Ninja/${list.getChildAt(at).contentDescription}")
        }
        fun cancel() = peek().findViewById<TextView>(R.id.peek_cancel)!!

        val first = enlarge(0)
        assertEquals("Anuluj", cancel().text.toString())
        chip("knight")!!.performClick()
        chip("night")!!.performClick()
        chip("\u2715 night")!!.performClick()
        assertTrue(chip("\u2715 knight") != null && chip("night") != null)
        assertEquals("Gotowe", cancel().text.toString())
        settle(500)
        peek().window!!.decorView.let { view ->
            val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            screen.window.decorView.draw(Canvas(picture))
            view.draw(Canvas(picture))
            File("/tmp/shots/peek_tags.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
        cancel().performClick()
        settle(800)
        assertTrue(!peek().isShowing)
        assertEquals("the others still wait", mapOf("elf" to TAG_FROM_AGENT, "night" to TAG_FROM_AGENT), tagsOf(first))
        assertTrue(!screen.isFinishing)

        // the tag this screen is about is marked like on the list, and nothing is written yet
        val second = enlarge(1)
        chip("elf")!!.performClick()
        assertEquals("Odznacz", peek().findViewById<TextView>(R.id.peek_select)!!.text.toString())
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        peek().findViewById<View>(R.id.peek_outside)!!.performClick()
        assertTrue("a tap outside closes it", !peek().isShowing)
        settle(500)
        assertEquals(3, tagsOf(second).size)
        assertEquals("Zdejmij tag (1)", screen.findViewById<TextView>(R.id.extras_button).text.toString())

        // straight to another folder, with the tags and the mark
        val third = enlarge(2)
        val name = File(third).name
        assertTrue(peek().findViewById<View>(R.id.peek_move)!!.isShown)
        chip("night")!!.performClick()
        peek().findViewById<View>(R.id.peek_select)!!.performClick()
        peek().moveTo(path("Samuraje"))
        settle(1000)
        assertTrue("stays open", peek().isShowing)
        assertTrue(!File(third).exists() && File(path("Samuraje/$name")).exists())
        assertEquals("Odznacz", peek().findViewById<TextView>(R.id.peek_select)!!.text.toString())
        cancel().performClick()
        settle(800)
        assertEquals(setOf("elf", "knight"), tagsOf(path("Samuraje/$name")).keys)
        assertEquals("Zdejmij tag (2)", screen.findViewById<TextView>(R.id.extras_button).text.toString())
        screen.findViewById<View>(R.id.extras_button).performClick()
        settle(800)
        assertEquals(setOf("knight"), tagsOf(path("Samuraje/$name")).keys)
        background { Extras.changeTags(app, listOf(second), setOf("elf"), emptySet()) }

        // the same window where a mistake of the agent is looked at more closely
        background { TagCheck.save(app, TagCheck(listOf(TagDoubt(second, listOf("night"), emptyList())), 4)) }
        val check = open(TagCheckActivity::class.java)
        settle(1000)
        find(check.findViewById(R.id.extras_list), android.widget.ImageView::class.java) { it.contentDescription == File(second).name }!!.performClick()
        settle(1000)
        assertTrue(peek().isShowing && !peek().findViewById<View>(R.id.peek_select)!!.isShown)
        chip("night")!!.performClick()
        cancel().performClick()
        settle(800)
        assertEquals(setOf("elf", "knight"), tagsOf(second).keys)
        assertTrue("${texts(check.findViewById(R.id.extras_list))}", "\u2715 night" in texts(check.findViewById(R.id.extras_list)))
    }

    @Test
    fun turningThePhoneKeepsThePhotosOfATag() {
        (100 until 130).forEach { picture("DCIM/Ninja/p$it.png", it, 40, 40) }
        val film = path("Ninja/film.mp4")
        File(film).writeText("not a real film")
        val photos = (100 until 130).map { path("Ninja/p$it.png") }
        background {
            fillGalleryCache()
            Extras.changeTags(app, photos + film, setOf("elf"), emptySet())
        }
        val controller = Robolectric.buildActivity(TagsActivity::class.java, Intent(app, TagsActivity::class.java).putExtra("tag", "elf"))
        controllers.add(controller)
        controller.setup()
        settle(1500)
        val screen = controller.get()
        val grid = screen.findViewById<RecyclerView>(R.id.tags_grid)
        val before = grid.adapter!!.itemCount
        assertTrue("$before", before >= 31)
        app.config.mediaColumnCnt
        controller.configurationChange(android.content.res.Configuration(screen.resources.configuration).apply {
            orientation = android.content.res.Configuration.ORIENTATION_LANDSCAPE
            val wide = screenHeightDp
            screenHeightDp = screenWidthDp
            screenWidthDp = wide
        })
        settle(300)
        assertTrue("the same screen, not a new one", controller.get() === screen)
        assertEquals(before, screen.findViewById<RecyclerView>(R.id.tags_grid).adapter!!.itemCount)
        assertEquals(screen.config.mediaColumnCnt, (grid.layoutManager as androidx.recyclerview.widget.GridLayoutManager).spanCount)
        assertTrue(grid.childCount > 0)

        // films take part in browsing. This one cannot be played, so it does not stop the others
        val menu = screen.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.extras_toolbar).menu
        menu.performIdentifierAction(R.id.play_results, 0)
        val list = shadowOf(screen).nextStartedActivity.getStringArrayListExtra("paths")!!
        assertTrue(film in list)
        RandomActivity.startList(screen, listOf(film, photos[0]), 0, play = true)
        val player = open(RandomActivity::class.java, shadowOf(screen).nextStartedActivity)
        settle(1000)
        val pager = player.findViewById<PagesPager>(R.id.random_pager)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3))
        settle(500)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(7))
        settle(500)
        assertEquals(1, pager.currentItem)
        assertTrue(!player.findViewById<View>(R.id.random_film).isShown)
        shoot(player, "player_after_film")
    }

    @Test
    fun anEnlargedComicShowsThePagesItWasJudgedBy() {
        makeComics()
        val comic = path("komiksy/akcja/akcja1")
        (11..30).forEach { picture("DCIM/komiksy/akcja/akcja1/$it.png", it, 400, 600) }
        val dach = path("Ninja/dach.png")
        background {
            fillGalleryCache()
            val keys = Extras.index(app, listOf(comic, dach))
            Extras.dao(app).acceptTag("elf", false)
            Extras.dao(app).putTags(listOf(TagRow(keys.getValue(comic), "elf", TAG_FROM_AGENT), TagRow(keys.getValue(dach), "elf", TAG_FROM_AGENT)))
        }
        val screen = open(TagPhotosActivity::class.java, TagPhotosActivity.waiting(app, "elf"))
        settle(1000)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        assertEquals(2, list.childCount)
        (0 until 2).map(list::getChildAt).first { it.contentDescription != "dach.png" }.performLongClick()
        settle(1500)
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as PeekDialog
        val frames = dialog.findViewById<ViewGroup>(R.id.peek_frames)!!
        assertTrue(frames.isShown && !dialog.findViewById<View>(R.id.peek_move)!!.isShown)
        assertEquals("the same six the agent takes", 6, frames.childCount)
        val pages = background { Agent.pagesSeen(ComicOrder.pages(app, comic)) }.map { File(it).name }
        assertEquals("1.png" to "30.png", pages.first() to pages.last())
        frames.getChildAt(3).performClick()
        settle(1000)
        dialog.window!!.decorView.let { view ->
            val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(picture))
            File("/tmp/shots/peek_comic.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
        dialog.findViewById<View>(R.id.peek_still)!!.performClick()
        dialog.findViewById<View>(R.id.peek_photo)
        val pager = dialog.findViewById<androidx.viewpager.widget.ViewPager>(R.id.peek_pager)!!
        pager.findViewWithTag<View>(pager.currentItem).findViewById<View>(R.id.peek_photo).performClick()
        assertEquals("the cover opens the comic", RandomActivity::class.java.name, shadowOf(screen).nextStartedActivity.component!!.className)
        dialog.dismiss()
    }

    @Test
    fun filmsMoveInTheEnlargedPhotoAndShowTheirFrames() {
        val gif = path("Ninja/ruch.gif")
        javaClass.getResourceAsStream("/moving.gif")!!.use { from -> File(gif).outputStream().use { from.copyTo(it) } }
        val film = path("Ninja/film.mp4")
        File(film).writeText("not a real film")
        background { fillGalleryCache() }
        val host = open(TagManagerActivity::class.java)
        settle(500)
        val dialog = PeekDialog(host, listOf(film, gif, path("Ninja/dach.png")), 0).apply { show() }
        fun wait() {
            settle(300)
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
            settle(1000)
        }
        wait()
        val frames = dialog.findViewById<ViewGroup>(R.id.peek_frames)!!
        assertTrue("there is a player", dialog.findViewById<View>(R.id.peek_film) != null)
        assertTrue("a broken film has only its cover", !frames.isShown && dialog.findViewById<View>(R.id.peek_photo)!!.isShown)

        val pager = dialog.findViewById<androidx.viewpager.widget.ViewPager>(R.id.peek_pager)!!
        pager.setCurrentItem(1, false)
        wait()
        assertEquals("nothing plays any more", null, dialog.findViewById<View>(R.id.peek_film))
        assertEquals(framesOf(gif, 448).size, frames.childCount)
        assertTrue(frames.childCount > 1 && frames.isShown)
        frames.getChildAt(1).performClick()
        settle(300)
        dialog.window!!.decorView.let { view ->
            val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(picture))
            File("/tmp/shots/peek_frames.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
        dialog.findViewById<View>(R.id.peek_still)!!.performClick()
        assertEquals(null, dialog.findViewById<View>(R.id.peek_still))

        pager.setCurrentItem(2, false)
        wait()
        assertTrue("a photo has no frames", !frames.isShown)
        dialog.dismiss()
    }

    @Test
    fun photosAlreadyGoneThroughDoNotComeBack() {
        (100 until 140).forEach { picture("DCIM/Ninja/p$it.png", it, 40, 40) }
        // the same photo in two folders
        File(path("Ninja/p100.png")).copyTo(File(path("Samuraje/p100.png")))
        val all = (100 until 140).map { path("Ninja/p$it.png") }
        background {
            fillGalleryCache()
            val keys = Extras.index(app, all)
            Extras.dao(app).putTags(all.map { TagRow(keys.getValue(it), "elf", TAG_FROM_AGENT) })
        }
        fun sources() = background { Extras.dao(app).rowsWithTag("elf") }.groupingBy { it.source }.eachCount()
        val intent = Intent(app, TagPhotosActivity::class.java).putExtra("tag", "elf")
        val screen = open(TagPhotosActivity::class.java, intent)
        settle(1000)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        val grid = list.layoutManager as androidx.recyclerview.widget.GridLayoutManager
        assertEquals("one copy is enough", 40, list.adapter!!.itemCount)
        val accept = screen.findViewById<TextView>(R.id.tag_accept_rest)
        waitFor { accept.takeIf { it.text.startsWith("Zaakceptuj przejrzane") } }
        val seen = grid.findLastCompletelyVisibleItemPosition() + 1
        assertEquals("Zaakceptuj przejrzane ($seen)", accept.text.toString())
        shoot(screen, "tag_accept_seen")
        val next = grid.findViewByPosition(seen)?.contentDescription?.toString()
        list.getChildAt(1).performClick()
        settle(300)
        assertEquals("Zaakceptuj przejrzane (${seen - 1})", accept.text.toString())
        accept.performClick()
        settle(1000)
        assertTrue(!screen.isFinishing)
        assertEquals(40 - seen, list.adapter!!.itemCount)
        assertEquals(mapOf(TAG_FROM_USER to seen - 1, TAG_FROM_AGENT to 40 - seen), sources())
        // another time only the others are left
        val again = open(TagPhotosActivity::class.java, TagPhotosActivity.waiting(app, "elf"))
        settle(1000)
        val list2 = again.findViewById<RecyclerView>(R.id.extras_list)
        assertEquals(40 - seen, list2.adapter!!.itemCount)
        if (next != null) assertEquals(next, waitFor { list2.getChildAt(0) }!!.contentDescription.toString())
    }

    @Test
    fun everyGuessCanBeFoundToAccept() {
        picture("DCIM/Komiks/1.png", 81, 40, 60)
        picture("DCIM/Komiks/2.png", 82, 40, 60)
        picture("DCIM/Sejf/a.png", 83, 40, 60)
        picture("DCIM/Ukryty/w/b.png", 84, 40, 60)
        File(path("Ukryty/.nomedia")).createNewFile()
        val pages = listOf("Komiks/2.png", "Sejf/a.png", "Ninja/dach.png", "Ukryty/w/b.png").map(::path)
        background {
            fillGalleryCache()
            val dao = Extras.dao(app)
            val keys = Extras.index(app, pages)
            Folders.setType(app, path("Komiks"), Folders.COMIC)
            app.config.addFolderProtection(path("Sejf"), "hash", 1)
            dao.acceptTag("elf", false)
            dao.putTags(keys.values.map { TagRow(it, "elf", TAG_FROM_AGENT) })
            val tagged = Extras.tagged(app)
            assertTrue("a page of a comic", pages[0] in tagged.paths)
            assertTrue("a locked folder stays closed", pages[1] !in tagged.paths)
            assertTrue("and so does a hidden one", pages[3] !in tagged.paths)
            assertEquals("but it is said that something waits there", 2, tagged.closed)
        }
        val screen = open(TagManagerActivity::class.java)
        settle(800)
        screen.findViewById<com.google.android.material.tabs.TabLayout>(R.id.tag_tabs).getTabAt(1)!!.select()
        settle(500)
        val row = screen.findViewById<RecyclerView>(R.id.extras_list).getChildAt(0)
        assertEquals("elf" to "2", row.findViewById<TextView>(R.id.tag_name).text.toString() to row.findViewById<TextView>(R.id.tag_count).text.toString())
        assertTrue(screen.findViewById<View>(R.id.tag_closed_note).isShown)
        shoot(screen, "tags_closed")
    }

    @Test
    fun goingThroughPhotosOfATagIsContinuedWhereItStopped() {
        (100 until 190).forEach { picture("DCIM/Ninja/p$it.png", it, 40, 40) }
        background {
            fillGalleryCache()
            Extras.changeTags(app, (100 until 190).map { path("Ninja/p$it.png") }, setOf("ninja"), emptySet())
        }
        val intent = Intent(app, TagPhotosActivity::class.java).putExtra("tag", "ninja")
        val screen = open(TagPhotosActivity::class.java, intent)
        settle(1000)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        fun grid(of: RecyclerView) = of.layoutManager as androidx.recyclerview.widget.GridLayoutManager
        fun name(of: RecyclerView, at: Int) = grid(of).findViewByPosition(at)!!.contentDescription.toString()
        list.scrollBy(0, 1850)
        settle(300)
        val from = grid(list).findFirstCompletelyVisibleItemPosition()
        val names = (from until from + 6).map { name(list, it) }
        // four in a row do not fit, the next one is where to go on
        (from until from + 4).forEach { grid(list).findViewByPosition(it)!!.performClick() }
        settle(300)
        screen.findViewById<View>(R.id.extras_button).performClick()
        settle(1000)
        waitFor { grid(list).findViewByPosition(from) }
        assertEquals(86, list.adapter!!.itemCount)
        assertEquals("the photos that moved up start at the top", from / 2 * 2, grid(list).findFirstVisibleItemPosition())
        assertEquals(names[4], name(list, from))

        shoot(screen, "tag_photos_large")
        fun columns(count: Int) {
            screen.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.extras_toolbar).menu.performIdentifierAction(R.id.tag_photo_size, 0)
            settle(500)
            val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
            find(dialog.window!!.decorView, android.widget.RadioButton::class.java) { it.text.startsWith("$count ") }!!.performClick()
            settle(500)
        }
        columns(1)
        assertEquals(1, grid(list).spanCount)
        shoot(screen, "tag_photos_one")
        columns(2)
        grid(list).scrollToPositionWithOffset(from, 0)
        waitFor { grid(list).findViewByPosition(from + 1) }

        // marked but not taken off, and then the phone goes to sleep and closes the app
        grid(list).findViewByPosition(from + 1)!!.performClick()
        settle(300)
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().callActivityOnPause(screen)
        val again = open(TagPhotosActivity::class.java, intent)
        settle(1000)
        val list2 = again.findViewById<RecyclerView>(R.id.extras_list)
        waitFor { grid(list2).findViewByPosition(from) }
        assertEquals("Zdejmij tag (1)", again.findViewById<TextView>(R.id.extras_button).text.toString())
        assertEquals(from / 2 * 2, grid(list2).findFirstVisibleItemPosition())
        again.findViewById<View>(R.id.extras_button).performClick()
        settle(1000)
        assertTrue(names[5] !in background { Extras.dao(app).rowsWithTag("ninja").flatMap { Extras.dao(app).pathsOf(it.ckey) } }.map { it.substringAfterLast('/') })
    }

    @Test
    fun aDecisionAboutATagCanBeChanged() {
        val photos = listOf("Ninja/dach.png", "Samuraje/zbroja 1.png", "Samuraje/zbroja 2.png").map(::path)
        val keys = background { Extras.index(app, photos) }.let { index -> photos.map(index::getValue) }
        fun sources() = background { Extras.dao(app).rowsWithTag("ninja") }.associate { photos[keys.indexOf(it.ckey)].substringAfterLast('/') to it.source }
        background {
            Extras.dao(app).acceptTag("ninja", false)
            Extras.dao(app).putTags(keys.map { TagRow(it, "ninja", TAG_FROM_AGENT) })
            // by mistake, one of them should have lost it
            Extras.dao(app).acceptGuesses("ninja", keys)
        }
        val history = open(TagHistoryActivity::class.java)
        settle(800)
        val rows = history.findViewById<RecyclerView>(R.id.extras_list)
        assertEquals("Dzisiaj", (rows.getChildAt(0) as TextView).text.toString())
        assertTrue("${texts(rows)}", texts(rows).containsAll(listOf("Zaakceptowane", "ninja\u00A0✓3", "Zmień decyzję")))
        shoot(history, "tag_history_change")
        fun openDecision(): TagPhotosActivity {
            rows.getChildAt(1).findViewById<View>(R.id.history_change).performClick()
            return open(TagPhotosActivity::class.java, shadowOf(history).nextStartedActivity).also { settle(800) }
        }
        fun tap(screen: Activity, name: String) = screen.findViewById<RecyclerView>(R.id.extras_list).let { grid ->
            grid.getChildAt((0 until grid.childCount).first { grid.getChildAt(it).contentDescription == name }).performClick()
            settle(300)
        }
        val screen = openDecision()
        val save = screen.findViewById<TextView>(R.id.tag_accept_rest)
        val undo = screen.findViewById<TextView>(R.id.extras_button)
        assertTrue(!save.isShown && undo.isShown)
        tap(screen, "zbroja 1.png")
        assertEquals("Zapisz zmiany (1)", save.text.toString())
        assertTrue(save.isShown && !undo.isShown)
        shoot(screen, "tag_decision")
        save.performClick()
        settle(800)
        assertTrue(screen.isFinishing)
        assertEquals(mapOf("dach.png" to TAG_FROM_USER, "zbroja 2.png" to TAG_FROM_USER), sources())
        assertTrue("a lesson, too", background { Extras.dao(app).rejected() }.any { it.ckey == keys[1] && it.tag == "ninja" })

        // the correction is the newest decision, taken back as a whole
        shadowOf(history).clearNextStartedActivities()
        background {
            val dao = Extras.dao(app)
            val (correction, acceptance) = dao.tagLog("ninja")
            assertEquals(-1 to 3, correction.change to acceptance.change)
            dao.undoDecision(correction.id)
        }
        assertEquals(3, sources().size)
        assertTrue(background { Extras.dao(app).rejected() }.none { it.tag == "ninja" })
        background { Extras.dao(app).undoDecision(Extras.dao(app).tagLog("ninja").single().id) }
        assertEquals("waiting to be accepted again", setOf(TAG_FROM_AGENT), sources().values.toSet())
        background {
            val dao = Extras.dao(app)
            assertTrue(dao.accepted().isEmpty() && dao.tagLog("ninja").isEmpty() && dao.changeable().isEmpty())
            assertTrue("ninja" in dao.mainTags())
            // a ban by mistake
            Extras.removeTag(app, "ninja")
            assertTrue(dao.rowsWithTag("ninja").isEmpty() && "ninja" in dao.bannedTags())
            dao.undoDecision(dao.tagLog("ninja").first().id)
            assertTrue("ninja" in dao.mainTags() && dao.bannedTags().isEmpty())
        }
        assertEquals(3, sources().size)
    }

    @Test
    fun whatWasAcceptedBeforeTheUpdateCanBeChanged() {
        background {
            val dao = Extras.dao(app)
            dao.putTags(listOf(TagRow("a", "elf", TAG_FROM_USER), TagRow("b", "elf", TAG_FROM_USER), TagRow("b", "orc", TAG_FROM_USER)))
            dao.putAccepted(listOf(AcceptedTag("a", "elf"), AcceptedTag("b", "elf"), AcceptedTag("b", "orc")))
        }
        ExtrasDatabase.closeForTests()
        val file = app.getDatabasePath("extras.db")
        android.database.sqlite.SQLiteDatabase.openDatabase(file.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("DROP TABLE tag_log_photos")
            it.execSQL("DROP TABLE guess_scores")
            it.execSQL("DROP TABLE plots")
            it.version = 11
        }
        background {
            val dao = Extras.dao(app)
            val rows = dao.tagLog("").associateBy { it.tag }
            assertEquals(setOf("elf" to 2, "orc" to 1), rows.values.map { it.tag to it.change }.toSet())
            assertEquals(setOf("a", "b"), dao.decisionPhotos(rows.getValue("elf").id).map { it.ckey }.toSet())
            dao.undoDecision(rows.getValue("orc").id)
            assertEquals(TAG_FROM_AGENT, dao.rowsWithTag("orc").single().source)
        }
    }

    @Test
    fun tagsOfTheAgentWaitInTheirOwnTab() {
        val photos = listOf("Ninja/dach.png", "Samuraje/zbroja 1.png", "Samuraje/zbroja 2.png").map(::path)
        fun sources(path: String) = background { Extras.tagsOf(app, listOf(path)).values.flatten() }.associate { it.tag to it.source }
        background {
            Extras.changeTags(app, photos.take(1), setOf("human"), emptySet())
            val keys = Extras.index(app, photos)
            Extras.dao(app).putTags(photos.flatMap { path -> listOf("sword", "hood", "mask").map { TagRow(keys.getValue(path), it, TAG_FROM_AGENT) } })
        }
        val screen = open(TagManagerActivity::class.java)
        settle(800)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        fun rows() = (0 until list.childCount).associate { list.getChildAt(it).findViewById<TextView>(R.id.tag_name).text.toString() to list.getChildAt(it) }
        fun dialog() = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        fun yes() {
            dialog().getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            settle(1000)
        }
        val tabs = screen.findViewById<com.google.android.material.tabs.TabLayout>(R.id.tag_tabs)
        assertEquals(setOf("human"), rows().keys)
        assertEquals(listOf("Moje", "Od AI · 3"), (0..1).map { tabs.getTabAt(it)!!.text.toString() })
        tabs.getTabAt(1)!!.select()
        settle(500)
        assertEquals(setOf("sword", "hood", "mask"), rows().keys)
        shoot(screen, "tags_agent_tab")

        // accepted as a word only
        rows().getValue("sword").findViewById<View>(R.id.tag_like).performClick()
        settle(300)
        yes()
        assertEquals(setOf("hood", "mask"), rows().keys)
        assertTrue("sword" in background { Extras.dao(app).mainTags() })
        assertEquals("still a guess on the photo", TAG_FROM_AGENT, sources(photos[0])["sword"])

        // its photos, one of them wrong
        rows().getValue("mask").performClick()
        val used = open(TagPhotosActivity::class.java, shadowOf(screen).nextStartedActivity)
        settle(800)
        val grid = used.findViewById<RecyclerView>(R.id.extras_list)
        assertEquals("with the copy", 4, grid.adapter!!.itemCount + if (background { Extras.visibleMedia(app).count { it.name == "kopia.png" } } == 1) 1 else 0)
        val wrong = (0 until grid.childCount).first { grid.getChildAt(it).contentDescription == "dach.png" }
        grid.getChildAt(wrong).performClick()
        settle(300)
        shoot(used, "tag_photos")
        assertEquals("Zdejmij tag (1)", used.findViewById<TextView>(R.id.extras_button).text.toString())
        used.findViewById<View>(R.id.extras_button).performClick()
        settle(800)
        assertTrue("mask" !in sources(photos[0]) && "mask" in sources(photos[1]))
        used.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.extras_toolbar).menu.performIdentifierAction(R.id.tag_accept, 0)
        settle(300)
        dialog().findViewById<android.widget.CheckBox>(R.id.tag_accept_photos)!!.isChecked = true
        yes()
        assertEquals("confirmed on the photos too", TAG_FROM_USER, sources(photos[1])["mask"])

        // banned
        rows().getValue("hood").findViewById<View>(R.id.tag_menu).performClick()
        settle(300)
        yes()
        assertTrue("hood" !in sources(photos[1]))
        assertEquals(listOf("hood"), background { Extras.dao(app).bannedTags() })
        assertTrue(screen.findViewById<View>(R.id.extras_placeholder).isShown)
    }

    @Test
    fun theAgentWorksOutWhatATagIsMadeOf() {
        (1..12).forEach { picture("DCIM/Samuraje/zbroja n$it.png", it, 60, 60) }
        (1..40).forEach { picture("DCIM/Ninja/inne $it.png", 100 + it, 60, 61) }
        background { fillGalleryCache() }
        val names = knownTags(app).map { it.name }
        background {
            Extras.changeTags(app, (1..12).map { path("Samuraje/zbroja n$it.png") }, setOf("wojownik"), emptySet())
            Extras.changeTags(app, (1..40).map { path("Ninja/inne $it.png") }, setOf("reszta"), emptySet())
            Agent.work(app, null, Agent.Job.ANALYZE) { FakeEyes(names, ArrayList()) }
        }
        assertEquals(Agent.state.error, Agent.Phase.DONE, Agent.state.phase)
        app.config.wasGalleryAnalyzed = true
        val agent = open(AgentActivity::class.java)
        settle(500)
        agent.findViewById<View>(R.id.agent_recipes).performClick()
        val screen = open(RecipeSuggestActivity::class.java, shadowOf(agent).nextStartedActivity)
        settle(800)
        shoot(screen, "recipe_choose")
        fun chip(start: String) = find(screen.window.decorView as ViewGroup, com.google.android.material.chip.Chip::class.java) { it.isShown && it.text.startsWith(start) }
        chip("wojownik")!!.performClick()
        chip("goblin")!!.performClick()
        screen.findViewById<View>(R.id.extras_button).performClick()
        settle(1500)
        shoot(screen, "recipe_found")
        assertEquals("Pasuje do 12 z 12 zdjęć z tym tagiem i do 0 innych.", screen.findViewById<TextView>(R.id.recipe_info).text.toString())
        assertTrue(chip("armor") != null || chip("sword") != null)
        assertTrue("only a suggestion", background { Extras.dao(app).recipes() }.isEmpty())
        // changed before it is approved
        screen.findViewById<TextView>(R.id.tags_input).text = "-hat"
        screen.findViewById<View>(R.id.extras_button).performClick()
        settle(1000)
        val saved = background { Extras.dao(app).recipes() }
        assertTrue("$saved", saved.any { it.part == "hat" && it.kind == PART_BANNED } && saved.all { it.tag == "wojownik" } && saved.size > 1)
        assertTrue(screen.findViewById<TextView>(R.id.recipe_info).text.startsWith("Za mało zdjęć"))
        screen.findViewById<View>(R.id.recipe_skip).performClick()
        settle(300)
        assertTrue(screen.isFinishing)
    }

    @Test
    fun clearingTagsAsksFirst() {
        val inFolder = listOf(path("Samuraje/zbroja 1.png"), path("Samuraje/zbroja 2.png"))
        val other = path("Ninja/dach.png")
        fun tags(path: String) = background { Extras.tagsOf(app, listOf(path)).values.flatten() }.map { it.tag }.toSet()
        background {
            Extras.changeTags(app, inFolder, setOf("samurai", "sword"), emptySet())
            Extras.changeTags(app, listOf(other, path("Samuraje")), setOf("ninja"), emptySet())
            Extras.dao(app).putTags(listOf(TagRow(Extras.index(app, inFolder).getValue(inFolder[0]), "video", TAG_FROM_FILE)))
        }
        val screen = open(MediaActivity::class.java, Intent(app, MediaActivity::class.java).putExtra(DIRECTORY, path("Samuraje")).putExtra(SKIP_AUTHENTICATION, true))
        settle(2500)
        val grid = screen.findViewById<RecyclerView>(R.id.media_grid)
        val adapter = grid.adapter as org.fossify.gallery.adapters.MediaAdapter
        grid.findViewHolderForAdapterPosition(adapter.media.indexOfFirst { (it as? Medium)?.path == inFolder[1] })!!.itemView.performLongClick()
        settle(300)
        assertTrue(adapter.actMode()!!.menu.findItem(R.id.cab_clear_tags).isVisible)
        fun ask(work: () -> Unit): androidx.appcompat.app.AlertDialog {
            work()
            settle(800)
            return org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        }
        val no = ask { adapter.actionItemPressed(R.id.cab_clear_tags) }
        assertEquals("Czy na pewno usunąć wszystkie tagi (2) z wybranych plików (1)? Nie da się tego cofnąć.", no.findViewById<TextView>(R.id.clear_tags_question)!!.text.toString())
        no.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick()
        settle(500)
        assertEquals(setOf("samurai", "sword"), tags(inFolder[1]))
        ask { adapter.actionItemPressed(R.id.cab_clear_tags) }.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        settle(800)
        assertEquals(emptySet<String>(), tags(inFolder[1]))
        assertEquals("only the chosen one", setOf("samurai", "sword", "video"), tags(inFolder[0]))

        // a whole folder, first without its own tag
        val whole = ask { ClearTagsDialog(screen, listOf(path("Samuraje"))) {} }
        whole.window!!.decorView.let { view ->
            val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(picture))
            File("/tmp/shots").mkdirs()
            File("/tmp/shots/clear_tags.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        assertTrue(whole.findViewById<android.widget.CheckBox>(R.id.clear_tags_folder)!!.let { it.isShown && !it.isChecked })
        whole.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        settle(800)
        assertEquals("the kind of file stays", setOf("video"), tags(inFolder[0]))
        assertEquals(setOf("ninja"), tags(path("Samuraje")))
        assertEquals(setOf("ninja"), tags(other))
        ask { ClearTagsDialog(screen, listOf(path("Samuraje"))) {} }.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        settle(800)
        assertEquals(emptySet<String>(), tags(path("Samuraje")))
        assertTrue("the agent may give them again", background { Extras.dao(app).rejected() }.isEmpty())
        val main = open(MainActivity::class.java)
        settle(2500)
        val folders = main.findViewById<RecyclerView>(R.id.directories_grid).let { list -> list to list.adapter as org.fossify.gallery.adapters.DirectoryAdapter }
        folders.first.findViewHolderForAdapterPosition(0)!!.itemView.performLongClick()
        settle(300)
        assertTrue(folders.second.actMode()!!.menu.findItem(R.id.cab_clear_tags).isVisible)
    }

    @Test
    fun framesComeFromTheWholeGif() {
        val gif = File(dcim, "ruch.gif")
        javaClass.getResourceAsStream("/moving.gif")!!.use { from -> gif.outputStream().use { from.copyTo(it) } }
        val frames = framesOf(gif.path, 448)
        // twelve frames going from red to blue, the last two plain black
        assertEquals(5, frames.size)
        val reds = frames.map { Color.red(it.getPixel(5, 5)) }
        assertEquals("$reds", reds.sortedDescending(), reds)
        assertTrue("$reds", reds.first() - reds.last() > 100)
        assertEquals("a broken file", 0, framesOf(File(dcim, "zepsuty.gif").apply { writeText("nic") }.path, 448).size)
        assertEquals(0, framesOf(File(dcim, "zepsuty.mp4").apply { writeText("nic") }.path, 448).size)
    }

    @Test
    fun agentLearnsFromOwnTagsAndRemembersRefusals() {
        (1..12).forEach { picture("DCIM/Ninja/n$it.png", it, 60, 60) }
        (1..12).forEach { picture("DCIM/Inne/i$it.png", 20 + it, 60, 61) }
        background { fillGalleryCache() }
        val seen = ArrayList<String>()
        val names = knownTags(app).map { it.name }
        fun tags(name: String) = background { Extras.tagsOf(app, listOf(path(name))).values.flatten() }.associate { it.tag to it.source }
        fun run() = background { Agent.work(app, null, Agent.Job.ANALYZE) { FakeEyes(names, seen) } }.also { assertEquals(Agent.state.error, Agent.Phase.DONE, Agent.state.phase) }
        background {
            Extras.changeTags(app, (1..6).map { path("Ninja/n$it.png") }, setOf("moi ninja"), emptySet())
            Extras.changeTags(app, listOf(path("Samuraje/zbroja 1.png")), setOf("sword"), emptySet())
            Extras.changeTags(app, listOf(path("Inne/i1.png")), setOf("rzadkie"), emptySet())
        }
        run()
        val count = seen.size
        assertTrue("photos with own tags are looked at first: $seen", seen.take(8).all { it.startsWith("n") || it == "i1.png" || it == "zbroja 1.png" })
        assertEquals("a tag the model has never heard of", TAG_FROM_AGENT, tags("Ninja/n9.png")["moi ninja"])
        assertTrue("${tags("Inne/i5.png")}", "moi ninja" !in tags("Inne/i5.png"))
        assertEquals(TAG_FROM_USER, tags("Samuraje/zbroja 1.png")["sword"])
        assertEquals(mapOf("sword" to TAG_FROM_AGENT, "armor" to TAG_FROM_AGENT), tags("Samuraje/zbroja 2.png"))
        val report = Agent.state.report!!
        assertEquals(listOf("moi ninja"), report.learned)
        assertEquals(listOf(TagCount("rzadkie", 1)), report.waiting)
        val screen = open(AgentBellActivity::class.java)
        shoot(screen, "agent_done")

        background { Extras.changeTags(app, listOf(path("Samuraje/zbroja 2.png")), emptySet(), setOf("sword")) }
        background { Extras.dao(app).removeTag("armor") }
        run()
        assertEquals("nothing is looked at twice", count, seen.size)
        assertEquals("refused on one photo and everywhere", emptyMap<String, Int>(), tags("Samuraje/zbroja 2.png"))
        assertEquals(TAG_FROM_AGENT, tags("Samuraje/zbroja 10.png")["sword"])

        background { Agent.undo(app) }
        assertEquals("back to the first run, without what was removed by hand", null, tags("Samuraje/zbroja 10.png")["armor"])
        assertEquals(TAG_FROM_AGENT, tags("Ninja/n9.png")["moi ninja"])
        assertEquals(TAG_FROM_USER, tags("Ninja/n1.png")["moi ninja"])
    }

    @Test
    fun theHistoryHasOneCardForEverythingDoneAtOnce() {
        val now = System.currentTimeMillis().let { if (it - dayOf(it) < 600_000) dayOf(it) + 600_000 else it }
        val day = android.text.format.DateUtils.DAY_IN_MILLIS
        // the oldest first
        val log = listOf(
            TagChange(1, "elf", 7, ACCEPTED_BEFORE), TagChange(2, "orc", 2, ACCEPTED_BEFORE),
            TagChange(now - day, "stary", -12, RENAMED), TagChange(now - day + 5, "nowy", 12, RENAMED)
        ) + (1..12).map { TagChange(now - 300_000, "tag $it", it, CHANGED_BY_AGENT) } + TagChange(now - 299_990, "hood", -9, CHANGED_BY_AGENT) +
            listOf(TagChange(now - 200_000, "sword", 1, CHANGED_BY_HAND), TagChange(now - 180_000, "sword", 1, CHANGED_BY_HAND), TagChange(now - 170_000, "sword", -1, CHANGED_BY_HAND))
        val events = eventsOf(log.reversed())
        assertEquals(listOf(CHANGED_BY_HAND, CHANGED_BY_AGENT, RENAMED, ACCEPTED_BEFORE), events.map { it.reason })
        assertEquals("added and taken off apart", setOf("sword" to 2, "sword" to -1), events[0].changes.toSet())
        assertEquals("nothing is lost", 13, events[1].changes.size)
        assertEquals("tag 12" to 12, events[1].changes[0])
        assertEquals("two runs one after another", 2, eventsOf(listOf(TagChange(now, "a", 1, CHANGED_BY_AGENT), TagChange(now - 10_000, "a", -1, CHANGED_BY_AGENT))).size)

        background { Extras.dao(app).putLog(log) }
        val screen = open(TagHistoryActivity::class.java)
        settle(800)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        fun card(title: String) = (0 until list.childCount).map(list::getChildAt).first { title in texts(it) }
        fun tagsOn(title: String) = card(title).findViewById<TextView>(R.id.history_tags).text.toString()
        shoot(screen, "tag_history_cards")
        assertTrue("tag\u00A012\u00A0+12" in tagsOn("Agent AI") && "tag\u00A01\u00A0+1" !in tagsOn("Agent AI").split("    "))
        val more = card("Agent AI").findViewById<TextView>(R.id.history_more)
        assertEquals("Pokaż resztę (5)", more.text.toString())
        more.performClick()
        settle(800)
        assertTrue(tagsOn("Agent AI"), "tag\u00A01\u00A0+1" in tagsOn("Agent AI").split("    ") && "hood\u00A0−9" in tagsOn("Agent AI"))
        shoot(screen, "tag_history_unfolded")
        val filters = screen.findViewById<ViewGroup>(R.id.history_filters)
        filters.getChildAt(1).performClick()
        settle(800)
        assertTrue(texts(list).toString(), "Agent AI" !in texts(list) && "Ręcznie" in texts(list) && "Zmiana nazwy" in texts(list) && "Wczoraj" in texts(list))
        shoot(screen, "tag_history_mine")
        filters.getChildAt(2).performClick()
        settle(800)
        assertTrue(texts(list).toString(), "Agent AI" in texts(list) && "Ręcznie" !in texts(list))

        // several decisions on one card are chosen from a list
        background { listOf("jeden", "dwa").forEach { Extras.changeTags(app, listOf(path("Ninja/dach.png")), setOf(it), emptySet()) } }
        val again = open(TagHistoryActivity::class.java)
        settle(800)
        val cards = again.findViewById<RecyclerView>(R.id.extras_list)
        cards.getChildAt(1).findViewById<View>(R.id.history_change).performClick()
        settle(800)
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val choices = dialog.findViewById<android.widget.RadioGroup>(org.fossify.commons.R.id.dialog_radio_group)!!
        assertEquals(listOf("dwa  +1", "jeden  +1"), (0 until choices.childCount).map { (choices.getChildAt(it) as TextView).text.toString() })
        choices.getChildAt(1).performClick()
        settle(500)
        assertEquals("jeden", shadowOf(again).nextStartedActivity.getStringExtra("tag"))
    }

    @Test
    fun historyShowsThePhotosOfEachDecision() {
        val (first, second) = listOf("Ninja/dach.png", "Ninja/cien.png").map(::path)
        background {
            fillGalleryCache()
            val keys = Extras.index(app, listOf(first, second))
            Extras.dao(app).putTags(listOf(TagRow(keys.getValue(first), "knight", TAG_FROM_AGENT), TagRow(keys.getValue(second), "elf", TAG_FROM_AGENT)))
            // two guesses taken off one after another, each from its own photo
            Extras.changeTags(app, listOf(first), emptySet(), setOf("knight"))
            Extras.changeTags(app, listOf(second), emptySet(), setOf("elf"))
        }
        val screen = open(TagHistoryActivity::class.java)
        settle(1000)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        fun lines() = list.getChildAt(1).findViewById<ViewGroup>(R.id.history_photos).let { all -> (0 until all.childCount).map(all::getChildAt) }
        shoot(screen, "tag_history_photos")
        assertEquals(2, lines().count { it.id == R.id.history_line })
        assertTrue("said only once", !list.getChildAt(1).findViewById<View>(R.id.history_tags).isShown)
        val elf = lines().first { line -> texts(line).any { it.startsWith("elf") } }
        val photo = elf.findViewById<View>(R.id.history_photo)
        assertEquals("its own photo next to it", "cien.png", photo.contentDescription)
        photo.performClick()
        assertEquals("elf", shadowOf(screen).nextStartedActivity.getStringExtra("tag"))
        photo.performLongClick()
        settle(500)
        assertTrue((org.robolectric.shadows.ShadowDialog.getLatestDialog() as PeekDialog).isShowing)
        org.robolectric.shadows.ShadowDialog.getLatestDialog().dismiss()

        // tags of the same photo share it, and a locked folder keeps its photos to itself
        background {
            Extras.dao(app).tagLog("").forEach { Extras.dao(app).forgetDecision(it.id) }
            Extras.changeTags(app, listOf(first), setOf("jeden", "dwa"), emptySet())
        }
        val again = open(TagHistoryActivity::class.java)
        settle(1000)
        val cards = again.findViewById<RecyclerView>(R.id.extras_list)
        assertTrue(cards.getChildAt(1).findViewById<View>(R.id.history_tags).isShown)
        assertEquals("dach.png", cards.getChildAt(1).findViewById<View>(R.id.history_photo).contentDescription)
        app.config.addFolderProtection(path("Ninja"), "hash", 1)
        val locked = open(TagHistoryActivity::class.java)
        settle(1000)
        assertEquals(null, locked.findViewById<RecyclerView>(R.id.extras_list).findViewById<View>(R.id.history_photo))
        app.config.removeFolderProtection(path("Ninja"))
    }

    @Test
    fun informationAboutTheAgentCountsWhatTheOwnerDecided() {
        fun judged(tag: String, reason: Int, change: Int, source: Int, key: String = "k") = Judgement(key, tag, reason, change, source)
        val verdicts = AgentStats.verdictsOf(listOf(
            judged("a", ACCEPTED, 1, TAG_FROM_AGENT), judged("b", CHANGED_BY_HAND, -1, TAG_FROM_AGENT),
            // an own tag taken off is no mistake of the agent
            judged("c", CHANGED_BY_HAND, -1, TAG_FROM_USER), judged("d", CHANGED_BY_HAND, 1, TAG_FROM_USER),
            judged("e", ACCEPTED, 1, TAG_FROM_AGENT), judged("e", CHANGED_BY_HAND, -1, TAG_FROM_USER),
            judged("f", CHANGED_BY_HAND, -1, TAG_FROM_AGENT), judged("f", CHANGED_BY_HAND, 1, TAG_FROM_USER)
        ))
        assertEquals(mapOf("a" to true, "b" to false, "e" to false, "f" to true), verdicts.mapKeys { it.key.second })

        val empty = open(AgentInfoActivity::class.java)
        settle(800)
        assertTrue(!empty.findViewById<View>(R.id.ai_percent).isShown && empty.findViewById<TextView>(R.id.ai_summary).text.startsWith("Za mało"))
        assertTrue(empty.findViewById<View>(R.id.extras_placeholder).isShown)
        background {
            val dao = Extras.dao(app)
            val keys = (1..10).map { "k$it" }
            dao.replaceAgentTags(keys, keys.flatMap { listOf(TagRow(it, "sword", TAG_FROM_AGENT), TagRow(it, "hood", TAG_FROM_AGENT)) } + TagRow("k1", "armor", TAG_FROM_AGENT), listOf(GuessScore("k1", "armor", 0.6f)))
            dao.acceptGuesses("sword", keys.take(9))
            dao.changeTags(keys.drop(9), emptySet(), setOf("sword"))
            dao.acceptGuesses("hood", keys.take(3))
            dao.changeTags(keys.drop(3), emptySet(), setOf("hood"))
        }
        val screen = open(AgentInfoActivity::class.java)
        settle(800)
        shoot(screen, "ai_info")
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        assertEquals("60%", screen.findViewById<TextView>(R.id.ai_percent).text.toString())
        assertTrue("12 z 20" in screen.findViewById<TextView>(R.id.ai_summary).text)
        val facts = screen.findViewById<TextView>(R.id.ai_facts).text.toString()
        assertTrue(facts, "czekające na decyzję: 1" in facts && "czekających: 60%" in facts && "przykładami: 1" in facts)
        val groups = screen.findViewById<ViewGroup>(R.id.ai_order)
        fun group(at: Int): List<String> {
            groups.getChildAt(at).performClick()
            settle(500)
            return texts(list)
        }
        assertEquals("the line is what it gets right on the whole", listOf("Dobrze (1)", "Słabo (1)", "Źle (0)"), texts(groups))
        assertEquals(listOf("sword", "trafione: 9, odrzucone: 1", "90%"), texts(list))
        assertEquals("Trafność co najmniej taka jak ogólna: od 60%", screen.findViewById<TextView>(R.id.ai_range).text.toString())
        assertEquals("just 30 is not bad yet", listOf("hood", "trafione: 3, odrzucone: 7", "30%"), group(1))
        assertEquals(emptyList<String>(), group(2))
        assertTrue(screen.findViewById<View>(R.id.extras_placeholder).isShown)
        group(0)
        list.getChildAt(0).performClick()
        assertEquals(TagHistoryActivity::class.java.name, shadowOf(screen).nextStartedActivity.component!!.className)
    }

    @Test
    fun aCopyOfTagsIsWrittenOnceAWeek() {
        val folder = File(File(dcim.parentFile, "Kopie").path)
        app.config.backupFolder = folder.path
        val day = android.text.format.DateUtils.DAY_IN_MILLIS
        val start = 1_600_000_000_000L
        fun files() = folder.list().orEmpty().sorted()
        background {
            assertTrue("nothing to save", AutoBackup.runIfDue(app, start) && files().isEmpty())
            Extras.changeTags(app, listOf(path("Ninja/dach.png")), setOf("moj"), emptySet())
            assertTrue("tried a moment ago", AutoBackup.runIfDue(app, start + 1000) && files().isEmpty())
            AutoBackup.runIfDue(app, start + day)
            assertEquals(1, files().size)
            AutoBackup.runIfDue(app, start + 7 * day)
            assertEquals("not a week yet", 1, files().size)
            File(folder, "moje.json").writeText("x")
            (1..7).forEach { AutoBackup.runIfDue(app, start + day + it * 7 * day) }
            assertEquals("five and a file of the owner", 6, files().size)
            assertTrue("moje.json" in files() && files().none { it.endsWith(".tmp") })
            // copies older than a month go away by themselves, but never the last one
            val last = start + 50 * day
            AutoBackup.dropOld(app, last + 20 * day)
            assertEquals("two of the last month and the file of the owner", 3, files().size)
            AutoBackup.dropOld(app, last + 300 * day)
            assertEquals(2, files().size)
            // it can be read back
            val newest = files().filter { it.startsWith("galeryon_kopia_") }.max()
            Extras.dao(app).deleteTagEverywhere("moj")
            Extras.importJson(app, File(folder, newest).readText())
            assertEquals(TAG_FROM_USER, Extras.dao(app).rowsWithTag("moj").single().source)
            // turned off, and a folder that cannot be made
            app.config.tagBackup = false
            assertTrue(AutoBackup.runIfDue(app, start + 100 * day) && files().size == 2)
            app.config.tagBackup = true
            app.config.backupFolder = File(folder, "moje.json/x").path
            assertTrue("the owner has to hear about it", !AutoBackup.runIfDue(app, start + 200 * day))
        }
        app.config.backupFolder = folder.path
        assertEquals(AutoBackup.State.FAILED, AutoBackup.state(app))
        val screen = open(BackupActivity::class.java)
        settle(1000)
        shoot(screen, "backup_failed")
        fun line(id: Int) = screen.findViewById<TextView>(id).text.toString()
        fun copies() = screen.findViewById<ViewGroup>(R.id.backup_copies)
        assertTrue(line(R.id.backup_last), line(R.id.backup_last).startsWith("Nie udało się"))
        assertEquals("only its own files", 1, copies().childCount)
        assertTrue(line(R.id.backup_folder), line(R.id.backup_folder).contains("Kopie"))
        // a copy made now is the newest, and the one from long ago goes
        screen.findViewById<View>(R.id.backup_make).performClick()
        settle(1500)
        shoot(screen, "backup")
        assertTrue(line(R.id.backup_last), line(R.id.backup_last).startsWith("Ostatnia: dzisiaj"))
        assertEquals(1, files().count { it.startsWith("galeryon_kopia_") })
        assertTrue(line(R.id.backup_next).startsWith("Następna: "))
        screen.findViewById<View>(R.id.backup_weekly).performClick()
        settle(500)
        assertTrue(!app.config.tagBackup)
        assertEquals("Wyłączone", line(R.id.backup_next))

        // reading one back, only after a yes
        background { Extras.dao(app).deleteTagEverywhere("moj") }
        val row = copies().getChildAt(0) as ViewGroup
        fun ask(): androidx.appcompat.app.AlertDialog {
            row.getChildAt(row.childCount - 1).performClick()
            settle(500)
            return org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        }
        ask().getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick()
        settle(1000)
        assertTrue(background { Extras.dao(app).rowsWithTag("moj") }.isEmpty())
        ask().getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        settle(1500)
        assertEquals(1, background { Extras.dao(app).rowsWithTag("moj") }.size)
        app.config.tagBackup = true

        // what is watched is about the feed
        val feed = open(FeedActivity::class.java)
        settle(800)
        val menu = feed.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.extras_toolbar).menu
        val before = app.config.rememberViews
        menu.performIdentifierAction(R.id.feed_remember, 0)
        assertEquals(!before, app.config.rememberViews)
        assertEquals(app.getString(if (before) R.string.views_start else R.string.views_stop), menu.findItem(R.id.feed_remember).title.toString())
        app.config.rememberViews = before
    }

    @Test
    @Config(shadows = [NoGifLibrary::class], instrumentedPackages = ["pl.droidsonroids.gif"])
    fun similarPhotosAreFoundWithoutTags() {
        fun features(vararg on: Int) = ByteArray(768) { i -> if (on.any { i / 100 == it }) 100 else (i % 7).toByte() }
        val photos = listOf("Ninja/dach.png", "Ninja/cien.png", "Samuraje/zbroja 1.png", "Samuraje/zbroja 2.png", "rynek_01.png").map(::path)
        val keys = background { Extras.index(app, photos) }
        background {
            fillGalleryCache()
            val looks = listOf(features(1, 2), features(1, 2, 3), features(5), features(1, 5), ByteArray(0))
            Extras.dao(app).putLooks(photos.mapIndexed { i, path -> Look(keys.getValue(path), looks[i], "") })
            val found = Similar.find(app, photos[0]) { throw AssertionError("it is known") }!!
            assertEquals("the closest first, not itself", photos[1], found.first())
            assertTrue("$found", photos[0] !in found && photos[4] !in found)
            assertEquals("unreadable", null, Similar.find(app, photos[4]))
            // one the agent has not seen is looked at once
            var looked = 0
            val fresh = path("rynek_02.png")
            val eyes = object : Eyes {
                override fun look(path: String): Sight {
                    looked++
                    return Sight(FloatArray(768) { i -> if (i / 100 == 1 || i / 100 == 2) 1f else 0f }, FloatArray(knownTags(app).size))
                }

                override fun close() = Unit
            }
            fun find() = Similar.find(app, fresh) { key -> Agent.lookAtOne(app, key, fresh) { eyes } }!!
            assertEquals(photos[0], find().first())
            find()
            assertEquals(1, looked)
        }
        app.config.wasGalleryAnalyzed = true
        val viewer = org.fossify.gallery.activities.ViewPagerActivity::class.java
        val photo = open(viewer, Intent(app, viewer).putExtra(org.fossify.gallery.helpers.PATH, photos[0]).putExtra(org.fossify.gallery.helpers.SKIP_AUTHENTICATION, true))
        settle(2500)
        photo.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.medium_viewer_toolbar).menu.performIdentifierAction(R.id.menu_similar, 0)
        val next = shadowOf(photo).nextStartedActivity
        assertEquals(SimilarActivity::class.java.name, next.component!!.className)
        val screen = open(SimilarActivity::class.java, next)
        settle(1500)
        shoot(screen, "similar")
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        assertEquals("the one looked at last is the closest", listOf("rynek_02.png", "cien.png"), (0..1).map { list.getChildAt(it).contentDescription })
        assertTrue(!screen.findViewById<View>(R.id.extras_placeholder).isShown)
        list.getChildAt(0).performClick()
        settle(800)
        assertTrue(org.robolectric.shadows.ShadowDialog.getLatestDialog() is PeekDialog)
        app.config.wasGalleryAnalyzed = false
    }

    @Test
    fun manyNewPhotosBringAQuestionUnderTheBell() {
        val dao = background { Extras.dao(app) }
        fun add(from: Int, to: Int) {
            (from..to).forEach { File(dcim, "Ninja/nowe$it.png").writeText("new $it") }
            background { fillGalleryCache() }
        }
        fun check() = background { NewPhotos.check(app) }
        fun notes() = AgentNotes.all(app).filter { it.job == Agent.Job.NEW }
        app.config.wasGalleryAnalyzed = false
        add(1, 60)
        check()
        assertTrue("before the first analysis all are new", notes().isEmpty())
        app.config.wasGalleryAnalyzed = true
        fun seeAll() = background {
            val paths = Extras.visibleMedia(app, withVideos = true).map { it.path }
            dao.putLooks(Extras.index(app, paths).values.distinct().map { Look(it, ByteArray(0), "") })
        }
        seeAll()
        add(61, 109)
        check()
        assertTrue("49 are not enough", notes().isEmpty())
        add(110, 110)
        check()
        check()
        assertEquals("asked once", 1, notes().size)
        assertEquals(1, AgentNotes.unseen(app))
        fun bell() = open(AgentBellActivity::class.java).also { settle(1200) }
        val screen = bell()
        shoot(screen, "bell_new_photos")
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        assertTrue("${texts(list)}", texts(list).containsAll(listOf("Nowe zdjęcia", "50 zdjęć, których AI jeszcze nie widziało", "Nie teraz", "Otaguj")))
        list.getChildAt(1).performClick()
        assertTrue("a stray tap starts nothing", !Agent.state.isBusy && shadowOf(screen).nextStartedActivity == null)
        list.getChildAt(1).findViewById<View>(R.id.bell_more).performClick()
        settle(500)
        assertTrue(notes().isEmpty() && texts(list).isEmpty())
        check()
        assertTrue("not now", notes().isEmpty())
        add(111, 160)
        check()
        assertEquals("after fifty more", 1, notes().size)
        seeAll()
        assertTrue("tagged meanwhile", "Nowe zdjęcia" !in texts(bell().findViewById(R.id.extras_list)))
        check()
        assertTrue(notes().isEmpty())
        assertEquals(NewPhotos.ENOUGH, app.config.remindFrom)
        app.config.wasGalleryAnalyzed = false
    }

    @Test
    fun wordsOfTheAgentOnFewPhotosStayOutOfSight() {
        val dao = background { Extras.dao(app) }
        fun guess(key: Int, tag: String) = TagRow("k$key", tag, TAG_FROM_AGENT)
        fun shown() = background { dao.agentTags() }.groupBy { it.tag }.mapValues { it.value.size }
        fun run(keys: IntRange, vararg tags: String) = background {
            val rows = keys.flatMap { key -> tags.map { guess(key, it) } }
            dao.replaceAgentTags(keys.map { "k$it" }, rows, rows.map { GuessScore(it.ckey, it.tag, 0.7f) }, 10)
        }
        background { dao.acceptTag("moj", false) }
        run(1..6, "moj", "cape", "hat", "boots")
        assertEquals("own tags are always shown", mapOf("moj" to 6), shown())
        assertEquals("the history does not name them", setOf("moj"), background { dao.tagLog("") }.map { it.tag }.toSet())
        assertEquals(3, background { dao.heldCount() })
        run(7..9, "cape", "hat")
        assertEquals("nine are not enough", mapOf("moj" to 6), shown())
        run(10..10, "cape", "hat")
        assertEquals("with the tenth all of them appear", mapOf("moj" to 6, "cape" to 10, "hat" to 10), shown())
        assertEquals(0.7f, background { dao.scoresOf("cape") }.first { it.ckey == "k1" }.sure)
        // the same photos once more are not counted twice
        run(1..6, "boots")
        assertEquals(null, shown()["boots"])
        assertEquals("fewer than ten again", null, shown()["cape"])
        background { dao.acceptTag("boots", false) }
        assertEquals("made official, they wait to be accepted", 6, shown()["boots"])
        background { dao.removeTag("cape") }
        assertTrue(background { dao.heldTags() }.none { it.tag == "cape" })

        // what was there before the update
        background { dao.putTags((1..9).map { guess(it, "rare") } + (1..10).map { guess(it, "common") } + (1..3).map { guess(it, "moj") }) }
        ExtrasDatabase.closeForTests()
        android.database.sqlite.SQLiteDatabase.openDatabase(app.getDatabasePath("extras.db").path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("DROP TABLE held_tags")
            it.execSQL("DROP TABLE plots")
            it.version = 13
        }
        Agent.leastPhotos = 10
        background {
            val now = Extras.dao(app)
            val counts = now.agentTags().groupBy { it.tag }.mapValues { it.value.size }
            assertEquals(null, counts["rare"])
            assertEquals(10, counts["common"])
            assertEquals(3, counts["moj"])
            assertEquals(9, now.heldTags().count { it.tag == "rare" })
        }

        // a real run: the message counts only what is shown
        val names = knownTags(app).map { it.name }
        background { Agent.work(app, listOf(path("Samuraje")), Agent.Job.TAGS) { FakeEyes(names, ArrayList()) } }
        assertEquals("nothing but words on a few photos", 0, background { Agent.state.report!!.tags })
        assertTrue(background { Extras.tagsOf(app, listOf(path("Samuraje/zbroja 1.png"))) }.values.flatten().none { it.source == TAG_FROM_AGENT })
        assertTrue(background { Extras.dao(app).heldTags() }.any { it.tag == "sword" })
    }

    @Test
    fun theBellShowsWhatStillWaitsAndWhatIsSettled() {
        val names = knownTags(app).map { it.name }
        fun note(job: Agent.Job, state: Agent.State = Agent.State(Agent.Phase.DONE), lines: List<String> = emptyList()) = AgentNotes.add(app, job, state, lines)
        fun texts() = open(AgentBellActivity::class.java).let { screen ->
            settle(1000)
            screen to texts(screen.findViewById(R.id.extras_list))
        }
        note(Agent.Job.CHECK_TAGS, Agent.State(Agent.Phase.FAILED, error = "brak"))
        background { StoryFinder.save(app, StoryFinding(emptyList(), 5)) }
        note(Agent.Job.STORIES, Agent.State(Agent.Phase.DONE, stories = StoryFinding(emptyList(), 5)))
        background { Agent.work(app, listOf(path("Samuraje")), Agent.Job.TAGS) { FakeEyes(names, ArrayList()) } }
        note(Agent.Job.EXPAND, lines = listOf("sword"))
        val rows = background { Extras.tagsOf(app, File(path("Samuraje")).listFiles()!!.filter { it.isFile }.map { it.path }) }.filterValues { list -> list.any { it.source == TAG_FROM_AGENT } }
        val keys = background { Extras.index(app, rows.keys.toList()) }.values.toSet()
        val guesses = background { Extras.dao(app).agentTags() }
        assertEquals(keys, guesses.map { it.ckey }.toSet())
        val swords = guesses.count { it.tag == "sword" }

        val (screen, shown) = texts()
        shoot(screen, "bell_waiting")
        fun screenLine(count: Int, plural: Int) = screen.resources.getQuantityString(plural, count, count)
        assertEquals("Do przejrzenia", shown.first())
        assertTrue("$shown", "Rozszerz tag: sword" in shown && "${screenLine(swords, R.plurals.bell_photos)} do sprawdzenia" in shown)
        assertTrue("$shown", "${screenLine(guesses.size, R.plurals.bell_tags)} ${screenLine(keys.size, R.plurals.bell_on_photos)}" in shown)
        val settled = shown.drop(shown.indexOf("Załatwione"))
        assertTrue("$settled", shown.indexOf("Załatwione") > 0 && "Tworzenie historii" in settled && "Sprawdź tagi" in settled && "Przypisz tagi" !in settled)

        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        fun card(title: String) = (0 until list.childCount).map(list::getChildAt).first { title in texts(it) }
        assertTrue("small photos", card("Przypisz tagi").findViewById<ViewGroup>(R.id.bell_photos).let { it.isShown && it.getChildAt(0) is android.widget.ImageView })
        assertTrue(!card("Przypisz tagi").findViewById<View>(R.id.bell_details).isShown)
        card("Przypisz tagi").findViewById<View>(R.id.bell_more).performClick()
        settle(800)
        assertTrue(card("Przypisz tagi").findViewById<TextView>(R.id.bell_details).let { it.isShown && it.text.startsWith("Gotowe") })
        card("Przypisz tagi").findViewById<View>(R.id.bell_open).performClick()
        assertEquals(AgentReviewActivity::class.java.name, shadowOf(screen).nextStartedActivity.component!!.className)
        card("Tworzenie historii").performClick()
        settle(800)
        card("Tworzenie historii").findViewById<View>(R.id.bell_open).performClick()
        assertEquals(StoryProposalsActivity::class.java.name, shadowOf(screen).nextStartedActivity.component!!.className)
        card("Sprawdź tagi").performClick()
        settle(800)
        assertTrue("nothing to open after a failure", !card("Sprawdź tagi").findViewById<View>(R.id.bell_open).isShown)

        // one tag decided about, then all of them
        background { Extras.dao(app).acceptGuesses("sword", guesses.filter { it.tag == "sword" }.map { it.ckey }) }
        val later = texts().second
        assertTrue("$later", later.indexOf("Rozszerz tag: sword") > later.indexOf("Załatwione") && later.indexOf("Przypisz tagi") < later.indexOf("Załatwione"))
        background { Extras.dao(app).agentTags().groupBy { it.tag }.forEach { (tag, rows) -> Extras.dao(app).acceptGuesses(tag, rows.map { it.ckey }) } }
        val (end, last) = texts()
        assertEquals("Załatwione", last.first())
        assertTrue("$last", "Przypisz tagi" in last)
        shoot(end, "bell_settled")
    }

    @Test
    fun aResultOfTheAgentIsCancelledWithoutTeachingIt() {
        (1..2).forEach { picture("DCIM/Ninja/n$it.png", it, 60, 60) }
        val names = knownTags(app).map { it.name }
        fun tags(path: String) = background { Extras.tagsOf(app, listOf(path(path))).values.flatten() }.associate { it.tag to it.source }
        fun <T : Activity> cancel(type: Class<T>, answer: Int = android.content.DialogInterface.BUTTON_POSITIVE): T {
            val screen = open(type, AgentNotes.all(app).first().screen(app)!!)
            settle(1000)
            val menu = screen.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.extras_toolbar).menu
            assertEquals("Anuluj", menu.findItem(R.id.agent_cancel).title.toString())
            menu.performIdentifierAction(R.id.agent_cancel, 0)
            settle(1500)
            val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
            assertTrue(dialog.isShowing)
            if (type == AgentReviewActivity::class.java) shootDialog(dialog, "agent_cancel")
            dialog.getButton(answer).performClick()
            settle(1500)
            return screen
        }
        val zbroja = "Samuraje/zbroja 1.png"
        // two photos with an own tag, one of them approved as a whole
        background { Extras.changeTags(app, listOf(path(zbroja), path("Samuraje/zbroja 2.png")), setOf("moj"), emptySet()) }
        fun run() = background { Agent.work(app, listOf(path("Samuraje")), Agent.Job.TAGS) { FakeEyes(names, ArrayList()) } }
        run()
        val found = tags(zbroja)
        assertEquals(TAG_FROM_AGENT, found["sword"])
        assertTrue("no is no", !cancel(AgentReviewActivity::class.java, android.content.DialogInterface.BUTTON_NEGATIVE).isFinishing)
        assertEquals(found, tags(zbroja))
        // one is accepted before
        background { Extras.dao(app).acceptGuesses("sword", listOf(Extras.index(app, listOf(path(zbroja))).getValue(path(zbroja)))) }
        assertTrue(cancel(AgentReviewActivity::class.java).isFinishing)
        assertEquals("accepted and own ones stay", mapOf("moj" to TAG_FROM_USER, "sword" to TAG_FROM_USER), tags(zbroja))
        assertEquals(mapOf("moj" to TAG_FROM_USER), tags("Samuraje/zbroja 2.png"))
        assertTrue("the message is gone", AgentNotes.all(app).isEmpty())
        background {
            val dao = Extras.dao(app)
            val key = Extras.index(app, listOf(path("Samuraje/zbroja 2.png"))).values.first()
            assertTrue("nothing is refused", dao.rejected().isEmpty())
            assertTrue("and it does not count as a photo without the tag", key in AgentCancel.undecided(app, emptySet())["sword"].orEmpty())
            assertTrue("until it is approved like this", key !in AgentCancel.undecided(app, setOf(key))["sword"].orEmpty())
            Agent.undo(app)
        }
        assertEquals("undoing does not bring them back", mapOf("moj" to TAG_FROM_USER), tags("Samuraje/zbroja 2.png"))
        run()
        assertEquals("proposed again", TAG_FROM_AGENT, tags("Samuraje/zbroja 2.png")["sword"])

        fun note(job: Agent.Job, lines: List<String> = emptyList()) = AgentNotes.add(app, job, Agent.State(Agent.Phase.DONE), lines)
        val two = listOf(path("Ninja/n1.png"), path("Ninja/n2.png"))
        background { StoryFinder.save(app, StoryFinding(listOf(two), 2)) }
        note(Agent.Job.STORIES)
        assertTrue(cancel(StoryProposalsActivity::class.java).isFinishing)
        background { assertTrue(StoryFinder.last(app)!!.stories.isEmpty() && StoryFinder.refused(app).isEmpty()) }

        background { TagCheck.save(app, TagCheck(listOf(TagDoubt(path(zbroja), listOf("moj"), listOf("night"))), 1)) }
        note(Agent.Job.CHECK_TAGS)
        assertTrue(cancel(TagCheckActivity::class.java).isFinishing)
        background { assertTrue(TagCheck.last(app).doubts.isEmpty() && Extras.dao(app).confirmed().isEmpty() && Extras.dao(app).rejected().isEmpty()) }
        assertEquals("tags in doubt stay", TAG_FROM_USER, tags(zbroja)["moj"])

        background { FolderMatcher.save(app, Matching(two.map { Match(it, path("Samuraje"), listOf(path("Samuraje")), null) }, 1, 2)) }
        note(Agent.Job.SORT)
        assertTrue(cancel(FolderMatchActivity::class.java).isFinishing)
        background { assertTrue(FolderMatcher.last(app)!!.matches.isEmpty()) }
        assertTrue("no photo has moved", two.all { File(it).exists() })

        // looking for one tag leaves the others alone
        background { Extras.dao(app).acceptTag("sword", false) }
        note(Agent.Job.EXPAND, listOf("sword"))
        assertTrue(cancel(TagPhotosActivity::class.java).isFinishing)
        assertEquals(null, tags("Samuraje/zbroja 2.png")["sword"])
        assertEquals(TAG_FROM_AGENT, tags("Samuraje/zbroja 2.png")["armor"])
        assertTrue("its message is gone", AgentNotes.all(app).none { it.job == Agent.Job.EXPAND })

        // one tag of many, opened from the list of tags: a message stays while another of its tags waits
        background {
            val keys = Extras.index(app, two)
            Extras.dao(app).acceptTag("elf", false)
            Extras.dao(app).putTags(two.map { TagRow(keys.getValue(it), "elf", TAG_FROM_AGENT) })
            Extras.changeTags(app, listOf(path(zbroja)), setOf("elf"), emptySet())
        }
        note(Agent.Job.EXPAND, listOf("elf", "armor"))
        fun cancelTag(tag: String, onlyWaiting: Boolean): TagPhotosActivity {
            val screen = open(TagPhotosActivity::class.java, Intent(app, TagPhotosActivity::class.java).putExtra("tag", tag).putExtra("only_waiting", onlyWaiting))
            settle(1000)
            val item = screen.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.extras_toolbar).menu.findItem(R.id.agent_cancel)
            assertTrue(item.isVisible)
            // a marked photo is not refused either
            screen.findViewById<RecyclerView>(R.id.extras_list).getChildAt(0).performClick()
            screen.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.extras_toolbar).menu.performIdentifierAction(R.id.agent_cancel, 0)
            settle(500)
            val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
            if (tag == "elf") shootDialog(dialog, "tag_cancel")
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            settle(1500)
            return screen
        }
        val all = cancelTag("elf", false)
        assertTrue("one photo has it for good", !all.isFinishing)
        assertEquals(1, all.findViewById<RecyclerView>(R.id.extras_list).adapter!!.itemCount)
        assertTrue(!all.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.extras_toolbar).menu.findItem(R.id.agent_cancel).isVisible)
        assertEquals(TAG_FROM_USER, tags(zbroja)["elf"])
        assertEquals(null, tags("Ninja/n1.png")["elf"])
        assertEquals("other tags stay", TAG_FROM_AGENT, tags("Samuraje/zbroja 2.png")["armor"])
        assertEquals(1, AgentNotes.all(app).count { it.job == Agent.Job.EXPAND })
        assertTrue(cancelTag("armor", true).isFinishing)
        assertEquals(null, tags("Samuraje/zbroja 2.png")["armor"])
        assertEquals(0, AgentNotes.all(app).count { it.job == Agent.Job.EXPAND })
        background {
            assertTrue("nothing is refused", Extras.dao(app).rejected().isEmpty())
            val key = Extras.index(app, two).getValue(two[0])
            assertTrue(key in AgentCancel.undecided(app, emptySet())["elf"].orEmpty())
        }
    }

    private fun lastPhotos() = AgentNotes.photos(app, AgentNotes.all(app).first().id)

    @Test
    fun otherOptionsWaitForTheFirstAnalysis() {
        app.config.wasGalleryAnalyzed = false
        val names = knownTags(app).map { it.name }
        val before = open(AgentActivity::class.java)
        fun isOn(screen: Activity, id: Int) = screen.findViewById<View>(id).isEnabled
        assertEquals(listOf(false, false, true), listOf(R.id.agent_tags, R.id.agent_folders, R.id.agent_analyze).map { isOn(before, it) })
        shoot(before, "ai_first")

        // the violet look while it works, seen from inside of the run
        val normal = app.config.backgroundColor
        var during = 0
        val latch = java.util.concurrent.CountDownLatch(1)
        val go = java.util.concurrent.CountDownLatch(1)
        val eyes = object : Eyes {
            val fake = FakeEyes(names, ArrayList())
            override fun look(path: String): Sight? {
                latch.countDown()
                go.await()
                return fake.look(path)
            }

            override fun close() = Unit
        }
        val work = kotlin.concurrent.thread { Agent.work(app, null, Agent.Job.ANALYZE) { eyes } }
        latch.await()
        settle(600)
        during = app.config.backgroundColor
        shoot(before, "ai_working")
        assertEquals(AgentLook.VIOLET, during)
        assertTrue(!isOn(before, R.id.agent_analyze) && before.findViewById<View>(R.id.extras_button).isShown)
        val gallery = open(MainActivity::class.java, Intent(app, MainActivity::class.java).putExtra(MANAGE_FOLDER, dcim.path))
        settle(1000)
        shoot(gallery, "violet")
        go.countDown()
        work.join()
        settle(800)
        assertEquals(Agent.state.error, Agent.Phase.DONE, Agent.state.phase)
        assertEquals(normal, app.config.backgroundColor)
        assertEquals("the open screen goes back too", normal, (gallery.window.decorView.background as android.graphics.drawable.ColorDrawable).color)
        assertTrue(listOf(R.id.agent_tags, R.id.agent_folders, R.id.agent_analyze).all { isOn(before, it) })
        shoot(before, "ai_ready")

        assertEquals(1, AgentNotes.unseen(app))
        shoot(gallery, "bell_dot")
        val bell = open(AgentBellActivity::class.java)
        settle(1000)
        shoot(bell, "bell")
        assertEquals(0, AgentNotes.unseen(app))
        val row = bell.findViewById<RecyclerView>(R.id.extras_list).findViewHolderForAdapterPosition(1)!!.itemView
        row.performClick()
        assertEquals(AgentReviewActivity::class.java.name, shadowOf(bell).nextStartedActivity.component!!.className)
        AgentNotes.forgetForTests()
        assertEquals("kept after a restart", 1, AgentNotes.all(app).size)
    }

    @Test
    @Config(shadows = [NoGifLibrary::class], instrumentedPackages = ["pl.droidsonroids.gif"])
    fun photoHasItsButtonsAndAShortMenu() {
        val photo = path("Ninja/cien.png")
        val viewer = org.fossify.gallery.activities.ViewPagerActivity::class.java
        val screen = open(viewer, Intent(app, viewer).putExtra(org.fossify.gallery.helpers.PATH, photo).putExtra(org.fossify.gallery.helpers.SKIP_AUTHENTICATION, true))
        settle(2500)
        val bar = screen.findViewById<ViewGroup>(R.id.bottom_actions)
        val shown = (0 until bar.childCount).map(bar::getChildAt).filter { it.visibility == View.VISIBLE }.sortedBy { it.left }.map { it.id }
        assertEquals(listOf(R.id.bottom_favorite, R.id.bottom_fire, R.id.bottom_tags, R.id.bottom_edit, R.id.bottom_delete), shown)
        shoot(screen, "photo")
        val menu = screen.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.medium_viewer_toolbar).menu
        val names = (0 until menu.size()).map(menu::getItem).filter { it.isVisible }.map { it.title.toString() }
        println("MENU $names")
        assertTrue("$names", names.containsAll(listOf("Tagi", "Losuj zdjęcia w tym folderze")))
        assertTrue("$names", "Udostępnij" !in names)
        assertTrue("$names", names.containsAll(listOf("Obróć", "Informacje")))
        val icons = (0 until menu.size()).map(menu::getItem).filter { it.isVisible && (it as androidx.appcompat.view.menu.MenuItemImpl).isActionButton }.map { it.itemId }
        assertEquals("only moving has an icon", listOf(R.id.menu_move_to), icons)
        val dao = Extras.dao(app)
        val key = background { Extras.index(app, listOf(photo)) }.getValue(photo)
        bar.findViewById<View>(R.id.bottom_favorite).performClick()
        settle(800)
        assertEquals("the heart is the same one everywhere", 1, background { dao.reactionFor(key) }?.value)
        bar.findViewById<View>(R.id.bottom_favorite).performClick()
        settle(800)
        assertEquals("and can be taken back", null, background { dao.reactionFor(key) }?.value)
        menu.performIdentifierAction(R.id.menu_shuffle, 0)
        assertEquals(path("Ninja"), shadowOf(screen).nextStartedActivity.getStringExtra(SCOPE_FOLDER))
        bar.findViewById<View>(R.id.bottom_tags).performClick()
        settle(800)
        assertTrue(org.robolectric.shadows.ShadowDialog.getLatestDialog().findViewById<View>(R.id.tags_input) != null)
    }

    @Test
    fun choosingForTheAgent() {
        (1..5).forEach { picture("Download/d$it.png", it, 60, 60) }
        makeComics()
        background { fillGalleryCache() }
        fun Activity.tiles() = findViewById<RecyclerView>(R.id.extras_list)
        fun Activity.tile(name: String): View = (0 until tiles().childCount).map { tiles().getChildAt(it) }.first { it.contentDescription == name }
        fun Activity.names() = (0 until tiles().childCount).map { tiles().getChildAt(it).contentDescription.toString() }
        fun Activity.button() = findViewById<TextView>(R.id.agent_pick)

        val screen = open(AgentPickActivity::class.java, Intent(app, AgentPickActivity::class.java).putExtra("job", "TAGS"))
        assertEquals("above DCIM", listOf("DCIM", "Download"), screen.names())
        assertTrue("nothing chosen yet", !screen.button().isEnabled)
        screen.tile("Download").performLongClick()
        settle(200)
        assertEquals("Wybierz (5)", screen.button().text.toString())
        shoot(screen, "pick_folder")
        // inside a chosen folder photos can be taken off
        screen.tile("Download").performClick()
        settle(300)
        screen.tile("d2.png").performClick()
        settle(200)
        assertEquals("Wybierz (4)", screen.button().text.toString())
        shoot(screen, "pick_photos")
        screen.onBackPressedDispatcher.onBackPressed()
        settle(300)
        assertEquals(listOf("DCIM", "Download"), screen.names())
        screen.tile("DCIM").performClick()
        settle(300)
        assertTrue("${screen.names()}", screen.names().containsAll(listOf("Ninja", "Samuraje", "rynek_01.png")))
        screen.findViewById<View>(R.id.agent_pick_cancel).performClick()
        assertTrue(screen.isFinishing)

        val sort = open(AgentPickActivity::class.java, Intent(app, AgentPickActivity::class.java).putExtra("job", "SORT"))
        sort.tile("Download").performLongClick()
        settle(200)
        assertTrue("no folders here", !sort.button().isEnabled)
        sort.tile("Download").performClick()
        settle(300)
        sort.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.extras_toolbar).menu.getItem(0).let {
            sort.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.extras_toolbar).menu.performIdentifierAction(it.itemId, 0)
        }
        settle(200)
        assertEquals("Wybierz (5)", sort.button().text.toString())
    }

    @Test
    fun agentCanTagOnlyChosenFoldersOrPhotos() {
        (1..12).forEach { picture("DCIM/Ninja/n$it.png", it, 60, 60) }
        (1..4).forEach { picture("Download/zbroja n$it.png", 40 + it, 60, 62) }
        background { fillGalleryCache() }
        val seen = ArrayList<String>()
        val names = knownTags(app).map { it.name }
        val download = File(dcim.parentFile, "Download").path
        fun all() = background { Extras.dao(app).agentTags() }.map { it.ckey to it.tag }.toSet()
        fun tags(path: String) = background { Extras.tagsOf(app, listOf(path)).values.flatten() }.associate { it.tag to it.source }
        fun run(vararg paths: String) = background { Agent.work(app, paths.toList(), Agent.Job.TAGS) { FakeEyes(names, seen) } }
            .also { assertEquals(Agent.state.error, Agent.Phase.DONE, Agent.state.phase) }
        background { Extras.changeTags(app, (1..6).map { path("Ninja/n$it.png") }, setOf("moi ninja"), emptySet()) }

        run(download)
        assertEquals("only the folder and the lessons are looked at", 10, seen.size)
        assertEquals(setOf("sword", "armor"), tags("$download/zbroja n1.png").keys)
        assertEquals("nothing outside gets tags", emptyMap<String, Int>(), tags(path("Samuraje/zbroja 1.png")) + tags(path("Ninja/n9.png")))
        assertEquals(4, background { lastPhotos() }.size)

        val first = all()
        run(path("Ninja/n9.png"))
        assertEquals("the other photos keep theirs", first, all().filter { it.second != "moi ninja" }.toSet())
        assertEquals("learned from the whole gallery", TAG_FROM_AGENT, tags(path("Ninja/n9.png"))["moi ninja"])
        background { Agent.undo(app) }
        assertEquals(first, all())

        run(download)
        val screen = open(AgentReviewActivity::class.java, AgentNotes.all(app).first().screen(app)!!)
        settle(800)
        shoot(screen, "agent_review")
        fun tap(name: String) {
            chip(screen, name)!!.performClick()
            settle(500)
        }
        val shown = background { lastPhotos() }.first()
        tap("armor")
        assertEquals(mapOf("sword" to TAG_FROM_AGENT), tags(shown))
        tap("✕ armor")
        assertEquals("brought back as an own tag", TAG_FROM_USER, tags(shown)["armor"])

        val folder = open(MediaActivity::class.java, Intent(app, MediaActivity::class.java).putExtra(DIRECTORY, download).putExtra(SKIP_AUTHENTICATION, true))
        settle(1500)
        folder.findViewById<RecyclerView>(R.id.media_grid).findViewHolderForAdapterPosition(0)!!.itemView.performLongClick()
        settle()
        val menu = folder.findViewById<RecyclerView>(R.id.media_grid).adapter!!.actMode()!!.menu
        assertTrue("the agent has one place of its own", (0 until menu.size()).none { "AI" in menu.getItem(it).title.toString() })
    }

    @Test
    fun chosenPhotosGetMoreTagsToTakeOff() {
        (1..3).forEach { picture("Download/obraz$it.png", 40 + it, 60, 62) }
        val download = File(dcim.parentFile, "Download").path
        val vocabulary = knownTags(app)
        val word = vocabulary.first { it.canPropose && !it.isCharacter && it.name != "sword" }
        val eyes = object : Eyes {
            override fun look(path: String) = Sight(FloatArray(768) { 0.1f }, FloatArray(vocabulary.size).also {
                it[vocabulary.first { tag -> tag.name == "sword" }.index] = 0.25f
                it[vocabulary.first { tag -> tag.name == "armor" }.index] = 0.8f
                it[word.index] = 0.4f
            })

            override fun close() = Unit
        }
        val photos = (1..3).map { "$download/obraz$it.png" }
        fun tags(at: Int) = background { Extras.tagsOf(app, listOf(photos[at])).values.flatten() }.associate { it.tag to it.source }
        background {
            fillGalleryCache()
            listOf("sword", "armor").forEach { Extras.dao(app).acceptTag(it, false) }
            Agent.work(app, listOf(download), Agent.Job.ANALYZE) { eyes }
        }
        assertEquals("only what it is sure of", setOf("armor"), tags(0).keys)
        background { Agent.work(app, listOf(download), Agent.Job.TAGS) { eyes } }
        assertEquals(setOf("armor", "sword", word.name), tags(0).keys)

        val screen = open(AgentReviewActivity::class.java, AgentNotes.all(app).first().screen(app)!!)
        settle(800)
        shoot(screen, "agent_review_bold")
        val button = screen.findViewById<TextView>(R.id.extras_button)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        fun tap(at: Int, name: String) {
            find(list.findViewHolderForAdapterPosition(at)!!.itemView, com.google.android.material.chip.Chip::class.java) { it.text.toString() == name }!!.performClick()
            settle(800)
        }
        val order = background { lastPhotos() }.map(photos::indexOf)
        assertTrue("only seen, nothing decided", !button.isShown)
        tap(0, "sword")
        assertTrue("two tags still wait", !button.isShown)
        tap(0, "✓ Reszta pasuje")
        assertEquals(mapOf("armor" to TAG_FROM_USER, word.name to TAG_FROM_USER), tags(order[0]))
        assertEquals("Schowaj gotowe (1)", button.text.toString())
        // answered one by one, it needs no button
        listOf("armor", "sword", word.name).forEach { tap(1, it) }
        assertEquals(emptyMap<String, Int>(), tags(order[1]))
        assertEquals("Schowaj gotowe (2)", button.text.toString())
        tap(2, "sword")
        shoot(screen, "agent_review_decided")
        button.performClick()
        settle(800)
        assertEquals("the one not finished stays", 1, list.adapter!!.itemCount)
        assertEquals(TAG_FROM_AGENT, tags(order[2])["armor"])
        assertEquals(2, background { Extras.dao(app).reviewed() }.size)
        tap(0, "✓ Reszta pasuje")
        assertEquals("Zakończ (1)", button.text.toString())
        button.performClick()
        assertTrue(screen.isFinishing)
        assertEquals(3, background { Extras.dao(app).reviewed() }.size)
        val again = open(AgentReviewActivity::class.java, AgentNotes.all(app).first().screen(app)!!)
        settle(500)
        assertEquals("nothing to do a second time", 0, again.findViewById<RecyclerView>(R.id.extras_list).adapter!!.itemCount)
    }

    @Test
    fun agentMatchesFoldersAndMovesOnlyWhenAsked() {
        (1..10).forEach { picture("DCIM/Ninja/n$it.png", it, 60, 60) }
        (1..10).forEach { picture("DCIM/Miecze/zbroja m$it.png", 20 + it, 60, 61) }
        (1..3).forEach { picture("Download/zbroja d$it.png", 40 + it, 60, 62) }
        (1..2).forEach { picture("Download/Ninja d$it.png", 50 + it, 60, 63) }
        picture("Download/obce.png", 60, 60, 64)
        background { fillGalleryCache() }
        val download = File(dcim.parentFile, "Download")
        // Samuraje would be just as good a home for armor as Miecze
        File(path("Samuraje")).deleteRecursively()
        val names = knownTags(app).map { it.name }
        val eyes = object : Eyes {
            override fun look(path: String): Sight {
                val random = kotlin.random.Random(path.substringAfter("/DCIM/").hashCode())
                val at = if (path.contains("Ninja")) 0 else if (path.contains("zbroja")) 100 else 200
                return Sight(FloatArray(768) { random.nextFloat() - 0.5f + if (it in at until at + 60) 1.5f else 0f }, FloatArray(names.size))
            }

            override fun close() = Unit
        }
        val stranger = File(download, "obce.png").path
        val first = File(download, "zbroja d1.png").path
        background {
            Extras.changeTags(app, listOf(first), setOf("sword"), emptySet())
            Extras.setReaction(app, first, 1)
            // a story keeps the stranger with the ninja
            val keys = Extras.index(app, listOf(File(download, "Ninja d1.png").path, File(download, "Ninja d2.png").path))
            Extras.saveStory(app, null, "", keys.values.toList())
            Agent.work(app, listOf(download.path), Agent.Job.SORT) { eyes }
        }
        assertEquals(Agent.state.error, Agent.Phase.DONE, Agent.state.phase)
        val found = background { FolderMatcher.last(app) }!!
        val folders = found.matches.associate { File(it.path).name to it.folder?.let { folder -> File(folder).name } }
        assertEquals(mapOf("zbroja d1.png" to "Miecze", "zbroja d2.png" to "Miecze", "zbroja d3.png" to "Miecze",
            "Ninja d1.png" to "Ninja", "Ninja d2.png" to "Ninja", "obce.png" to null), folders)
        assertEquals("nothing has moved yet", 6, download.listFiles()!!.size)

        val screen = open(FolderMatchActivity::class.java)
        settle(800)
        shoot(screen, "match_folders")
        val button = screen.findViewById<TextView>(R.id.extras_button)
        assertEquals("Przenieś wszystkie dopasowane (5)", button.text.toString())
        button.performClick()
        settle(1500)
        assertEquals(listOf("obce.png"), download.list()!!.toList())
        val now = path("Miecze/zbroja d1.png")
        assertTrue(File(now).exists())
        background {
            assertEquals("tags follow", listOf("sword"), Extras.tagsOf(app, listOf(now)).values.flatten().map { it.tag })
            // the gallery lists the new place as soon as it is opened
            fillGalleryCache()
            Extras.refresh(app)
            assertEquals("hearts follow", listOf(now), app.favoritesDB.getValidFavoritePaths())
            assertEquals(listOf(path("Ninja/Ninja d1.png"), path("Ninja/Ninja d2.png")), Folders.storyGroups(app).single().paths.sorted())
            assertEquals(5, Extras.dao(app).placed().size)
            assertEquals(listOf(stranger), FolderMatcher.last(app)!!.matches.map { it.path })
            assertEquals(5, FolderMatcher.undo(app))
            assertEquals(6, download.list()!!.size)
            assertTrue(Extras.dao(app).placed().isEmpty() && !FolderMatcher.canUndo(app))
        }
    }

    @Test
    fun agentChecksTagsAndChangesNothingByItself() {
        (1..24).forEach { picture("DCIM/Ninja/n$it.png", it, 60, 60) }
        (1..24).forEach { picture("DCIM/Inne/i$it.png", 30 + it, 60, 61) }
        background { fillGalleryCache() }
        val seen = ArrayList<String>()
        val names = knownTags(app).map { it.name }
        fun tags(path: String) = background { Extras.tagsOf(app, listOf(path)).values.flatten() }.map { it.tag }.toSet()
        val wrong = path("Inne/i5.png")
        val lacking = path("Ninja/n7.png")
        background {
            Extras.changeTags(app, (1..20).filter { it != 7 }.map { path("Ninja/n$it.png") } + wrong, setOf("moi ninja"), emptySet())
            Extras.changeTags(app, (1..20).map { path("Inne/i$it.png") } + lacking, setOf("reszta"), emptySet())
        }
        val before = background { Extras.dao(app).allTags() }.toSet()
        fun check() = background { Agent.work(app, listOf(path("Ninja"), path("Inne")), Agent.Job.CHECK_TAGS) { FakeEyes(names, seen) } }
            .also { assertEquals(Agent.state.error, Agent.Phase.DONE, Agent.state.phase) }
        check()
        assertEquals("only a question so far", before, background { Extras.dao(app).allTags() }.toSet())
        val found = background { TagCheck.last(app) }
        println("CHECK ${found.seen} " + found.doubts.joinToString { File(it.path).name + it.wrong + it.missing })
        assertEquals("photos without tags have nothing to check", 40, found.seen)
        assertTrue("moi ninja" in found.doubts.first { it.path == wrong }.wrong)
        assertTrue("moi ninja" in found.doubts.first { it.path == lacking }.missing)
        assertTrue("few false alarms", found.doubts.count { it.wrong.isNotEmpty() } <= 5)

        val screen = open(TagCheckActivity::class.java, AgentNotes.all(app).first().screen(app)!!)
        settle(800)
        shoot(screen, "check_tags")
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        fun row(name: String): View {
            val at = found.doubts.indexOfFirst { it.path == name }
            list.scrollToPosition(at)
            settle(300)
            return list.findViewHolderForAdapterPosition(at)!!.itemView
        }
        fun chipIn(view: View, label: String) = find(view as ViewGroup, com.google.android.material.chip.Chip::class.java) { it.text.toString() == label }
        chipIn(row(wrong), "moi ninja ?")!!.performClick()
        settle(500)
        assertEquals(setOf("reszta"), tags(wrong))
        chipIn(row(lacking), "+ moi ninja")!!.performClick()
        settle(500)
        assertTrue("moi ninja" in tags(lacking))
        // everything else is right as it is, and that is remembered
        val rest = found.doubts.size
        repeat(rest) {
            find(list, com.google.android.material.button.MaterialButton::class.java) { it.isShown }!!.performClick()
            settle(700)
        }
        assertEquals(0, background { TagCheck.last(app) }.doubts.size)
        assertTrue(screen.findViewById<View>(R.id.extras_placeholder).isShown)
        val settled = found.doubts.flatMap { doubt -> doubt.wrong.map { doubt.path to it } }.toSet()
        check()
        val again = background { TagCheck.last(app) }.doubts.flatMap { doubt -> doubt.wrong.map { doubt.path to it } }.toSet()
        assertEquals("not asked twice", emptySet<Any>(), again intersect settled)
    }

    @Test
    fun folderIsTaggedPhotoByPhoto() {
        // without loose photos the app opens with the folders inside DCIM
        listOf("rynek_01.png", "rynek_02.png").forEach { File(path(it)).delete() }
        background {
            app.mediaDB.getMediaFromPath(dcim.path).forEach { app.mediaDB.deleteMediumPath(it.path) }
            app.directoryDB.deleteDirPath(dcim.path)
        }
        val folder = path("Samuraje")
        fun tags(path: String) = background { Extras.tagsOf(app, listOf(path)).values.flatten() }.associate { it.tag to it.source }
        fun reviewed() = background { Extras.dao(app).reviewed() }.map { it.ckey }.toSet()
        fun key(path: String) = background { Extras.index(app, listOf(path)) }.getValue(path)
        background {
            // many tags do not make a photo done
            Extras.changeTags(app, listOf(path("Samuraje/zbroja 1.png")), setOf("samurai", "sword"), emptySet())
            File(dcim, "Samuraje").listFiles()!!.forEach { file ->
                Extras.dao(app).putTags(listOf("armor", "hat").map { TagRow(Extras.index(app, listOf(file.path)).getValue(file.path), it, TAG_FROM_AGENT) })
            }
        }
        val main = open(MainActivity::class.java)
        settle(2500)
        val grid = main.findViewById<RecyclerView>(R.id.directories_grid)
        val dirs = grid.adapter as org.fossify.gallery.adapters.DirectoryAdapter
        fun tile() = grid.findViewHolderForAdapterPosition(dirs.dirs.indexOfFirst { it.path == folder })!!.itemView
        assertEquals("4", tile().findViewById<TextView>(R.id.photo_cnt).text.toString())
        tile().performLongClick()
        settle(300)
        val item = dirs.actMode()!!.menu.findItem(R.id.cab_tag_session)
        assertTrue(item.isVisible)
        assertEquals("Nadaj tagi zdjęciom", item.title.toString())
        dirs.actionItemPressed(R.id.cab_tag_session)
        settle(300)
        val screen = open(TagSessionActivity::class.java, shadowOf(main).nextStartedActivity)
        settle(800)
        fun photo() = screen.findViewById<View>(R.id.session_photo).contentDescription.toString()
        fun count() = screen.findViewById<TextView>(R.id.session_count).text.toString()
        fun press(id: Int) {
            screen.findViewById<View>(id).performClick()
            settle(800)
        }
        fun chip(label: String) = find(screen.findViewById(R.id.session_tags), com.google.android.material.chip.Chip::class.java) { it.text.toString() == label }
        assertEquals("Otagowane: 0 z 4", count())
        val first = photo()
        shoot(screen, "tag_session")

        // one guess off, one tag typed, the other guess accepted
        chip("hat")!!.performClick()
        screen.findViewById<TextView>(R.id.tags_input).text = "knight"
        press(R.id.session_approve)
        val firstPath = "$folder/$first"
        assertEquals(TAG_FROM_USER, tags(firstPath)["knight"])
        assertEquals("approved with the rest", TAG_FROM_USER, tags(firstPath)["armor"])
        assertTrue("hat" !in tags(firstPath))
        assertEquals("Otagowane: 1 z 4", count())
        val second = photo()
        assertTrue(second != first)
        assertEquals("only approving counts", setOf(key(firstPath)), reviewed())

        // back and forth
        press(R.id.session_previous)
        assertEquals(first, photo())
        press(R.id.session_skip)
        assertEquals("the approved one is not asked again", second, photo())
        press(R.id.session_skip)
        val third = photo()
        assertEquals("Otagowane: 1 z 4", count())

        // this one does not belong here
        val old = "$folder/$third"
        val thirdKey = key(old)
        File(path("Ninja"), "przeniesione.png").let { File(old).renameTo(it) }
        val moved = TagSessionActivity::class.java.declaredMethods.single { it.name == "moved" }.apply { isAccessible = true }
        val current = TagSessionActivity::class.java.getDeclaredField("current").apply { isAccessible = true }.get(screen)
        moved.invoke(screen, current, path("Ninja"))
        settle(1000)
        assertEquals("one photo less in this folder", "Otagowane: 1 z 3", count())
        assertEquals("still here for its tags", third, photo())
        press(R.id.session_approve)
        assertTrue(thirdKey in reviewed())
        assertEquals(TAG_FROM_USER, tags(path("Ninja/przeniesione.png"))["armor"])

        // the app is closed in the middle
        val again = open(TagSessionActivity::class.java, Intent(app, TagSessionActivity::class.java).putExtra(DIRECTORY, folder))
        settle(800)
        assertEquals("Otagowane: 1 z 3", again.findViewById<TextView>(R.id.session_count).text.toString())
        main.runOnUiThread { }
        assertTrue(background { TagProgress.load(app) })
        assertEquals(TagProgress.Count(1, 3), TagProgress.of(folder))
        dirs.notifyDataSetChanged()
        settle(500)
        assertTrue(tile().findViewById<TextView>(R.id.photo_cnt).text.toString().endsWith(" 1/3"))
        shoot(main, "tag_progress")

        press(R.id.session_approve)
        press(R.id.session_approve)
        assertTrue(screen.findViewById<View>(R.id.session_finished).isShown)
        assertEquals("Tagowanie zbioru zdjęć jest skończone", screen.findViewById<TextView>(R.id.session_finished_text).text.toString())
        shoot(screen, "tag_session_done")
        background { TagProgress.load(app) }
        assertTrue(TagProgress.of(folder)!!.isComplete)
        dirs.notifyDataSetChanged()
        settle(500)
        shoot(main, "tag_progress_done")
        val name = tile().findViewById<TextView>(R.id.dir_name).text as android.text.Spanned
        assertEquals("the tick", 1, name.getSpans(0, name.length, android.text.style.ImageSpan::class.java).size)
        val finished = open(TagSessionActivity::class.java, Intent(app, TagSessionActivity::class.java).putExtra(DIRECTORY, folder))
        settle(800)
        assertTrue("said at once for a finished folder", finished.findViewById<View>(R.id.session_finished).isShown)
        // the agent runs again: one approved photo gets a new tag
        fun openGuesses(): TagSessionActivity {
            grid.findViewHolderForAdapterPosition(dirs.dirs.indexOfFirst { it.path == folder })!!.itemView.performLongClick()
            settle(300)
            val option = dirs.actMode()!!.menu.findItem(R.id.cab_new_guesses)
            assertTrue(option.isVisible)
            assertEquals("Przejrzyj nowe tagi AI", option.title.toString())
            dirs.actionItemPressed(R.id.cab_new_guesses)
            settle(300)
            return open(TagSessionActivity::class.java, shadowOf(main).nextStartedActivity).also { settle(800) }
        }
        background { Extras.dao(app).putTags(listOf(TagRow(key(firstPath), "wolf", TAG_FROM_AGENT))) }
        val guesses = openGuesses()
        assertEquals("Przejrzane: 0 z 1", guesses.findViewById<TextView>(R.id.session_count).text.toString())
        assertEquals(first, guesses.findViewById<View>(R.id.session_photo).contentDescription.toString())
        shoot(guesses, "new_guesses")
        find(guesses.findViewById(R.id.session_tags), com.google.android.material.chip.Chip::class.java) { it.text.toString() == "wolf" }!!.performClick()
        guesses.findViewById<View>(R.id.session_approve).performClick()
        settle(800)
        assertEquals("Nie ma nowych tagów AI na zatwierdzonych zdjęciach", guesses.findViewById<TextView>(R.id.session_finished_text).text.toString())
        assertTrue("wolf" !in tags(firstPath) && "knight" in tags(firstPath))
        assertTrue("nothing left the next time", openGuesses().findViewById<View>(R.id.session_finished).isShown)
        // a new photo and it is not finished any more
        picture("DCIM/Samuraje/nowe.png", 99, 60, 60)
        background { TagProgress.load(app) }
        assertEquals(TagProgress.Count(3, 4), TagProgress.of(folder))
    }

    @Test
    fun updatingTheAppKeepsPlots() {
        background { Extras.dao(app).putPlot(Plot("comic:a", "Plot")) }
        ExtrasDatabase.closeForTests()
        // the database as version 1.8.2 left it
        android.database.sqlite.SQLiteDatabase.openDatabase(app.getDatabasePath("extras.db").path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("DROP TABLE plots")
            it.execSQL("CREATE TABLE `plots` (`ckey` TEXT NOT NULL, `text` TEXT NOT NULL, PRIMARY KEY(`ckey`))")
            it.execSQL("INSERT INTO plots VALUES ('comic:a', 'A knight')")
            it.version = 18
        }
        assertEquals(Plot("comic:a", "A knight", ""), background { Extras.dao(app).plotsOf(listOf("comic:a")) }.single())
    }

    @Test
    fun updatingTheAppKeepsAllTags() {
        background { Extras.changeTags(app, listOf(path("Ninja/dach.png")), setOf("samurai"), emptySet()) }
        ExtrasDatabase.closeForTests()
        // the database as version 1.0.23 left it
        android.database.sqlite.SQLiteDatabase.openDatabase(app.getDatabasePath("extras.db").path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("DROP TABLE confirmed_tags")
            it.execSQL("DROP TABLE reviewed")
            it.execSQL("DROP TABLE recipes")
            it.execSQL("DROP TABLE accepted_tags")
            it.execSQL("DROP TABLE folder_bans")
            it.execSQL("DROP TABLE tag_log_photos")
            it.execSQL("DROP TABLE guess_scores")
            it.execSQL("DROP TABLE plots")
            it.version = 6
        }
        assertEquals(listOf("samurai"), background { Extras.tagsOf(app, listOf(path("Ninja/dach.png"))) }.values.flatten().map { it.tag })
        background { Extras.dao(app).confirm(listOf(ConfirmedTag("a", "b"))) }
        assertEquals(1, background { Extras.dao(app).confirmed() }.size)
        ExtrasDatabase.closeForTests()
        // version 1.0.29 had rules without groups
        android.database.sqlite.SQLiteDatabase.openDatabase(app.getDatabasePath("extras.db").path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("DROP TABLE recipes")
            it.execSQL("DROP TABLE accepted_tags")
            it.execSQL("DROP TABLE folder_bans")
            it.execSQL("DROP TABLE tag_log_photos")
            it.execSQL("DROP TABLE guess_scores")
            it.execSQL("CREATE TABLE `recipes` (`tag` TEXT NOT NULL, `part` TEXT NOT NULL, `kind` INTEGER NOT NULL, PRIMARY KEY(`tag`, `part`))")
            it.execSQL("INSERT INTO recipes VALUES ('samurai', 'katana', 1), ('samurai', 'naginata', 1), ('samurai', 'knight', 2)")
            it.execSQL("DROP TABLE plots")
            it.version = 9
        }
        assertEquals("katana / naginata \u2212 knight", recipeText(background { Extras.dao(app).recipes() }))
    }

    @Test
    fun checksWaitForTheFirstAnalysis() {
        app.config.wasGalleryAnalyzed = false
        val locked = open(AgentActivity::class.java)
        settle(500)
        val checks = listOf(R.id.agent_check_tags, R.id.agent_check_folder)
        checks.forEach { assertTrue(!locked.findViewById<View>(it).isEnabled) }
        app.config.wasGalleryAnalyzed = true
        val screen = open(AgentActivity::class.java)
        settle(500)
        checks.forEach { assertTrue(screen.findViewById<View>(it).isEnabled) }
        shoot(screen, "agent_cards")
        screen.findViewById<View>(R.id.agent_check_folder).performClick()
        val next = shadowOf(screen).nextStartedActivity
        val pick = open(AgentPickActivity::class.java, next)
        settle(800)
        assertEquals("Sprawdź folder", pick.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.extras_toolbar).title.toString())
        // a whole folder can be chosen here
        pick.findViewById<RecyclerView>(R.id.extras_list).findViewHolderForAdapterPosition(0)!!.itemView.performLongClick()
        settle(300)
        assertTrue(pick.findViewById<View>(R.id.agent_pick).isEnabled)
    }

    @Test
    fun agentChecksWhetherPhotosLieInTheRightFolder() {
        (1..16).forEach { picture("DCIM/Ninja/n$it.png", it, 60, 60) }
        (1..16).forEach { picture("DCIM/Miecze/m$it.png", 20 + it, 60, 61) }
        picture("DCIM/Miecze/n zgubiony.png", 60, 60, 62)
        picture("DCIM/Ninja/m zgubiony.png", 61, 60, 63)
        File(path("Samuraje")).deleteRecursively()
        background { fillGalleryCache() }
        val names = knownTags(app).size
        val eyes = object : Eyes {
            override fun look(path: String): Sight {
                val random = kotlin.random.Random(path.substringAfter("/DCIM/").hashCode())
                val at = if (File(path).name.startsWith("m")) 100 else 0
                return Sight(FloatArray(768) { random.nextFloat() - 0.5f + if (it in at until at + 60) 1.5f else 0f }, FloatArray(names))
            }

            override fun close() = Unit
        }
        fun check() = background { Agent.work(app, listOf(dcim.path), Agent.Job.CHECK_FOLDER) { eyes } }
            .also { assertEquals(Agent.state.error, Agent.Phase.DONE, Agent.state.phase) }
        check()
        val found = background { FolderMatcher.last(app) }!!
        println("CHECK ${found.seen} ${found.matches.map { it.path to it.folder }}")
        assertTrue(found.isCheck)
        val lost = path("Miecze/n zgubiony.png")
        val other = path("Ninja/m zgubiony.png")
        val ways = found.matches.associate { it.path to it.folder }
        assertEquals(path("Ninja"), ways[lost])
        assertEquals(path("Miecze"), ways[other])
        assertTrue("those at home are left alone", ways.keys.none { it.contains("/Ninja/n") || it.contains("/Miecze/m") })
        assertTrue("nothing has moved yet", File(lost).exists() && File(other).exists())

        val screen = open(FolderMatchActivity::class.java, AgentNotes.all(app).first().screen(app)!!)
        settle(800)
        shoot(screen, "check_folder")
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        val at = (0 until list.childCount).first { i -> find(list.getChildAt(i), TextView::class.java) { it.text.startsWith("DCIM › Miecze → DCIM › Ninja") } != null }
        find(list.getChildAt(at), TextView::class.java) { it.text.toString() == "Zostaw tutaj" }!!.performClick()
        settle(800)
        screen.findViewById<View>(R.id.extras_button).performClick()
        settle(1500)
        assertTrue("kept", File(lost).exists())
        assertTrue("moved", File(path("Miecze/m zgubiony.png")).exists() && !File(other).exists())
        background { fillGalleryCache() }
        check()
        assertTrue("what was decided is not asked again", background { FolderMatcher.last(app) }!!.matches.none { "zgubiony" in it.path })
    }

    @Test
    fun realModelRuns() {
        ModelEyes(app).use { eyes ->
            assertEquals(null, eyes.look(path("nie ma.png")))
            val sight = eyes.look(path("rynek_01.png"))!!
            assertEquals(768, sight.features.size)
            assertEquals(knownTags(app).size, sight.scores.size)
            assertTrue(sight.scores.all { it in 0f..1f })
            val close = eyes.lookClosely(path("rynek_01.png"))!!
            assertTrue("a closer look only adds", close.scores.indices.all { close.scores[it] >= sight.scores[it] - 1e-4f })
            assertTrue(close.features.contentEquals(sight.features))
            assertTrue(eyes.madeByAi(path("rynek_01.png"))!! in 0f..1f)
            assertEquals(null, eyes.madeByAi(path("nie ma.png")))
            // the quickest way is found once, and changes nothing in the answers
            eyes.getReady(5)
            assertEquals(null, Pace.saved(app))
            eyes.getReady(1000)
            val pace = Pace.saved(app)!!
            println("PACE ${pace.threads} threads, ${pace.lanes} lanes, ${pace.ms} ms")
            val same = ArrayList<Sight>()
            inLanes(3, List(6) { it }, work = { eyes.look(path("rynek_01.png"))!! }) { same.add(it) }
            same.forEach { one -> assertTrue(one.scores.indices.all { kotlin.math.abs(one.scores[it] - sight.scores[it]) < 1e-3f }) }
            // pictures and answers from outside the repository, for checking by hand
            val folder = System.getenv("AGENT_CHECK") ?: return
            File(folder, "list.txt").readLines().forEach { line ->
                val names = knownTags(app).map { it.name }
                val scores = eyes.look(line)!!.scores
                println("SEEN " + line.substringAfterLast('/') + " " + scores.indices.filter { scores[it] > 0.35f }.sortedByDescending { scores[it] }.joinToString(",") { names[it] })
            }
        }
    }

    @Test
    fun storiesDependOnTheFolder() {
        background {
            fun story(vararg names: String) = Extras.index(app, names.map(::path)).let { keys -> Extras.saveStory(app, null, "", names.map { keys.getValue(path(it)) }) }
            story("Samuraje/zbroja 1.png", "Samuraje/zbroja 2.png")
            story("Samuraje/zbroja 10.png", "Ninja/dach.png")
        }
        fun count(folder: String): Int {
            val screen = open(StoriesActivity::class.java, Intent(app, StoriesActivity::class.java).putExtra(SCOPE_FOLDER, folder))
            if (folder.endsWith("Samuraje")) shoot(screen, "stories_folder")
            return screen.findViewById<RecyclerView>(R.id.extras_list).adapter!!.itemCount
        }
        assertEquals(listOf(2, 2, 2, 1), listOf("", dcim.path, path("Samuraje"), path("Ninja")).map(::count))
        val folder = open(MediaActivity::class.java, Intent(app, MediaActivity::class.java).putExtra(DIRECTORY, path("Ninja")).putExtra(SKIP_AUTHENTICATION, true))
        settle(1500)
        folder.findViewById<org.fossify.commons.views.MySearchMenu>(R.id.media_menu).requireToolbar().menu.performIdentifierAction(R.id.stories, 0)
        assertEquals(path("Ninja"), shadowOf(folder).nextStartedActivity.getStringExtra(SCOPE_FOLDER))
    }

    @Test
    fun orderCanBeShuffledInsideTheFolder() {
        (1..12).forEach { picture("DCIM/Anime/$it.png", it, 100, 100) }
        background { fillGalleryCache() }
        val screen = open(MediaActivity::class.java, Intent(app, MediaActivity::class.java).putExtra(DIRECTORY, path("Anime")).putExtra(SKIP_AUTHENTICATION, true))
        settle(2500)
        fun names() = (screen.findViewById<RecyclerView>(R.id.media_grid).adapter as org.fossify.gallery.adapters.MediaAdapter).media.filterIsInstance<Medium>().map { it.name }
        val before = names()
        val menu = screen.findViewById<org.fossify.commons.views.MySearchMenu>(R.id.media_menu).requireToolbar().menu
        assertTrue(menu.findItem(R.id.shuffle_order).isVisible)
        menu.performIdentifierAction(R.id.shuffle_order, 0)
        settle(2500)
        assertTrue("${names()}", names() != before && names().toSet() == before.toSet())
        val again = names()
        val saved = background { Extras.dao(app).photoOrder(path("Anime")) }.sortedBy { it.position }.map { it.name }
        assertEquals(saved, again)
    }

    @Test
    fun addingToAStoryNeedsNoNames() {
        makeStoryAndTags()
        val host = open(AgentBellActivity::class.java)
        fun next(vararg names: String): Intent? {
            StoryEditActivity.startWithPhotos(host, names.map(::path))
            settle(500)
            return shadowOf(host).nextStartedActivity
        }
        assertEquals(null, next("Samuraje/zbroja 1.png", "Samuraje/zbroja 2.png")!!.getStringExtra("story_id"))
        val story = background { Extras.dao(app).allStories().single().id }
        assertEquals(story, next("Samuraje/zbroja 1.png", "rynek_01.png")!!.getStringExtra("story_id"))
        val choice = next("Samuraje/zbroja 1.png")!!
        assertEquals(StoriesActivity::class.java.name, choice.component!!.className)
        val chooser = open(StoriesActivity::class.java, choice)
        val strip = chooser.findViewById<RecyclerView>(R.id.story_photos)
        assertEquals(3, strip.adapter!!.itemCount)
        shoot(chooser, "stories")
        strip.findViewHolderForAdapterPosition(1)!!.itemView.performClick()
        val edit = shadowOf(chooser).nextStartedActivity
        assertEquals(story, edit.getStringExtra("story_id"))
        assertEquals(arrayListOf(path("Samuraje/zbroja 1.png")), edit.getStringArrayListExtra("paths"))
    }

    @Test
    fun tagWindowStaysOpenWhileTagsAreAdded() {
        val screen = open(AgentBellActivity::class.java)
        shoot(screen, "agent")
        TagsDialog(screen, listOf(path("Ninja/dach.png"))) {}
        settle()
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val input = dialog.findViewById<TextView>(R.id.tags_input)!!
        listOf("ninja", "roof").forEach {
            input.text = it
            dialog.findViewById<View>(R.id.tags_add)!!.performClick()
            settle(200)
            assertTrue(dialog.isShowing)
        }
        input.text = "roo"
        settle(200)
        val chips = dialog.findViewById<ViewGroup>(R.id.tags_chips)!!
        assertEquals("only what matches", listOf("roof"), (0 until chips.childCount).map { (chips.getChildAt(it) as TextView).text.toString() })
        input.text = ""
        dialog.onBackPressed()
        assertTrue("back closes it", dialog.isShowing)
        dialog.cancelIfOutside()
        assertTrue("only the buttons close it", dialog.isShowing)
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        settle()
        assertEquals(setOf("ninja", "roof"), background { Extras.tagsOf(app, listOf(path("Ninja/dach.png"))) }.values.flatten().map { it.tag }.toSet())
    }

    @Test
    fun manyTagsFillTheWindowUnderTheField() {
        background { Extras.changeTags(app, listOf(path("Ninja/cien.png")), (1..140).map { "category $it" }.toSet(), emptySet()) }
        val screen = open(AgentBellActivity::class.java)
        TagsDialog(screen, listOf(path("Ninja/dach.png"))) {}
        settle(1500)
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val decor = dialog.window!!.decorView
        val scroll = dialog.findViewById<ViewGroup>(R.id.tags_scroll)!!
        val ok = dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)
        assertEquals("not mixed with the tags of the photo", 0, dialog.findViewById<ViewGroup>(R.id.tags_chips)!!.childCount)
        assertEquals(140, dialog.findViewById<ViewGroup>(R.id.tags_others)!!.childCount)
        dialog.findViewById<ViewGroup>(R.id.tags_others)!!.getChildAt(3).performClick()
        settle(200)
        assertEquals(1, dialog.findViewById<ViewGroup>(R.id.tags_chips)!!.childCount)
        assertTrue("list ${scroll.height} of ${scroll.getChildAt(0).height}", scroll.height > screen.resources.displayMetrics.heightPixels / 2 && scroll.canScrollVertically(1))
        assertTrue("the buttons stay", ok.isShown && ok.height > 0 && android.graphics.Rect().let { ok.getGlobalVisibleRect(it) && it.height() == ok.height })
        val picture = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        decor.draw(Canvas(picture))
        File("/tmp/shots").mkdirs()
        File("/tmp/shots/tags_many.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    @Test
    fun tappingAnAgentTagKeepsItAndTheHistoryTellsWhatHappened() {
        val photo = path("Ninja/dach.png")
        val key = background { Extras.index(app, listOf(photo)) }.getValue(photo)
        background { Extras.dao(app).replaceAgentTags(listOf(key), listOf(TagRow(key, "roof", TAG_FROM_AGENT))) }
        val screen = open(AgentBellActivity::class.java)
        fun tap(times: Int) {
            TagsDialog(screen, listOf(photo)) {}
            settle(800)
            val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
            repeat(times) { dialog.findViewById<ViewGroup>(R.id.tags_chips)!!.getChildAt(0).performClick() }
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            settle(500)
        }
        tap(1)
        assertEquals(TAG_FROM_USER, background { Extras.dao(app).tagsFor(key) }.single().source)
        background { Extras.dao(app).replaceAgentTags(listOf(key), emptyList()) }
        assertEquals("the agent cannot take it off any more", 1, background { Extras.dao(app).tagsFor(key) }.size)
        tap(1)
        assertEquals("the second time it goes off", 0, background { Extras.dao(app).tagsFor(key) }.size)
        val log = background { Extras.dao(app).tagLog("roof") }.reversed().map { it.change to it.reason }
        assertEquals(listOf(1 to CHANGED_BY_AGENT, -1 to CHANGED_BY_HAND), listOf(log.first(), log.last()))
        val history = open(TagHistoryActivity::class.java)
        shoot(history, "tag_history")
        assertTrue("${texts(history.window.decorView)}", texts(history.window.decorView).any { "Agent AI" in it })
    }

    @Test
    fun tagsOfAWholeFolderAreSavedAtOnce() {
        val folder = File(dcim, "Duzy").apply { mkdirs() }
        val paths = (1..800).map { i -> File(folder, "f$i.png").apply { writeText("photo number $i") }.path }
        background { Extras.index(app, paths) }
        val tags = setOf("one", "two", "three", "four")
        val started = java.util.concurrent.CountDownLatch(1)
        val saving = kotlin.concurrent.thread {
            started.countDown()
            val from = System.nanoTime()
            Extras.changeTags(app, paths, tags, emptySet())
            println("SAVED in ${(System.nanoTime() - from) / 1_000_000} ms")
        }
        started.await()
        // coming back to the folder while the tags are still being saved
        repeat(20) {
            Thread.sleep(15)
            val counts = background { Extras.tagsOf(app, paths) }.values.map { it.size }.toSet()
            assertTrue("half saved: $counts", counts == setOf(0) || counts == setOf(4))
        }
        saving.join()
        assertEquals(setOf(4), background { Extras.tagsOf(app, paths) }.values.map { it.size }.toSet())
        background { Extras.changeTags(app, paths, emptySet(), setOf("two")) }
        assertEquals(setOf(setOf("one", "three", "four")), background { Extras.tagsOf(app, paths) }.values.map { rows -> rows.map { it.tag }.toSet() }.toSet())
        assertEquals(800, background { Extras.dao(app).rejected() }.size)
        // a broken file cannot be tagged, and must not make a tag look like it is missing somewhere
        val broken = File(folder, "pusty.png").apply { createNewFile() }.path
        assertEquals(800, background { Extras.tagsOf(app, paths + broken) }.size)
    }

    private fun android.app.Dialog.cancelIfOutside() {
        val event = android.view.MotionEvent.obtain(0, 0, android.view.MotionEvent.ACTION_DOWN, -500f, -500f, 0)
        onTouchEvent(event)
        event.recycle()
    }

    @Test
    fun folderShowsSubfoldersAndPhotosTogether() {
        val screen = open(MediaActivity::class.java, Intent(app, MediaActivity::class.java).putExtra(DIRECTORY, dcim.path).putExtra(SKIP_AUTHENTICATION, true))
        settle(2500)
        val grid = screen.findViewById<RecyclerView>(R.id.media_grid)
        assertEquals("the folders and 2 photos", 3, grid.adapter!!.itemCount)
        val shown = texts(grid)
        assertTrue("$shown", "Ninja" in shown && "Samuraje" in shown)
        shoot(screen, "folder")
        find(grid, TextView::class.java) { it.text == "Ninja" }!!.let { (it.parent as View).performClick() }
        settle()
        val next = shadowOf(screen).nextStartedActivity
        assertEquals(path("Ninja"), next.getStringExtra(DIRECTORY))
    }

    @Test
    fun manyNestedFoldersStayTidyAndThePathLeadsBack() {
        (1..14).forEach { picture("DCIM/Anime/Seria $it/a.png", it, 300, 300) }
        picture("DCIM/Anime/okladka.png", 20, 300, 400)
        background { fillGalleryCache() }
        val anime = path("Anime")
        val screen = open(MediaActivity::class.java, Intent(app, MediaActivity::class.java).putExtra(DIRECTORY, anime).putExtra(SKIP_AUTHENTICATION, true))
        settle(2500)
        val strip = screen.findViewById<RecyclerView>(R.id.strip_folders)
        assertEquals(8, strip.adapter!!.itemCount)
        assertEquals("Anime", screen.findViewById<TextView>(R.id.gallery_title).text.toString())
        shoot(screen, "nested")
        screen.findViewById<View>(R.id.strip_toggle).performClick()
        settle(500)
        assertEquals(14, screen.findViewById<RecyclerView>(R.id.strip_folders).adapter!!.itemCount)
        find(screen.window.decorView, TextView::class.java) { it.text.startsWith("DCIM") }!!.performClick()
        assertTrue(screen.isFinishing)
        assertEquals(RESULT_GO_TO, shadowOf(screen).resultCode)
        assertEquals(dcim.path, shadowOf(screen).resultIntent.getStringExtra(GO_TO))
    }

    private fun makeComics() {
        listOf(1, 2, 10).forEach { picture("DCIM/komiksy/akcja/akcja1/$it.png", 30 + it, 400, 600) }
        listOf(1, 2).forEach { picture("DCIM/komiksy/akcja/akcja2/$it.png", 50 + it, 400, 600) }
        background {
            Folders.setType(app, path("komiksy"), Folders.COMIC_SET)
            fillGalleryCache()
        }
    }

    @Test
    fun aComicIsReadUpAndDownAndCanTurnItsPages() {
        makeComics()
        val folder = path("komiksy/akcja/akcja1")
        listOf(1, 2, 10).forEach { picture("DCIM/komiksy/akcja/akcja1/$it (1).png", 70 + it, 400, 600) }
        background { fillGalleryCache() }
        val inOrder = listOf("1.png", "2.png", "10.png", "1 (1).png", "2 (1).png", "10 (1).png")
        assertEquals(inOrder, background { Extras.comics(app).first { it.path == folder }.pages.map { it.name } })

        val screen = open(org.fossify.gallery.activities.MediaActivity::class.java, Intent(app, org.fossify.gallery.activities.MediaActivity::class.java).putExtra(org.fossify.gallery.helpers.DIRECTORY, folder))
        settle(2500)
        val menu = screen.findViewById<org.fossify.commons.views.MySearchMenu>(R.id.media_menu).requireToolbar().menu
        assertTrue(menu.findItem(R.id.comic_play).isVisible && menu.findItem(R.id.comic_order).isVisible)
        shoot(screen, "comic_folder")
        menu.performIdentifierAction(R.id.comic_play, 0)
        val reader = open(RandomActivity::class.java, shadowOf(screen).nextStartedActivity)
        settle(800)
        val pager = reader.findViewById<PagesPager>(R.id.random_pager)
        fun title() = reader.findViewById<TextView>(R.id.random_title).text.toString()
        assertEquals("1/6", title())
        assertTrue(!reader.findViewById<View>(R.id.random_story).isShown)
        shoot(reader, "comic_reader")
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(6))
        assertEquals("not after five seconds", "1/6", title())
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(5))
        settle(300)
        assertEquals("2/6", title())
        reader.findViewById<View>(R.id.random_auto).performClick()

        // nothing is drawn in a test, and an animation goes on only when it is
        fun land() {
            repeat(50) {
                shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(20))
                pager.computeScroll()
            }
            settle(300)
        }
        fun swipe(fromX: Float, fromY: Float, toX: Float, toY: Float) {
            val start = android.os.SystemClock.uptimeMillis()
            (0..10).forEach { i ->
                val action = if (i == 0) android.view.MotionEvent.ACTION_DOWN else if (i == 10) android.view.MotionEvent.ACTION_UP else android.view.MotionEvent.ACTION_MOVE
                val event = android.view.MotionEvent.obtain(start, start + i * 15, action, fromX + (toX - fromX) * i / 10, fromY + (toY - fromY) * i / 10, 0)
                pager.dispatchTouchEvent(event)
                event.recycle()
                shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(15))
            }
            land()
        }
        land()
        swipe(500f, 1500f, 500f, 500f)
        assertEquals("up is forward", "3/6", title())
        swipe(500f, 500f, 500f, 1500f)
        assertEquals("down is back", "2/6", title())
        swipe(900f, 1000f, 200f, 1000f)
        assertEquals("sideways nothing happens", "2/6", title())
        // a real thumb: short, a little askew, and the system hands over several points at once
        fun flick(fromX: Float, fromY: Float, dx: Float, dy: Float, steps: Int = 6) {
            val start = android.os.SystemClock.uptimeMillis()
            fun send(action: Int, at: Float, before: Float? = null) {
                val time = start + (at * steps * 16).toLong()
                val first = before ?: at
                val event = android.view.MotionEvent.obtain(start, if (before == null) time else time - 8, action, fromX + dx * first, fromY + dy * first, 0)
                if (before != null) event.addBatch(time, fromX + dx * at, fromY + dy * at, 1f, 1f, 0)
                pager.dispatchTouchEvent(event)
                event.recycle()
            }
            send(android.view.MotionEvent.ACTION_DOWN, 0f)
            (1..steps).forEach {
                shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(16))
                send(android.view.MotionEvent.ACTION_MOVE, it / steps.toFloat(), (it - 0.5f) / steps)
            }
            send(android.view.MotionEvent.ACTION_UP, 1f)
            land()
        }
        flick(700f, 1500f, 90f, -320f)
        assertEquals("a short flick up", "3/6", title())
        flick(700f, 1200f, -90f, 320f)
        assertEquals("a short flick down", "2/6", title())
        flick(700f, 1700f, 60f, -450f, steps = 40)
        assertEquals("slowly", "3/6", title())
        flick(700f, 1200f, 0f, 60f, steps = 20)
        assertEquals("hardly moved, so it stays", "3/6", title())
        flick(700f, 1200f, 0f, 500f)
        assertEquals("2/6", title())
        val places = (0 until pager.childCount).map(pager::getChildAt).filter { kotlin.math.abs(it.left + it.translationX - pager.scrollX) < 2 }.map { Math.round(it.translationY / pager.height) }
        assertTrue("pages lie one under another: $places", 0 in places && places.size > 1 && places.toSet().size == places.size)

        // another order, chosen by hand, and the tags stay
        background {
            Extras.changeTags(app, listOf(folder), setOf("sword"), emptySet())
            ComicOrder.set(app, folder, ComicOrder.NEWEST)
            assertEquals("10 (1).png", Extras.comics(app).first { it.path == folder }.pages[0].name)
            assertEquals(listOf("sword"), Extras.tagsOf(app, listOf(folder)).getValue(folder).map { it.tag })
        }
    }

    @Test
    fun comicsAndTheirFoldersCanBeTaggedByHand() {
        makeComics()
        background {
            Extras.changeTags(app, listOf(path("komiksy/akcja")), setOf("zemsta"), emptySet())
            Extras.changeTags(app, listOf(path("komiksy/akcja/akcja2")), setOf("zdrada"), emptySet())
        }
        val media = org.fossify.gallery.activities.MediaActivity::class.java
        val set = open(media, Intent(app, media).putExtra(org.fossify.gallery.helpers.DIRECTORY, path("komiksy/akcja")))
        settle(2500)
        val menu = set.findViewById<org.fossify.commons.views.MySearchMenu>(R.id.media_menu).requireToolbar().menu
        assertTrue(menu.findItem(R.id.comic_tags).isVisible && !menu.findItem(R.id.comic_play).isVisible)
        menu.performIdentifierAction(R.id.comic_tags, 0)
        settle(1000)
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        assertTrue("${texts(dialog.window!!.decorView)}", texts(dialog.window!!.decorView).containsAll(listOf("Tagi komiks\u00f3w w tym folderze", "zemsta")))
        dialog.dismiss()

        val screen = open(TagsActivity::class.java)
        settle(800)
        fun search(tag: String): List<String> {
            screen.findViewById<TextView>(R.id.tags_field).text = tag
            settle(500)
            find(screen.window.decorView, com.google.android.material.chip.Chip::class.java) { it.text.startsWith(tag) }!!.performClick()
            settle(500)
            val shown = texts(screen.findViewById(R.id.tags_grid))
            screen.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.extras_toolbar).menu.performIdentifierAction(R.id.clear_tags, 0)
            settle(300)
            return shown.filter { it.startsWith("akcja") }.sorted()
        }
        assertEquals("a tag of the folder is on all its comics", listOf("akcja1", "akcja2"), search("zemsta"))
        assertEquals(listOf("akcja2"), search("zdrada"))
    }

    /** Remembers what it was asked. The plot of "akcja1" is about revenge. */
    private class FakeReader(private val log: ArrayList<String>, private val refused: String = "") : PlotReader {
        override fun read(pages: List<PageView>, question: String, progress: (Float) -> Unit): String? {
            val comic = File(pages[0].path).parentFile!!.name
            log.add("read $comic ${pages.size}")
            progress(1f)
            return if (comic == refused) "I'm sorry, but I can't describe this." else "Plot of $comic"
        }

        override fun name(cover: PageView, question: String) = "**Title of ${question.substringAfter("Plot of ").substringBefore('\n')}**"

        override fun judge(text: String, questions: List<String>): FloatArray {
            log.add("judge ${text.substringAfterLast(' ')} ${questions.size}")
            return FloatArray(questions.size) { i ->
                val isRevenge = "\"revenge\"" in questions[i]
                if (isRevenge && "akcja1" in text) 3f else if (isRevenge) 1.2f else if ("\"betrayal\"" in questions[i]) 1.1f else -2f
            }
        }

        override fun stop() = Unit

        override fun close() {
            log.add("close")
        }
    }

    @Test
    fun comicsHaveAnAgentOfTheirOwn() {
        makeComics()
        (1..20).forEach { picture("DCIM/komiksy/akcja/akcja1/${20 + it}.png", it, 40, 60) }
        background { fillGalleryCache() }
        val comics = listOf("komiksy/akcja/akcja1", "komiksy/akcja/akcja2").map(::path)
        val eyes = LikenessEyes(background { knownTags(app) }.size)
        val log = ArrayList<String>()
        fun run(vararg chosen: String) = background { Agent.work(app, chosen.toList(), Agent.Job.COMICS, { FakeReader(log) }, { eyes }) }
            .also { assertEquals(Agent.state.error, Agent.Phase.DONE, Agent.state.phase) }
        fun tags(comic: String) = background { Extras.tagsOf(app, listOf(comic))[comic].orEmpty() }.associate { it.tag to it.source }

        // the usual analysis leaves them alone
        background { Agent.work(app, null, Agent.Job.ANALYZE) { eyes } }
        val photos = background { Extras.dao(app).lookedAt() }.size
        assertTrue(background { Extras.index(app, comics) }.values.none { it in background { Extras.dao(app).lookedAt() } })

        run(path("komiksy"))
        val words = PlotTags.LIBRARY.size
        assertEquals(listOf("read akcja1 6", "judge akcja1 $words", "read akcja2"), log.take(3).mapIndexed { i, line -> if (i == 2) line.substringBeforeLast(' ') else line })
        assertEquals("close", log.last())
        assertEquals(mapOf("revenge" to TAG_FROM_AGENT, "betrayal" to TAG_FROM_AGENT), tags(comics[0]))
        assertEquals(photos + 2, background { Extras.dao(app).lookedAt() }.size)
        val note = background { AgentNotes.all(app) }.first()
        assertEquals(Agent.Job.COMICS, note.job)
        assertTrue(note.text, note.text.startsWith("Otagowane komiksy: 2, tagi: 4"))

        // read once, and a new tag means only one more question
        log.clear()
        background {
            Extras.dao(app).acceptTag("zemsta rodu", false)
            app.config.comicTags = setOf("zemsta rodu")
        }
        run(comics[0])
        assertEquals(listOf("judge akcja1 1", "close"), log)
        assertEquals("the other one keeps its tags", 2, tags(comics[1]).size)
        log.clear()
        run(comics[0])
        assertTrue("nothing left to ask", log.isEmpty())

        // a refusal is not taken for a plot, the others are still tagged, and it is asked again only when chosen alone
        fun refusing(vararg chosen: String) {
            log.clear()
            background { Agent.work(app, chosen.toList(), Agent.Job.COMICS, { FakeReader(log, "akcja1") }, { eyes }) }
        }
        val key = background { Extras.index(app, listOf(comics[0])).getValue(comics[0]) }
        background { Extras.dao(app).forgetPlot(key) }
        refusing(path("komiksy"))
        assertEquals(listOf("judge akcja2 1", "read akcja1 6", "close"), log)
        assertEquals(listOf("akcja1"), Agent.state.comics!!.refused)
        assertTrue(background { Extras.dao(app).plotsOf(listOf(key)) + Extras.dao(app).plotOdds(listOf(key)) }.isEmpty())
        refusing(path("komiksy"))
        assertTrue("not again with others", log.isEmpty() && Agent.state.comics!!.refused == listOf("akcja1"))
        refusing(comics[0])
        assertEquals(listOf("read akcja1 6", "close"), log)
        run(comics[0])
        assertTrue("described in the end", app.config.refusedComics.isEmpty() && background { Extras.dao(app).plotsOf(listOf(key)) }.size == 1)

        // apart from photos in the list of tags
        val screen = open(TagManagerActivity::class.java)
        settle(1000)
        screen.findViewById<com.google.android.material.tabs.TabLayout>(R.id.tag_tabs).getTabAt(1)!!.select()
        settle(500)
        fun sorts() = screen.findViewById<ViewGroup>(R.id.tag_sorts).let { group -> (0 until group.childCount).map { group.getChildAt(it) as TextView } }
        assertEquals(listOf("Zwykłe (0)", "Postacie (0)", "Komiks (2)"), sorts().map { it.contentDescription.toString() })
        sorts()[2].performClick()
        settle(300)
        shoot(screen, "tags_comics")
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        val revenge = (0 until list.childCount).map(list::getChildAt).first { it.findViewById<TextView>(R.id.tag_name).text == "revenge" }
        revenge.findViewById<View>(R.id.tag_holder).performClick()
        val waiting = open(TagPhotosActivity::class.java, shadowOf(screen).nextStartedActivity)
        settle(1000)
        val grid = waiting.findViewById<RecyclerView>(R.id.extras_list)
        assertEquals("the surest first", listOf("akcja1", "akcja2"), (0 until grid.childCount).map { grid.getChildAt(it).contentDescription })
        grid.getChildAt(1).performClick()
        settle(300)
        waiting.findViewById<View>(R.id.tag_accept_rest).performClick()
        settle(1000)
        assertEquals(TAG_FROM_USER to null, tags(comics[0])["revenge"] to tags(comics[1])["revenge"])
        assertTrue("for comics only", "revenge" in app.config.comicTags)
        run(path("komiksy"))
        assertEquals("a no stays a no", null, tags(comics[1])["revenge"])

        // what the agent can be asked about is in the library, with words added and without banned ones
        background { Extras.removeTag(app, "heist") }
        val library = open(TagManagerActivity::class.java)
        settle(1000)
        library.findViewById<com.google.android.material.tabs.TabLayout>(R.id.tag_tabs).getTabAt(2)!!.select()
        settle(500)
        find(library.findViewById(R.id.tag_kinds), TextView::class.java) { it.text.toString() == "Komiks" }!!.performClick()
        settle(500)
        shoot(library, "library_comics")
        val known = library.findViewById<RecyclerView>(R.id.extras_list)
        assertEquals(words, known.adapter!!.itemCount)
        assertTrue("fabuła komiksu" in texts(known))

        // general tags of comics stay with the others, and the words of plots are not looked for on photos
        background {
            Extras.changeTags(app, listOf(comics[0]), setOf("armor"), emptySet())
            val kinds = TagKinds.of(app)
            assertEquals(listOf(TagKind.WORD, TagKind.COMIC, TagKind.COMIC, TagKind.CHARACTER), listOf("armor", "war", "zemsta rodu", "hatsune miku").map(kinds::of))
            assertTrue(PlotTags.onlyForComics(app, emptySet()).containsAll(listOf("war", "zemsta rodu")))
        }
        val after = open(TagManagerActivity::class.java)
        settle(1000)
        shoot(after, "tags_kinds")
        fun own(at: Int): List<String> {
            after.findViewById<ViewGroup>(R.id.tag_sorts).getChildAt(at).performClick()
            settle(500)
            return texts(after.findViewById(R.id.extras_list))
        }
        assertTrue(own(0).let { "armor" in it && "revenge" !in it })
        assertTrue(own(2).let { "revenge" in it && "zemsta rodu" in it && "armor" !in it })
        assertTrue(after.findViewById<View>(R.id.tag_side_note).isShown)
        shoot(after, "tags_kinds_comic")
        // next to each other, each name in one line and whole
        fun fits(id: Int, lines: Int) = after.findViewById<ViewGroup>(id).let { bar -> (0 until bar.childCount).map { bar.getChildAt(it) as TextView } }.forEach {
            assertEquals("${it.text}", lines, it.layout.lineCount)
            assertTrue("${it.text} cut", (0 until lines).all { line -> it.layout.getEllipsisCount(line) == 0 })
        }
        fits(R.id.tag_sorts, 2)
        after.findViewById<com.google.android.material.tabs.TabLayout>(R.id.tag_tabs).getTabAt(2)!!.select()
        settle(500)
        assertEquals(4, after.findViewById<ViewGroup>(R.id.tag_kinds).childCount)
        fits(R.id.tag_kinds, 1)
        after.findViewById<com.google.android.material.tabs.TabLayout>(R.id.tag_tabs).getTabAt(0)!!.select()
        background {
            TagKinds.move(app, "war", TagKind.WORD)
            assertTrue("war" !in PlotTags.words(app) && "war" !in PlotTags.onlyForComics(app, emptySet()))
            TagKinds.move(app, "war", TagKind.COMIC)
            assertTrue("war" in PlotTags.words(app))
        }

        // a new tag of a comic is about its plot unless it is said to be something else
        fun window() = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        fun names(id: Int) = window().findViewById<ViewGroup>(id)!!.let { group -> (0 until group.childCount).map { (group.getChildAt(it) as TextView).text.toString() } }
        TagsDialog(after, listOf(comics[0])) {}
        settle(1500)
        assertTrue("${names(R.id.tags_chips)}", "armor" in names(R.id.tags_chips) && "revenge" in names(R.id.tags_chips))
        val input = window().findViewById<TextView>(R.id.tags_input)!!
        input.text = "re"
        settle(300)
        assertTrue("${names(R.id.tags_comic_first)}", "rescue" in names(R.id.tags_comic_first) && "revenge" !in names(R.id.tags_comic_first))
        shoot(window().window!!.decorView, "tag_window_comic")
        assertEquals(listOf("Komiks", "Zwykły", "Postać"), names(R.id.tags_add_as))
        input.text = "nowy bohater"
        settle(300)
        window().findViewById<ViewGroup>(R.id.tags_add_as)!!.getChildAt(2).performClick()
        settle(300)
        input.text = "zdrada rodu"
        window().getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        settle(1500)
        val sorted = background { TagKinds.of(app) }
        assertEquals(TagKind.CHARACTER to TagKind.COMIC, sorted.of("nowy bohater") to sorted.of("zdrada rodu"))
        assertEquals(TAG_FROM_USER to TAG_FROM_USER, tags(comics[0]).let { it["nowy bohater"] to it["zdrada rodu"] })

        // files among downloads can be moved to the backups
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).apply { mkdirs() }
        PlotModel.Kind.LARGE.parts.forEach { part -> java.io.RandomAccessFile(File(downloads, part.name), "rw").use { it.setLength(part.size) } }
        background {
            assertTrue(PlotModel.ready(app) == null)
            PlotModel.Kind.LARGE.parts.forEach { app.config.setPlotModel(it.name, File(downloads, it.name).let { file -> "${file.path}|${file.lastModified()}" }) }
            assertTrue(PlotModel.ready(app)?.kind == PlotModel.Kind.LARGE && PlotModel.isInDownloads(app))
            assertTrue(PlotModel.move(app))
            assertTrue(!PlotModel.isInDownloads(app))
            assertEquals("not checked again", AutoBackup.folder(app), PlotModel.ready(app)!!.words.parentFile)
            PlotModel.Kind.LARGE.parts.forEach { File(AutoBackup.folder(app), it.name).delete() }
        }

        // the model is found in the downloads, or the way to it is shown
        val ai = open(AgentActivity::class.java)
        ai.findViewById<View>(R.id.agent_comics).performClick()
        settle(500)
        val next = shadowOf(ai).nextStartedActivity
        assertEquals(PlotModelActivity::class.java.name, next.component!!.className)
        val files = open(PlotModelActivity::class.java, next)
        settle(800)
        shoot(files, "comics_model")
        assertTrue(texts(files.window.decorView).toString(), texts(files.window.decorView).any { it.startsWith("Plik 1 z 2 (2") })
        files.findViewById<ViewGroup>(R.id.comics_kinds).getChildAt(0).performClick()
        settle(300)
        assertTrue("the small one", texts(files.window.decorView).any { it.startsWith("Plik 1 z 2 (1") })
        files.findViewById<ViewGroup>(R.id.comics_kinds).getChildAt(1).performClick()
        settle(300)
        files.findViewById<View>(R.id.comics_download_1).performClick()
        val link = shadowOf(files).nextStartedActivity
        assertEquals("huggingface.co", link.data!!.host)
        assertEquals(Intent.ACTION_VIEW, link.action)
    }

    @Test
    fun pagesGoFromTheNewestUnlessChosenOtherwise() {
        makeComics()
        app.config.usualComicOrder = ComicOrder.NEWEST
        background {
            val one = path("komiksy/akcja/akcja1")
            listOf("10" to 3, "1" to 2, "2" to 1).forEach { (name, day) -> File(one, "$name.png").setLastModified(1_700_000_000_000 + day * 86_400_000L) }
            fun names() = Extras.comics(app).first { it.path == one }.pages.map { it.nameWithoutExtension }
            assertEquals(listOf("10", "1", "2"), names())
            // what was read in the other order is forgotten, once
            val key = Extras.index(app, listOf(one)).getValue(one)
            val dao = Extras.dao(app)
            dao.putPlot(Plot(key, "Plot"))
            dao.putComicName(ComicName(key, "Used", ComicNames.USED))
            ComicOrder.forgetMisread(app)
            assertTrue(dao.plotsOf(listOf(key)).isEmpty() && dao.comicNames().size == 1)
            dao.putPlot(Plot(key, "Plot"))
            ComicOrder.forgetMisread(app)
            ComicOrder.choose(app, one, ComicOrder.NEWEST)
            assertEquals("nothing has changed", 1, dao.plotsOf(listOf(key)).size)
            ComicOrder.choose(app, one, ComicOrder.AUTO)
            assertEquals(listOf("1", "2", "10"), names())
            assertTrue("another order is another story", dao.plotsOf(listOf(key)).isEmpty())
        }
    }

    @Test
    fun comicsGetProposedNames() {
        makeComics()
        val one = path("komiksy/akcja/akcja1")
        background {
            Extras.changeTags(app, listOf(one), setOf("sword"), emptySet())
            val eyes = LikenessEyes(knownTags(app).size)
            Agent.work(app, listOf(path("komiksy")), Agent.Job.COMICS, { FakeReader(ArrayList()) }, { eyes })
            assertEquals(listOf("Title of akcja1", "Title of akcja2"), ComicNames.proposals(app).map { it.name }.sorted())
        }
        background {
            val dao = Extras.dao(app)
            val eyes = LikenessEyes(knownTags(app).size)
            val key = Extras.index(app, listOf(one)).getValue(one)
            fun read() = ArrayList<String>().also { log -> Agent.work(app, listOf(one), Agent.Job.COMICS, { FakeReader(log) }, { eyes }) }.any { it.startsWith("read") }
            assertTrue("read already", !read())
            // what the small model wrote is read again by the large one
            dao.putPlot(Plot(key, "Plot of akcja1", PlotModel.Kind.SMALL.name))
            assertTrue(read())
            // after a reset everything is new, and own tags stay
            Extras.changeTags(app, listOf(one), emptySet(), setOf("revenge"))
            PlotModel.reset(app)
            assertTrue(dao.allPlotOdds().isEmpty() && dao.comicNames().isEmpty() && dao.rejected().none { it.ckey == key })
            assertEquals(listOf("sword"), dao.allTags().filter { it.ckey == key }.map { it.tag })
            Agent.work(app, listOf(path("komiksy")), Agent.Job.COMICS, { FakeReader(ArrayList()) }, { eyes })
            assertEquals(setOf("sword", "revenge", "betrayal"), dao.allTags().filter { it.ckey == key }.mapTo(HashSet()) { it.tag })
        }
        val agent = open(AgentActivity::class.java)
        settle(1000)
        agent.findViewById<View>(R.id.agent_comic_names).let { card ->
            assertTrue(card.isShown && "2 propozycje nazw od AI" in texts(card as ViewGroup))
        }
        val menu = agent.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.extras_toolbar).menu
        assertEquals("Model do komiksów" to "Nazwy komiksów od AI", menu.findItem(R.id.comics_kinds).title to menu.findItem(R.id.agent_comic_names).title)
        val bell = open(AgentBellActivity::class.java)
        settle(1000)
        shoot(bell, "bell_names")
        assertTrue("${texts(bell.window.decorView)}", texts(bell.window.decorView).any { it.startsWith("2 nazwy komiksów") })
        assertEquals(ComicNamesActivity::class.java.name, background { AgentNotes.all(app) }.first { it.job == Agent.Job.NAMES }.screen(app)!!.component!!.className)
        // the plot, with what can be done about it
        fun dialog() = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        bell.showPlot(one)
        settle(1000)
        shoot(dialog().window!!.decorView, "plot")
        assertTrue("Plot of akcja1" in texts(dialog().findViewById<ViewGroup>(R.id.plot_text)!!))
        listOf(R.id.plot_repeat to "Powtórz", R.id.plot_delete to "Usuń", R.id.plot_ok to "OK").forEach { (id, name) ->
            dialog().findViewById<TextView>(id)!!.let { button ->
                assertEquals(name, button.text.toString())
                assertTrue("$name is cut", button.isShown && button.layout.getEllipsisCount(0) == 0 && button.layout.lineCount == 1)
            }
        }
        val plot = dialog()
        plot.findViewById<View>(R.id.plot_delete)!!.performClick()
        settle(300)
        dialog().getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        settle(1000)
        assertTrue(!plot.isShowing && background { Extras.dao(app).plotsOf(Extras.index(app, listOf(one)).values.toList()) }.isEmpty())
        // its proposed name went with it
        background { Agent.work(app, listOf(one), Agent.Job.COMICS, { FakeReader(ArrayList()) }, { LikenessEyes(knownTags(app).size) }) }
        val screen = open(ComicNamesActivity::class.java)
        settle(1000)
        shoot(screen, "comic_names")
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        fun row(name: String) = (0 until list.childCount).map(list::getChildAt).first { it.findViewById<TextView>(R.id.tag_name).text == name }
        row("Title of akcja1").findViewById<View>(R.id.tag_like).performClick()
        settle(1000)
        val named = path("komiksy/akcja/Title of akcja1")
        assertTrue(File(named, "1.png").exists() && !File(one).exists())
        assertEquals(listOf("sword"), background { Extras.tagsOf(app, listOf(named)) }.values.flatten().filter { it.source == TAG_FROM_USER }.map { it.tag })
        assertEquals("wcześniej: akcja1", row("Title of akcja1").findViewById<TextView>(R.id.tag_recipe).text.toString())
        row("Title of akcja1").findViewById<View>(R.id.tag_like).performClick()
        settle(1000)
        assertTrue("taken back", File(one, "1.png").exists())
        row("Title of akcja2").findViewById<View>(R.id.tag_menu).performClick()
        settle(1000)
        assertEquals(listOf("Title of akcja1"), background { fillGalleryCache(); ComicNames.proposals(app) }.map { it.name })
    }

    @Test
    fun comicsAreMovedWhole() {
        makeComics()
        background {
            val one = path("komiksy/akcja/akcja1")
            Extras.changeTags(app, listOf(one), setOf("sword"), emptySet())
            ComicOrder.set(app, one, ComicOrder.NEWEST)
            File(path("komiksy/inne")).mkdirs()
            Folders.setType(app, path("komiksy/inne"), Folders.COMIC_SET)
            assertTrue(path("komiksy/inne") in ComicMove.places(app, listOf(one)) && path("komiksy/akcja") !in ComicMove.places(app, listOf(one)))
            assertEquals(1, ComicMove.run(app, listOf(one), path("komiksy/inne"), false))
            val there = path("komiksy/inne/akcja1")
            assertTrue(!File(one).exists())
            assertEquals(listOf("1.png", "10.png", "2.png"), File(there).list()!!.sorted())
            fillGalleryCache()
            assertEquals("with its tags and order", listOf("sword") to ComicOrder.NEWEST, Extras.tagsOf(app, listOf(there)).values.flatten().map { it.tag } to ComicOrder.of(app, there))
            // outside of folders of comics it is still one, and a taken name is not written over
            File(path("zwykly/akcja1")).mkdirs()
            assertEquals(1, ComicMove.run(app, listOf(there), path("zwykly"), false))
            assertTrue(Folders.isComic(app, path("zwykly/akcja1_1")) && File(path("zwykly/akcja1_1/1.png")).exists())
            assertEquals(1, ComicMove.run(app, listOf(path("zwykly/akcja1_1")), path("komiksy/inne"), true))
            assertTrue(File(path("zwykly/akcja1_1/1.png")).exists() && File(path("komiksy/inne/akcja1_1/1.png")).exists())
            assertTrue("not into itself", !ComicMove.canGo(listOf(path("komiksy")), path("komiksy/inne")))
        }
    }

    @Test
    fun theWholeCoverIsShown() {
        fun shape(width: Int, height: Int) = WholeCover().transform(app, com.bumptech.glide.load.resource.SimpleResource(Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)).let { it as com.bumptech.glide.load.engine.Resource<Bitmap> }, 200, 290).get().let { it.width to it.height }
        assertEquals("narrower", 186 to 290, shape(640, 1000))
        assertEquals("wider", 200 to 267, shape(750, 1000))
        assertEquals("the beginning of a strip", 200 to 290, shape(800, 8000))
    }

    @Test
    fun keysOfManyFilesAreRememberedUntilTheGalleryLoads() {
        (100 until 160).forEach { picture("DCIM/Ninja/p$it.png", it, 40, 40) }
        background {
            fillGalleryCache()
            Extras.refresh(app)
            val many = Extras.visibleMedia(app).map { it.path }
            val one = path("Ninja/p100.png")
            val first = Extras.index(app, many)
            assertEquals(many.toSet(), first.keys)
            File(one).writeBytes(File(path("Ninja/p101.png")).readBytes() + 1)
            File(one).setLastModified(1_000_000_000_000)
            assertEquals("not read again", first[one], Extras.index(app, many)[one])
            val now = Extras.index(app, listOf(one)).getValue(one)
            assertTrue("a few are always checked", now != first[one])
            assertEquals(now, Extras.index(app, many)[one])
            File(one).writeBytes(File(path("Ninja/p102.png")).readBytes() + 2)
            File(one).setLastModified(1_100_000_000_000)
            Extras.refresh(app)
            assertTrue("and all of them when the gallery loads", Extras.index(app, many)[one] != now)
        }
    }

    @Test
    fun picturesMadeByAiComeUpLessOften() {
        val (one, two) = listOf("Ninja/cien.png", "Samuraje/zbroja 1.png").map(::path)
        fun item(path: String) = background { Extras.feedItems(app) }.first { path in it.unit.paths }
        fun score(path: String) = item(path).let { FeedEngine(listOf(it), 0).score(it.copy(tags = emptySet(), liked = false)) to it }
        background { Extras.index(app, listOf(one, two)).let { keys -> Extras.dao(app).replaceAgentTags(listOf(keys.getValue(one)), listOf(TagRow(keys.getValue(one), "ai generated", TAG_FROM_AGENT))) } }
        assertTrue("only a guess", !item(one).madeByAi)
        background { Extras.changeTags(app, listOf(one), setOf("ai generated"), emptySet()) }
        assertTrue(item(one).madeByAi && !item(two).madeByAi)
        assertEquals(0.8, score(two).first - score(one).first, 1e-6)
        background { Extras.setReaction(app, one, LIKED) }
        val liked = item(one)
        val engine = FeedEngine(listOf(liked), 0)
        assertEquals("a heart takes it back", engine.score(liked.copy(madeByAi = false)), engine.score(liked), 1e-9)
    }

    @Test
    fun aSearchByTagIsShuffledAndCanPlay() {
        (100 until 130).forEach { picture("DCIM/Ninja/p$it.png", it, 40, 40) }
        background {
            fillGalleryCache()
            Extras.changeTags(app, (100 until 130).map { path("Ninja/p$it.png") }, setOf("elf"), emptySet())
        }
        val screen = open(TagsActivity::class.java)
        settle(800)
        val toolbar = screen.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.extras_toolbar)
        val orders = (1..2).map {
            screen.findViewById<TextView>(R.id.tags_field).text = "elf"
            settle(500)
            find(screen.window.decorView, com.google.android.material.chip.Chip::class.java) { it.text.startsWith("elf") }!!.performClick()
            settle(500)
            toolbar.menu.performIdentifierAction(R.id.play_results, 0)
            val next = shadowOf(screen).nextStartedActivity
            assertTrue(next.getBooleanExtra("play", false))
            if (it == 1) {
                shoot(screen, "tags_play")
                val player = open(RandomActivity::class.java, Intent(next))
                settle(500)
                val pager = player.findViewById<PagesPager>(R.id.random_pager)
                shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(6))
                settle(300)
                assertEquals("the next one after five seconds", 1, pager.currentItem)
            }
            toolbar.menu.performIdentifierAction(R.id.clear_tags, 0)
            settle(300)
            next.getStringArrayListExtra("paths")!!.toList()
        }
        assertEquals(30, orders[0].size)
        assertTrue("another order every time", orders[0] != orders[1] && orders[0].toSet() == orders[1].toSet())
        assertTrue(!toolbar.menu.findItem(R.id.order_newest).isVisible)
    }

    @Test
    fun comicsStayOutOfShufflingAndHaveTheirOwnTags() {
        makeComics()
        makeStoryAndTags()
        background {
            assertTrue(Extras.playUnits(app, "").flatMap { it.paths }.none { it.contains("komiksy") })
            assertTrue(Extras.feedItems(app).none { it.folder.contains("komiksy") })
            val comics = Extras.comics(app)
            assertEquals(listOf("akcja1", "akcja2"), comics.map { it.name }.sorted())
            assertEquals(listOf("1.png", "2.png", "10.png"), comics.first { it.name == "akcja1" }.pages.map { it.name })
            assertEquals(setOf(path("komiksy"), path("komiksy/akcja")), Folders.comicSets(app, comics.map { it.path }).toSet())
            Extras.changeTags(app, listOf(path("komiksy/akcja/akcja1")), setOf("sword", "war"), emptySet())
            // the folder gets a real name later
            File(path("komiksy/akcja/akcja1")).renameTo(File(path("komiksy/akcja/Samuraj")))
            fillGalleryCache()
            assertEquals(setOf("sword", "war"), Extras.tagsOf(app, listOf(path("komiksy/akcja/Samuraj"))).values.flatten().map { it.tag }.toSet())
        }
        val screen = open(TagsActivity::class.java, Intent(app, TagsActivity::class.java).putExtra("tag", "sword"))
        val shown = texts(screen.findViewById(R.id.tags_grid))
        assertTrue("$shown", "Samuraj" in shown)
        // the story with "sword" on its last photo comes whole
        assertEquals("one cover and four photos", 5, screen.findViewById<RecyclerView>(R.id.tags_grid).adapter!!.itemCount)
        shoot(screen, "tags_comic")
        shoot(open(TagManagerActivity::class.java), "tag_manager")
        val set = open(MainActivity::class.java, Intent(app, MainActivity::class.java).putExtra(MANAGE_FOLDER, path("komiksy/akcja")).putExtra(SELECT_FOLDER, path("komiksy/akcja/akcja2")))
        settle(2500)
        waitFor { set.findViewById<RecyclerView>(R.id.directories_grid).adapter?.actMode()?.menu }
        shoot(set, "comic_set")
        val dirs = set.findViewById<RecyclerView>(R.id.directories_grid).adapter as org.fossify.gallery.adapters.DirectoryAdapter
        fun option() = dirs.actMode()!!.menu.findItem(R.id.cab_comic_tags)
        assertTrue("an icon of its own", option().isVisible && option().icon != null)
        // both comics at once
        dirs.actionItemPressed(R.id.cab_select_all)
        settle(500)
        assertTrue(option().isVisible)
        assertEquals("Tagi komiksu", option().title.toString())
        dirs.actionItemPressed(R.id.cab_comic_tags)
        settle(1000)
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        assertTrue("${texts(dialog.window!!.decorView)}", "Tagi dla komiksów: 2" in texts(dialog.window!!.decorView))
        dialog.findViewById<TextView>(R.id.tags_input)!!.text = "seria"
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        settle(1000)
        background {
            val both = listOf(path("komiksy/akcja/Samuraj"), path("komiksy/akcja/akcja2"))
            assertTrue(Extras.tagsOf(app, both).values.also { assertEquals(2, it.size) }.all { rows -> rows.any { it.tag == "seria" && it.source == TAG_FROM_USER } })
        }
    }

    @Test
    fun photosBecomeAComic() {
        makeComics()
        val screen = open(AddComicActivity::class.java, Intent(app, AddComicActivity::class.java)
            .putStringArrayListExtra("paths", arrayListOf(path("Samuraje/zbroja 10.png"), path("Samuraje/zbroja 2.png"))))
        // the name comes after two trips to the disk, which take longer on a busy computer
        for (i in 1..20) if (screen.findViewById<TextView>(R.id.story_name).text.isEmpty()) settle(500)
        assertEquals("akcja3", screen.findViewById<TextView>(R.id.story_name).text.toString())
        shoot(screen, "add_comic")
        screen.findViewById<View>(R.id.extras_button).performClick()
        settle()
        assertEquals(setOf("1.png", "2.png"), File(path("komiksy/akcja/akcja3")).list()!!.toSet())
        assertTrue(!File(path("Samuraje/zbroja 2.png")).exists())
        assertTrue(screen.isFinishing)
    }

    @Test
    fun shuffledOrderStaysAndStoriesAreFramed() {
        (1..7).forEach { picture("DCIM/Anime/$it.png", it, 400, 400) }
        background {
            fillGalleryCache()
            val names = listOf("5", "1", "7", "3", "2", "6", "4").map { "$it.png" }
            Extras.dao(app).savePhotoOrder(path("Anime"), names)
            val keys = Extras.index(app, listOf("3", "6", "1").map { path("Anime/$it.png") })
            Extras.saveStory(app, null, "Trening", listOf("3", "6", "1").map { keys.getValue(path("Anime/$it.png")) })
        }
        val screen = open(MediaActivity::class.java, Intent(app, MediaActivity::class.java).putExtra(DIRECTORY, path("Anime")).putExtra(SKIP_AUTHENTICATION, true))
        settle(2500)
        val shown = (screen.findViewById<RecyclerView>(R.id.media_grid).adapter as org.fossify.gallery.adapters.MediaAdapter).media.filterIsInstance<Medium>()
        assertEquals(listOf("5", "3", "6", "1", "7", "2", "4").map { "$it.png" }, shown.map { it.name })
        shoot(screen, "story_frame")
    }

    @Test
    fun coverIsChosenFromTheFolder() {
        val screen = open(CoverActivity::class.java, Intent(app, CoverActivity::class.java).putExtra(SCOPE_FOLDER, path("Samuraje")))
        settle(1000)
        assertEquals("a set has nothing but photos", listOf("Wybrane zdjęcie", "Losowo", "Losowo ulubione", "Losowo najlepsze"), texts(screen.findViewById(R.id.cover_modes)))
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        list.findViewHolderForAdapterPosition(1)!!.itemView.performClick()
        settle(300)
        shoot(screen, "cover")
        find(screen.window.decorView, android.widget.Button::class.java) { it.text.toString().equals("ok", true) }!!.performClick()
        assertEquals(path("Samuraje"), app.config.parseAlbumCovers().single().path)
    }

    @Test
    fun aFolderShowsCoversOfWhatIsInIt() {
        (1..5).forEach { set -> (1..3).forEach { picture("DCIM/Zbiory/z$set/$it.png", set * 5 + it, 300, if (set % 2 == 0) 450 else 300) } }
        background { fillGalleryCache() }
        val folder = path("Zbiory")
        fun set(i: Int) = path("Zbiory/z$i")
        fun tile(of: String) = Directory(null, of, "usual", "x", 1, 1, 1, 1, 1, 1, "x")
        fun cover(of: String = folder) = FolderCovers.of(tile(of))
        fun prepare() = background { FolderCovers.prepare(app, app.directoryDB.getAll()) }
        fun usual(i: Int) = background { app.directoryDB.getDirectoryThumbnail(set(i))!! }
        prepare()
        assertEquals("nothing chosen", "usual", cover())

        // chosen on the screen: a few, in the order they were tapped
        val screen = open(CoverActivity::class.java, Intent(app, CoverActivity::class.java).putExtra(SCOPE_FOLDER, folder))
        settle(1000)
        val modes = screen.findViewById<ViewGroup>(R.id.cover_modes)
        assertEquals(listOf("Jedna okładka", "Kilka okładek", "Losowo", "Losowo ulubione", "Losowo najlepsze", "Wybrane zdjęcie"), texts(modes))
        modes.getChildAt(1).performClick()
        settle(800)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        assertEquals(5, list.adapter!!.itemCount)
        listOf(2, 0, 1, 3, 4).forEach {
            list.findViewHolderForAdapterPosition(it)!!.itemView.performClick()
            settle(200)
        }
        shoot(screen, "cover_several")
        assertTrue("a fifth is too many", texts(list).count { it.matches(Regex("\\d\\. .*")) } == 4)
        find(screen.window.decorView, android.widget.Button::class.java) { it.text.toString().equals("ok", true) }!!.performClick()
        settle(2000)
        assertTrue(screen.isFinishing)
        val choice = FolderCovers.choiceOf(app, folder)!!
        assertEquals(CoverChoice.Mode.SEVERAL to 4, choice.mode to choice.paths.size)
        val mosaic = android.graphics.BitmapFactory.decodeFile(cover())
        assertEquals(720 to 720, mosaic.width to mosaic.height)
        File(File(System.getProperty("java.io.tmpdir"), "shots").apply { mkdirs() }, "cover_mosaic.png").outputStream().use { mosaic.compress(Bitmap.CompressFormat.PNG, 100, it) }

        fun choose(of: String, mode: CoverChoice.Mode, vararg paths: String) {
            FolderCovers.choose(app, of, CoverChoice(mode, paths.toList()))
            prepare()
        }
        choose(folder, CoverChoice.Mode.ONE, set(3))
        assertEquals(usual(3), cover())
        // a random one stays until the gallery is opened again, then it is another one
        choose(folder, CoverChoice.Mode.RANDOM)
        val covers = (1..5).map(::usual)
        var now = cover()
        repeat(6) {
            assertTrue(now, now in covers)
            prepare()
            assertEquals("the same for now", now, cover())
            FolderCovers.renew()
            prepare()
            assertTrue("another one", cover() != now)
            now = cover()
        }
        // a set with a random photo, and the folder shows what the set does
        choose(set(3), CoverChoice.Mode.RANDOM)
        choose(folder, CoverChoice.Mode.ONE, set(3))
        assertEquals(set(3), File(cover(set(3))).parent)
        assertEquals(cover(set(3)), cover())
        val first = cover(set(3))
        FolderCovers.renew()
        prepare()
        assertTrue(cover(set(3)) != first)

        // what is locked is not shown on the outside
        app.config.addFolderProtection(set(3), "hash", 1)
        prepare()
        assertEquals("usual", cover())
        assertTrue(background { FolderCovers.setsIn(app, folder, app.directoryDB.getAll()) }.none { it.path == set(3) })
        app.config.removeFolderProtection(set(3))

        // only photos with a heart
        choose(folder, CoverChoice.Mode.LIKED)
        assertEquals("no hearts yet", "usual", cover())
        val hearts = listOf("Zbiory/z1/2.png", "Zbiory/z3/1.png", "Zbiory/z3/3.png").map(::path)
        background { (hearts + path("Samuraje/zbroja 2.png")).forEach { app.mediaDB.updateFavorite(it, true) } }
        val drawn = HashSet<String>()
        repeat(30) {
            FolderCovers.renew()
            prepare()
            drawn.add(cover())
        }
        assertEquals(hearts.toSet(), drawn)
        // but no pages of comics
        background { Extras.changeTags(app, listOf(hearts[0]), setOf("comic"), emptySet()) }
        drawn.clear()
        repeat(20) {
            FolderCovers.renew()
            prepare()
            drawn.add(cover())
        }
        assertEquals(hearts.drop(1).toSet(), drawn)
        background { Extras.changeTags(app, listOf(hearts[0]), emptySet(), setOf("comic")) }
        choose(set(3), CoverChoice.Mode.LIKED)
        assertTrue(cover(set(3)) in hearts.drop(1))
        choose(folder, CoverChoice.Mode.ONE, set(3))
        assertEquals("the folder shows what the set does", cover(set(3)), cover())
        // a heart taken back, and a locked set
        background { app.mediaDB.updateFavorite(cover(set(3)), false) }
        val gone = cover(set(3))
        prepare()
        assertTrue(cover(set(3)) != gone && cover(set(3)) in hearts)
        choose(folder, CoverChoice.Mode.LIKED)
        app.config.addFolderProtection(set(3), "hash", 1)
        prepare()
        assertEquals(hearts[0], cover())
        app.config.removeFolderProtection(set(3))
        choose(set(3), CoverChoice.Mode.RANDOM)

        // a renamed folder keeps its cover
        choose(folder, CoverChoice.Mode.ONE, set(3))
        background { Folders.renamed(app, folder, path("Nowe")) }
        assertEquals(listOf(path("Nowe/z3")), FolderCovers.choiceOf(app, path("Nowe"))!!.paths)
        assertEquals(CoverChoice.Mode.RANDOM, FolderCovers.choiceOf(app, path("Nowe/z3"))!!.mode)
        app.config.albumCovers = ""
        prepare()
        assertEquals("usual", cover())
    }

    @Test
    fun aComicAlwaysShowsItsFirstPage() {
        (1..3).forEach { picture("DCIM/Komiks/$it.png", it, 300, 450) }
        background {
            fillGalleryCache()
            Folders.setType(app, path("Komiks"), Folders.COMIC)
            val pages = ArrayList(listOf(1, 2, 3).map { Medium(null, "$it.png", path("Komiks/$it.png"), path("Komiks"), 1, 1, 1, 1, 0, false, 0L, 0L) })
            fun cover() = with(app) { createDirectoryFromMedia(path("Komiks"), pages, config.parseAlbumCovers(), "", HashSet(), false, ArrayList()) }.tmb
            FolderCovers.choose(app, path("Komiks"), CoverChoice(CoverChoice.Mode.PHOTO, listOf(path("Komiks/3.png"))))
            assertEquals(path("Komiks/1.png"), cover())
            FolderCovers.choose(app, path("Komiks"), CoverChoice(CoverChoice.Mode.RANDOM))
            FolderCovers.prepare(app, app.directoryDB.getAll())
            assertEquals("page", FolderCovers.of(Directory(null, path("Komiks"), "page", "x", 1, 1, 1, 1, 1, 1, "x")))
            Folders.setType(app, path("Komiks"), Folders.PHOTOS)
            FolderCovers.choose(app, path("Komiks"), CoverChoice(CoverChoice.Mode.PHOTO, listOf(path("Komiks/3.png"))))
            assertEquals("any other set can have another one", path("Komiks/3.png"), cover())
            FolderCovers.choose(app, path("Komiks"), null)
        }
    }

    @Test
    fun dataFromTheFirstVersionIsKept() {
        makeStoryAndTags()
        ExtrasDatabase.closeForTests()
        val file = app.getDatabasePath("extras.db").path
        android.database.sqlite.SQLiteDatabase.openDatabase(file, null, 0).use { db ->
            listOf("folder_types", "photo_order", "liked_tags", "main_tags", "looks", "rejected_tags", "agent_before", "placed", "tag_log", "confirmed_tags", "reviewed", "recipes", "accepted_tags", "folder_bans", "tag_log_photos").forEach { db.execSQL("DROP TABLE $it") }
            db.execSQL("DROP TABLE plots")
            db.version = 1
        }
        background {
            assertEquals("Wyprawa", Extras.dao(app).allStories().single().name)
            assertEquals(7, Extras.dao(app).allTags().size)
            Extras.dao(app).likeTags(listOf(LikedTag("sword")))
            Extras.dao(app).renameTag("sword", "katana")
            assertEquals(listOf("katana"), Extras.dao(app).likedTags())
            assertEquals(2, Extras.dao(app).rowsWithTag("katana").size)
        }
    }

    @Test
    fun storyKeepsTheOrderInWhichPhotosWereTapped() {
        val screen = open(MediaActivity::class.java, Intent(app, MediaActivity::class.java).putExtra(DIRECTORY, path("Samuraje")).putExtra(SKIP_AUTHENTICATION, true))
        settle(2500)
        val grid = screen.findViewById<RecyclerView>(R.id.media_grid)
        val adapter = grid.adapter as org.fossify.gallery.adapters.MediaAdapter
        val order = listOf(2, 0, 3)
        order.forEachIndexed { i, at ->
            val holder = grid.findViewHolderForAdapterPosition(at)!!.itemView
            if (i == 0) holder.performLongClick() else holder.performClick()
            settle(300)
        }
        shoot(screen, "selection")
        val menu = adapter.actMode()!!.menu
        val shown = (0 until menu.size()).map(menu::getItem).filter { it.isVisible }.map { it.title.toString() }
        assertEquals("$shown", 2, shown.count { it == "Połącz w historię" })
        assertTrue("$shown", "Przenieś do komiksów" in shown)
        val expected = order.map { (adapter.media[it] as Medium).path }
        adapter.actionItemPressed(R.id.cab_create_story)
        settle()
        val next = shadowOf(screen).nextStartedActivity
        assertEquals(StoryEditActivity::class.java.name, next.component!!.className)
        assertEquals(expected, next.getStringArrayListExtra("paths"))
    }

    @Test
    fun folderOrderIsSavedRightAfterDropping() {
        picture("Download/inne.png", 9, 500, 500)
        picture("Pictures/obraz.png", 8, 500, 500)
        background { fillGalleryCache() }
        val main = open(MainActivity::class.java)
        settle(2500)
        val grid = main.findViewById<RecyclerView>(R.id.directories_grid)
        val adapter = grid.adapter as org.fossify.gallery.adapters.DirectoryAdapter
        val before = adapter.dirs.map { it.name }
        assertEquals(3, before.size)
        grid.findViewHolderForAdapterPosition(0)!!.itemView.performLongClick()
        settle(300)
        adapter.actionItemPressed(R.id.cab_change_order)
        adapter.onRowMoved(0, 2)
        adapter.onRowClear(null)
        // the app is closed here without leaving the arranging mode
        val again = open(MainActivity::class.java)
        settle(2500)
        val after = (again.findViewById<RecyclerView>(R.id.directories_grid).adapter as org.fossify.gallery.adapters.DirectoryAdapter).dirs.map { it.name }
        assertEquals(listOf(before[1], before[2], before[0]), after)
    }

    @Test
    fun drawnStoryPlaysInOrder() {
        makeStoryAndTags()
        val screen = open(RandomActivity::class.java, Intent(app, RandomActivity::class.java).putExtra(SCOPE_FOLDER, dcim.path))
        val pager = screen.findViewById<ViewPager>(R.id.random_pager)
        val title = screen.findViewById<TextView>(R.id.random_title)
        val seen = ArrayList<String>()
        repeat(12) {
            seen.add(title.text.toString())
            if (title.text == "2/3") shoot(screen, "random_story")
            pager.setCurrentItem(pager.currentItem + 1, false)
            settle(150)
        }
        val at = seen.indexOf("1/3")
        assertTrue("$seen", at >= 0 && at + 2 < seen.size)
        assertEquals(listOf("1/3", "2/3", "3/3"), seen.subList(at, at + 3))
        // 5 photos outside the story + 1 story = the first 8 pages
        assertEquals(1, seen.take(8).count { it == "1/3" })
    }

    @Test
    fun storyCanBeSkipped() {
        makeStoryAndTags()
        val screen = open(RandomActivity::class.java, Intent(app, RandomActivity::class.java).putExtra(SCOPE_FOLDER, dcim.path))
        val pager = screen.findViewById<ViewPager>(R.id.random_pager)
        val title = screen.findViewById<TextView>(R.id.random_title)
        repeat(10) {
            if (title.text.toString() == "1/3") {
                screen.findViewById<View>(R.id.random_skip).performClick()
                settle(150)
                assertTrue(title.text.toString(), !title.text.endsWith("/3"))
                return
            }
            pager.setCurrentItem(pager.currentItem + 1, false)
            settle(150)
        }
        throw AssertionError("story was never drawn")
    }

    @Test
    fun storyEditorSavesTheOrder() {
        val paths = arrayListOf(path("Samuraje/zbroja 10.png"), path("Samuraje/zbroja 2.png"), path("Samuraje/zbroja 1.png"))
        val screen = open(StoryEditActivity::class.java, Intent(app, StoryEditActivity::class.java).putStringArrayListExtra("paths", paths))
        assertTrue("stories have no names", !screen.findViewById<View>(R.id.story_name).isShown)
        shoot(screen, "story_edit")
        val order = {
            background {
                val dao = Extras.dao(app)
                val pathByKey = dao.allKeys().associate { it.ckey to it.path }
                dao.allStoryItems().map { pathByKey[it.ckey] }
            }
        }
        screen.findViewById<View>(R.id.extras_button).performClick()
        settle()
        assertEquals(paths, order())

        val again = open(StoryEditActivity::class.java, Intent(app, StoryEditActivity::class.java).putExtra("story_id", background { Extras.dao(app).allStories().single().id }))
        val toolbar = again.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.extras_toolbar)
        toolbar.menu.performIdentifierAction(R.id.sort_by_name, 0)
        again.findViewById<View>(R.id.extras_button).performClick()
        settle()
        assertEquals(paths.reversed(), order())
        assertTrue("nothing to delete yet", !screen.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.extras_toolbar).menu.findItem(R.id.delete_story).isVisible)

        val last = open(StoryEditActivity::class.java, Intent(app, StoryEditActivity::class.java).putExtra("story_id", background { Extras.dao(app).allStories().single().id }))
        val menu = last.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.extras_toolbar).menu
        assertTrue(menu.findItem(R.id.delete_story).isVisible)
        menu.performIdentifierAction(R.id.delete_story, 0)
        settle(500)
        assertEquals("asks first", 1, background { Extras.dao(app).allStories() }.size)
        val question = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        question.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        settle(1000)
        assertTrue(background { Extras.dao(app).allStories() }.isEmpty())
        assertTrue(last.isFinishing)
        assertTrue("photos stay", paths.all { File(it).exists() })
    }

    @Test
    fun tagFilterFindsPhotosAcrossFolders() {
        makeStoryAndTags()
        val screen = open(TagsActivity::class.java)
        screen.findViewById<View>(R.id.tags_arrow).performClick()
        settle(300)
        fun tap(name: String) {
            chip(screen, name)!!.performClick()
            settle(300)
        }
        tap("sword")
        assertEquals("the story comes whole", setOf("zbroja 1.png", "rynek_01.png", "rynek_02.png", "dach.png"), shownNames(screen).toSet())
        tap("samurai")
        assertEquals(listOf("zbroja 1.png"), shownNames(screen))
        tap("samurai")
        assertEquals("sword without samurai", setOf("rynek_01.png", "rynek_02.png", "dach.png"), shownNames(screen).toSet())
        shoot(screen, "tags")
        tap("samurai")
        assertEquals("the third tap clears it", 4, shownNames(screen).size)
        tap("sword")
        tap("sword")
        assertEquals(8, shownNames(screen).size)
        tap("Bez tag")
        assertEquals(setOf("zbroja 10.png", "cien.png", "kopia.png"), shownNames(screen).toSet())
    }

    @Test
    fun aDuplicateFromAStoryCannotBeDeleted() {
        // three copies of one photo, and the story lies where the newest of them is
        val original = File(path("Ninja/cien.png"))
        val inStory = File(path("Historia/cien.png")).also { original.copyTo(it) }
        inStory.setLastModified(original.lastModified() + 500_000)
        picture("DCIM/Historia/dalej.png", 71, 60, 60)
        picture("DCIM/Historia/koniec.png", 72, 60, 60)
        val pages = listOf("Historia/cien.png", "Historia/dalej.png", "Historia/koniec.png").map(::path)
        background {
            fillGalleryCache()
            Extras.saveStory(app, null, "", Extras.index(app, pages).let { index -> pages.map(index::getValue) })
        }
        val screen = open(DuplicatesActivity::class.java, Intent(app, DuplicatesActivity::class.java).putExtra(SCOPE_FOLDER, dcim.path))
        settle(1500)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        fun rows() = (0 until list.childCount).map { list.getChildAt(it) }.filter { it.id == R.id.duplicate_holder }
        fun isStory(row: View) = "W historii" in row.findViewById<TextView>(R.id.duplicate_path).text
        shoot(screen, "duplicates_story")
        assertEquals(3, rows().size)
        val marked = rows().single(::isStory)
        assertTrue(marked.findViewById<TextView>(R.id.duplicate_path).text.toString(), "Historia/cien.png" in marked.findViewById<TextView>(R.id.duplicate_path).text)
        assertTrue(!marked.findViewById<View>(R.id.duplicate_check).isShown)
        assertTrue("the other two may go", rows().filterNot(::isStory).all { it.findViewById<android.widget.CompoundButton>(R.id.duplicate_check).isChecked })
        assertTrue(screen.findViewById<TextView>(R.id.extras_button).text.startsWith("Usuń kopie: 2"))

        marked.performClick()
        settle(300)
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        settle(500)
        assertEquals("leads to the story instead", StoryEditActivity::class.java.name, shadowOf(screen).nextStartedActivity.component!!.className)
        // without the other copies the story is still whole
        background {
            original.delete()
            File(path("Samuraje/kopia.png")).delete()
            fillGalleryCache()
            val media = Extras.visibleMedia(app)
            assertEquals(pages, Extras.stories(app, media, Extras.index(app, media.map { it.path })).single().paths)
        }
        assertTrue("still not chosen", screen.findViewById<TextView>(R.id.extras_button).text.startsWith("Usuń kopie: 2"))
    }

    @Test
    fun duplicatesAreListedAndOneStays() {
        val screen = open(DuplicatesActivity::class.java)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        assertEquals(3, list.adapter!!.itemCount)
        assertTrue(screen.findViewById<TextView>(R.id.extras_button).text.contains("1"))
        shoot(screen, "duplicates")
        // the unchecked original cannot be checked as well
        find(list, View::class.java) { it.id == R.id.duplicate_holder }!!.performClick()
        settle(200)
        assertTrue(screen.findViewById<TextView>(R.id.extras_button).text.toString(), screen.findViewById<TextView>(R.id.extras_button).text.contains("1"))
    }

    @Test
    fun copiesMadeAMomentAgoAreFound() {
        // copied after the gallery built its own list
        listOf("rynek_01_1.png", "rynek_01_2.png").forEach { File(path("rynek_01.png")).copyTo(File(dcim, it)) }
        val screen = open(DuplicatesActivity::class.java, Intent(app, DuplicatesActivity::class.java).putExtra(SCOPE_FOLDER, dcim.path))
        val shown = texts(screen.findViewById(R.id.extras_list))
        assertTrue("$shown", listOf("rynek_01.png", "rynek_01_1.png", "rynek_01_2.png").all { name -> shown.any { it.endsWith(name) } })
        screen.findViewById<View>(R.id.extras_button).let { assertTrue((it as TextView).text.contains("3")) }
    }

    @Test
    fun barsHideByThemselves() {
        val screen = open(RandomActivity::class.java, Intent(app, RandomActivity::class.java).putExtra(SCOPE_FOLDER, dcim.path))
        val bar = screen.findViewById<View>(R.id.random_bottom)
        assertTrue(bar.isShown)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(4))
        settle(300)
        assertTrue(!bar.isShown && !screen.findViewById<View>(R.id.random_top).isShown)
    }

    @Test
    fun feedShowsTallAndWidePhotosWhole() {
        app.config.rememberViews = false
        FakeMediaStore.files().forEach { it.delete() }
        listOf("wysokie" to (300 to 1500), "szerokie" to (1500 to 300)).forEach { (name, size) -> picture("DCIM/$name.png", 3, size.first, size.second) }
        background {
            app.directoryDB.getAll().forEach { dir -> app.mediaDB.getMediaFromPath(dir.path).forEach { app.mediaDB.deleteMediumPath(it.path) } }
            app.directoryDB.getAll().forEach { app.directoryDB.deleteDirPath(it.path) }
            fillGalleryCache()
        }
        val screen = open(FeedActivity::class.java)
        settle(1500)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        val heights = (0 until list.childCount).map { list.getChildAt(it).findViewById<View>(R.id.feed_pages) }.map { it.height to it.width }
        assertTrue("$heights", heights.any { (h, w) -> h > w && h < list.height } )
        shoot(screen, "feed_shapes")
    }

    @Test
    fun feedKeepsTagsShortAndADislikeCanBeTakenBack() {
        val photos = background { Extras.feedItems(app) }.flatMap { it.unit.paths }
        background {
            Extras.changeTags(app, photos, setOf("moj", "ninja"), emptySet())
            val keys = Extras.index(app, photos).values.distinct()
            Extras.dao(app).putTags(keys.flatMap { key -> listOf("sword", "armor", "night", "roof", "hood").map { TagRow(key, it, TAG_FROM_AGENT) } })
        }
        val screen = open(FeedActivity::class.java)
        settle(1000)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        fun labels() = list.getChildAt(0).findViewById<ViewGroup>(R.id.feed_chips).let { group -> (0 until group.childCount).map { (group.getChildAt(it) as TextView).text.toString() } }
        fun tap(at: Int) {
            list.getChildAt(0).findViewById<ViewGroup>(R.id.feed_chips).getChildAt(at).performClick()
            settle(300)
        }
        assertEquals(5, labels().size)
        assertEquals("own ones first", setOf("moj", "ninja"), labels().take(2).toSet())
        assertEquals(listOf("jeszcze 4", "+"), labels().takeLast(2))
        shoot(screen, "feed_quiet")
        tap(3)
        assertEquals(9, labels().size)
        shoot(screen, "feed_open")
        tap(7)
        assertEquals("jeszcze 4", labels()[3])

        // a tap on a tag asks whether to take it off, and only from this photo
        val before = background { Extras.dao(app).allTags().size }
        fun dialog() = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val tag = labels()[0]
        tap(0)
        assertEquals("no longer leads to another screen", null, shadowOf(screen).nextStartedActivity)
        shootDialog(dialog(), "feed_tag_remove")
        dialog().getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick()
        settle(800)
        assertEquals(before, background { Extras.dao(app).allTags().size })
        tap(0)
        dialog().getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        settle(1500)
        assertTrue("$tag in ${labels()}", tag !in labels())
        assertEquals(before - 1, background { Extras.dao(app).allTags().size })

        val count = list.adapter!!.itemCount
        list.getChildAt(0).findViewById<View>(R.id.feed_less).performClick()
        settle(1000)
        assertEquals(count - 1, list.adapter!!.itemCount)
        assertTrue(background { Extras.feedItems(app) }.any { it.disliked })
        shoot(screen, "feed_undo")
        find(screen.window.decorView, TextView::class.java) { it.text.toString().equals("Cofnij", true) }!!.performClick()
        settle(1000)
        assertEquals(count, list.adapter!!.itemCount)
        assertTrue(background { Extras.feedItems(app) }.none { it.disliked })
    }

    @Test
    fun theFeedStartsWithTheRarestTagsAndHasFilms() {
        val film = File(dcim, "Ninja/film.mp4").apply { writeText("film") }.path
        background {
            fillGalleryCache()
            val photos = Extras.feedItems(app).flatMap { it.unit.paths }
            assertTrue("films too", film in photos)
            listOf("czesty", "moj", "inny", "jeszcze").forEach { Extras.changeTags(app, photos, setOf(it), emptySet()) }
            Extras.changeTags(app, photos.take(3), setOf("rzadki"), emptySet())
            Extras.changeTags(app, photos.take(1), setOf("najrzadszy"), emptySet())
            // everything but one photo and the film is out of the way
            (photos - photos[0] - film).forEach { Extras.setReaction(app, it, -1) }
        }
        val screen = open(FeedActivity::class.java)
        settle(1500)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        fun posts() = (0 until list.childCount).map(list::getChildAt)
        fun labels(post: View) = post.findViewById<ViewGroup>(R.id.feed_chips).let { group -> (0 until group.childCount).map { (group.getChildAt(it) as TextView).text.toString() } }
        val rare = posts().first { "najrzadszy" in labels(it) }
        assertEquals(listOf("najrzadszy", "rzadki"), labels(rare).take(2))
        // one switch for the sound of all films, and photos have none
        assertTrue(!rare.findViewById<View>(R.id.feed_sound).isShown)
        val button = posts().map { it.findViewById<View>(R.id.feed_sound) }.first { it.isShown }
        assertEquals("Włącz dźwięk filmów", button.contentDescription)
        assertTrue(!FeedActivity.hasSound)
        button.performClick()
        assertTrue(FeedActivity.hasSound)
        assertEquals("Wycisz filmy", button.contentDescription)
        assertEquals("the sound is not a tap on the film", null, shadowOf(screen).nextStartedActivity)
        shoot(screen, "feed_film")
        (button.parent as ViewGroup).getChildAt(0).performClick()
        assertEquals(RandomActivity::class.java.name, shadowOf(screen).nextStartedActivity.component!!.className)
        open(org.fossify.gallery.activities.MainActivity::class.java)
        settle(500)
        assertTrue("quiet again once the gallery is opened", !FeedActivity.hasSound)
    }

    @Test
    fun whatHasAHeartIsFirstAmongTheTags() {
        val liked = listOf("Samuraje/zbroja 2.png", "rynek_01.png").map(::path)
        background {
            fillGalleryCache()
            liked.forEach { Extras.setReaction(app, it, 1) }
            Extras.changeTags(app, liked + path("Ninja/dach.png") + path("Ninja/cien.png"), setOf("moj"), emptySet())
        }
        val screen = open(TagsActivity::class.java)
        settle(1500)
        assertEquals(liked.map { File(it).name }.toSet(), shownNames(screen).take(2).toSet())
        screen.findViewById<View>(R.id.tags_arrow).performClick()
        settle(300)
        repeat(3) {
            chip(screen, "moj")!!.performClick()
            settle(500)
        }
        chip(screen, "moj")!!.performClick()
        settle(500)
        assertEquals(liked.map { File(it).name }.toSet(), shownNames(screen).take(2).toSet())
        background { liked.forEach { Extras.setReaction(app, it, 0) } }
    }

    @Test
    fun theBestAreAlsoFavoritesAndHaveAFolder() {
        val (one, two) = listOf("Ninja/cien.png", "Samuraje/zbroja 1.png").map(::path)
        fun favorites() = background { app.favoritesDB.getValidFavoritePaths() }.toSet()
        fun best() = background { bestPaths(app) }.toSet()
        fun fire(path: String) = background { Extras.reactionOf(app, path) }

        // in the full screen: the fire brings the heart, and goes out with it
        val host = open(FeedActivity::class.java)
        RandomActivity.startList(host, listOf(one), 0)
        val viewer = open(RandomActivity::class.java, shadowOf(host).nextStartedActivity)
        viewer.findViewById<View>(R.id.random_fire).performClick()
        settle(600)
        shoot(viewer, "viewer_fire")
        assertEquals(setOf(one) to setOf(one), favorites() to best())
        viewer.finish()
        // one more heart, like from a selection, changes nothing
        background { Extras.rememberReaction(app, one, LIKED) }
        assertEquals(ON_FIRE, fire(one))
        background { setFire(app, listOf(one), false) }
        assertEquals("only the fire goes out", setOf(one) to emptySet<String>(), favorites() to best())
        background { setFire(app, listOf(two), false) }
        assertEquals("nothing to put out", 0, fire(two))
        background { setFire(app, listOf(one), true) }
        background { Extras.setReaction(app, one, 0) }
        assertEquals(emptySet<String>() to emptySet<String>(), favorites() to best())

        background {
            setFire(app, listOf(two), true)
            Extras.setReaction(app, one, LIKED)
            Extras.refresh(app)
        }
        assertEquals(setOf(one, two) to setOf(two), favorites() to best())
        assertEquals(listOf(two), background { Extras.visibleMedia(app, BEST) }.map { it.path })
        assertEquals("Najlepsze", app.getString(R.string.best))

        // the folder opens like the favorites and leaves the hearts alone
        val folder = open(MediaActivity::class.java, Intent(app, MediaActivity::class.java).putExtra(DIRECTORY, BEST).putExtra(SKIP_AUTHENTICATION, true))
        settle(1500)
        assertTrue(texts(folder.window.decorView).toString(), "Najlepsze" in texts(folder.window.decorView))
        val shown = (folder.findViewById<RecyclerView>(R.id.media_grid).adapter as org.fossify.gallery.adapters.MediaAdapter).media.filterIsInstance<Medium>().map { it.path }
        assertEquals(listOf(two), shown)
        shoot(folder, "best_folder")
        assertEquals(setOf(one, two), favorites())

        val tags = open(TagsActivity::class.java)
        assertEquals("the best first, then hearts", listOf("zbroja 1.png", "cien.png"), shownNames(tags).take(2))
        tags.findViewById<View>(R.id.tags_arrow).performClick()
        settle(300)
        chip(tags, "Najlepsze")!!.performClick()
        settle(300)
        assertEquals(listOf("zbroja 1.png"), shownNames(tags))
    }

    /** Photos of "moje" lie in one folder, and "pewne" looks even more like them. */
    private class LikenessEyes(private val names: Int, private val ai: (String) -> Float? = { null }) : Eyes {
        val asked = ArrayList<String>()

        override fun look(path: String): Sight {
            val random = kotlin.random.Random(path.substringAfter("/DCIM/").hashCode())
            val much = if ("pewne" in path) 4f else if ("/Moje/" in path) 1.5f else 0f
            return Sight(FloatArray(768) { random.nextFloat() - 0.5f + if (it < 60) much else 0f }, FloatArray(names))
        }

        override fun madeByAi(path: String): Float? {
            asked.add(File(path).name)
            return ai(path)
        }

        override fun close() = Unit
    }

    @Test
    fun aWrongRefusalCanBeTakenBackAndGetsOneMoreChance() {
        val mine = (1..15).map { "DCIM/Moje/m$it.png" }
        mine.forEachIndexed { i, name -> picture(name, i, 60, 60) }
        listOf("pewne", "obce 1", "obce 2").forEachIndexed { i, name -> picture(if (i == 0) "DCIM/Moje/$name.png" else "DCIM/Inne/$name.png", 30 + i, 60, 60) }
        (1..10).forEach { picture("DCIM/Inne/i$it.png", 50 + it, 60, 60) }
        background { fillGalleryCache() }
        val (sure, no1, no2) = listOf("Moje/pewne.png", "Inne/obce 1.png", "Inne/obce 2.png").map(::path)
        fun refuse(vararg paths: String) = background {
            Extras.changeTags(app, paths.toList(), setOf("moje"), emptySet())
            Extras.changeTags(app, paths.toList(), emptySet(), setOf("moje"))
        }
        background { Extras.changeTags(app, mine.map { path(it.removePrefix("DCIM/")) }, setOf("moje"), emptySet()) }
        refuse(sure, no1, no2)
        // in the menu of the tag, with how many there are
        val manager = open(TagManagerActivity::class.java)
        settle(1000)
        find(manager.window.decorView, View::class.java) { it.id == R.id.tag_menu && it.isShown }!!.performClick()
        settle(300)
        val popup = org.robolectric.shadows.ShadowPopupMenu.getLatestPopupMenu().menu
        assertTrue((0 until popup.size()).any { popup.getItem(it).title.toString() == "Odrzucone (3)" })
        val eyes = LikenessEyes(background { knownTags(app) }.size)
        fun run() = background { Agent.work(app, null, Agent.Job.ANALYZE) { eyes } }.also { assertEquals(Agent.state.error, Agent.Phase.DONE, Agent.state.phase) }
        fun sourceOn(path: String) = background { Extras.tagsOf(app, listOf(path))[path].orEmpty() }.firstOrNull { it.tag == "moje" }?.source
        fun refused() = background { Extras.index(app, listOf(sure, no1, no2)).let { keys -> val no = Extras.dao(app).refusedOn("moje"); keys.filterValues { it in no }.keys } }

        // the surest one comes first on the screen of refused photos
        background { Agent.work(app, null, Agent.Job.CHECK_TAGS) { eyes } }
        assertEquals(setOf(sure, no1, no2), refused())
        val screen = open(RefusedActivity::class.java, Intent(app, RefusedActivity::class.java).putExtra("tag", "moje"))
        settle(3000)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        assertEquals(3, list.adapter!!.itemCount)
        assertEquals("pewne.png", waitFor { list.getChildAt(0)?.contentDescription?.takeIf { it == "pewne.png" } })
        list.getChildAt(0).performClick()
        settle(300)
        shoot(screen, "refused")
        val columns = list.layoutManager as androidx.recyclerview.widget.GridLayoutManager
        assertEquals(3, columns.spanCount)
        screen.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.extras_toolbar).menu.performIdentifierAction(R.id.tag_photo_size, 0)
        settle(300)
        val sizes = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        find(sizes.window!!.decorView, android.widget.RadioButton::class.java) { it.text.startsWith("2") }!!.performClick()
        settle(500)
        assertEquals(2, columns.spanCount)
        assertEquals("Jednak pasuje (1)", screen.findViewById<TextView>(R.id.refused_fits).text.toString())
        assertEquals("Usuń z odrzuconych (1)", screen.findViewById<TextView>(R.id.extras_button).text.toString())
        screen.findViewById<View>(R.id.refused_fits).performClick()
        settle(1000)
        assertEquals(TAG_FROM_USER, sourceOn(sure))
        assertEquals(setOf(no1, no2), refused())
        list.getChildAt(0).performClick()
        settle(300)
        screen.findViewById<View>(R.id.extras_button).performClick()
        settle(1000)
        assertEquals(1, refused().size)
        assertEquals("only forgotten, not given", listOf(null, null), listOf(no1, no2).map(::sourceOn))

        // one more chance for what looks right, and none for the rest
        refuse(sure, no1, no2)
        run()
        assertEquals(TAG_FROM_AGENT to setOf(no1, no2), sourceOn(sure) to refused())
        val waiting = open(TagPhotosActivity::class.java, TagPhotosActivity.waiting(app, "moje"))
        settle(1500)
        assertTrue("Druga szansa" in texts(waiting.window.decorView))
        shoot(waiting, "second_chance")
        run()
        assertEquals("waits for an answer", TAG_FROM_AGENT, sourceOn(sure))
        background { Extras.changeTags(app, listOf(sure), emptySet(), setOf("moje")) }
        run()
        assertEquals("the second no is the last one", null to setOf(sure, no1, no2), sourceOn(sure) to refused())
    }

    @Test
    fun aSecondModelTellsWhatAnImageGeneratorMade() {
        (1..12).forEach { picture("DCIM/Inne/i$it.png", 50 + it, 60, 60) }
        File(dcim, "Inne/ruch.gif").writeText("gif")
        background { fillGalleryCache() }
        val eyes = LikenessEyes(background { knownTags(app) }.size) { if ("/Inne/" in it) 0.9f else 0.1f }
        fun run() = background { Agent.work(app, null, Agent.Job.ANALYZE) { eyes } }.also { assertEquals(Agent.state.error, Agent.Phase.DONE, Agent.state.phase) }
        fun tagged() = background { Extras.dao(app).rowsWithTag("ai generated") }.size
        run()
        assertEquals("a GIF as well", 13, tagged())
        assertTrue("ruch.gif" in eyes.asked)
        val first = eyes.asked.size
        run()
        assertEquals("each is shown to it once", first, eyes.asked.size)
        assertEquals(13, tagged())
        // banned, it is not even asked
        background { Extras.removeTag(app, "ai generated") }
        picture("DCIM/Inne/nowe.png", 99, 60, 60)
        background { fillGalleryCache() }
        run()
        assertEquals(first to 0, eyes.asked.size to tagged())

        assertEquals(0.35f, AiDetector.careful(0.97f), 0.01f)
        assertTrue(AiDetector.careful(0.5f) < 0.05f && AiDetector.careful(0.999f) > 0.9f)
        val seen = Concepts(background { knownTags(app) })
        val photo = background { knownTags(app) }.first { it.name == "realistic" }.index
        val meaning = seen.meaningOf("ai-generated")!!
        assertEquals(0.9f, meaning(mapOf(MADE_BY_AI_NUMBER to 0.9f)), 0f)
        assertEquals("a photograph is no drawing", 0f, meaning(mapOf(MADE_BY_AI_NUMBER to 0.9f, photo to 0.5f)), 0f)
    }

    @Test
    fun theFireButtonInForYou() {
        fun favorites() = background { app.favoritesDB.getValidFavoritePaths() }.toSet()
        fun best() = background { bestPaths(app) }.toSet()
        val feed = open(FeedActivity::class.java)
        settle(1000)
        val posts = feed.findViewById<RecyclerView>(R.id.extras_list)
        fun tap(id: Int) {
            posts.getChildAt(0).findViewById<View>(id).performClick()
            settle(600)
        }
        tap(R.id.feed_fire)
        assertEquals(1, best().size)
        assertEquals(best(), favorites())
        shoot(feed, "feed_fire")
        tap(R.id.feed_fire)
        assertEquals(0 to 1, best().size to favorites().size)
        tap(R.id.feed_fire)
        tap(R.id.feed_like)
        assertEquals("taking the heart puts it out", 0 to 0, best().size to favorites().size)
    }

    @Test
    fun aHeartForAStoryIsForAllItsPhotos() {
        val pages = listOf("Ninja/cien.png", "Samuraje/zbroja 1.png", "Ninja/dach.png").map(::path)
        background { Extras.saveStory(app, null, "", Extras.index(app, pages).let { index -> pages.map(index::getValue) }) }
        // one of them has had a heart before
        background { Extras.setReaction(app, pages[1], 1) }
        fun favorites() = background { app.favoritesDB.getValidFavoritePaths() }.toSet()
        val feed = open(FeedActivity::class.java)
        settle(1000)
        val posts = feed.findViewById<RecyclerView>(R.id.extras_list)
        fun story() = (0 until posts.childCount).map(posts::getChildAt).firstOrNull { (it.findViewById<RecyclerView>(R.id.feed_pages).adapter?.itemCount ?: 0) > 1 }
        waitFor { story() ?: null.also { posts.scrollBy(0, 900) } }
        story()!!.findViewById<View>(R.id.feed_like).performClick()
        settle(800)
        assertEquals("all of them, not only the one on the screen", pages.toSet(), favorites())
        background { Extras.refresh(app) }
        assertEquals("the copy of the first one stays out", pages.toSet(), favorites())

        // together in the favorites, whatever the usual order is
        val media = background { ArrayList(Extras.visibleMedia(app, FAVORITES).sortedBy { it.name }) }
        background { Folders.arrange(app, FAVORITES, media) }
        assertEquals(pages, media.map { it.path })

        story()!!.findViewById<View>(R.id.feed_like).performClick()
        settle(800)
        assertTrue(favorites().isEmpty())
        background {
            Extras.refresh(app)
            assertTrue(Extras.dao(app).allReactions().isEmpty())
        }
    }

    @Test
    fun feedShowsPhotosStoriesAndRemembersHearts() {
        makeStoryAndTags()
        val screen = open(FeedActivity::class.java)
        val list = screen.findViewById<RecyclerView>(R.id.extras_list)
        settle(1500)
        assertEquals("4 single photos, the copy and the story", 6, list.adapter!!.itemCount)
        shoot(screen, "feed")
        val bar = screen.findViewById<View>(R.id.extras_toolbar)
        fun barColor() = Bitmap.createBitmap(bar.width, bar.height, Bitmap.Config.ARGB_8888).also { (bar.parent as View).draw(Canvas(it)) }.getPixel(bar.width / 2, 5)
        val colorBefore = barColor()
        list.scrollBy(0, 900)
        settle(800)
        shoot(screen, "feed_scrolled")
        assertEquals(colorBefore, barColor())
        assertTrue("the bar is not dark", Color.luminance(colorBefore) < .05f)
        list.scrollBy(0, -900)
        settle(300)
        // the order is random: a story gets as many hearts as it has photos
        val photos = find(list, RecyclerView::class.java) { it.id == R.id.feed_pages }!!.adapter!!.itemCount
        find(list, View::class.java) { it.id == R.id.feed_like }!!.performClick()
        settle(800)
        assertEquals(photos, background { Extras.dao(app).allReactions().size })
        assertEquals(photos, background { app.mediaDB.getFavorites().size })
        find(list, View::class.java) { it.id == R.id.feed_less }!!.performClick()
        settle()
        assertEquals(5, list.adapter!!.itemCount)
        assertEquals(0, background { app.mediaDB.getFavorites().size })
    }

    @Test
    fun tagsAndHeartsFollowAMovedFileAndSurviveTheTripToAnotherPhone() = background {
        val old = path("Samuraje/zbroja 1.png")
        Extras.changeTags(app, listOf(old), setOf("samurai"), emptySet())
        app.updateFavorite(old, true)
        val moved = path("Ninja/moved.png")
        File(old).renameTo(File(moved))
        app.mediaDB.deleteMediumPath(old)
        app.favoritesDB.deleteFavoritePath(old)
        fillGalleryCache()
        Extras.refresh(app)
        assertEquals(listOf("samurai"), Extras.tagsOf(app, listOf(moved))[moved]!!.map { it.tag })
        assertTrue(app.mediaDB.getFavorites().any { it.path == moved })

        val key = Extras.dao(app).keyFor(moved)!!.ckey
        Extras.saveStory(app, null, "Zażółć \"gęślą\"", listOf(key, Extras.index(app, listOf(path("rynek_01.png"))).values.first()))
        val json = Extras.exportJson(app)
        ExtrasDatabase.get(app).clearAllTables()
        val result = Extras.importJson(app, json)
        assertEquals(1, result.stories)
        assertEquals("Zażółć \"gęślą\"", Extras.dao(app).allStories().single().name)
        assertEquals(1, Extras.dao(app).allTags().size)
        assertEquals(json, Extras.exportJson(app))
        assertTrue(runCatching { Extras.importJson(app, "{}") }.isFailure)
        assertEquals(1, Extras.dao(app).allStories().size)
    }

    @Test
    fun editedPhotoKeepsItsTags() = background {
        val file = path("rynek_01.png")
        Extras.changeTags(app, listOf(file), setOf("city"), emptySet())
        picture("DCIM/rynek_01.png", 88, 400, 400)
        File(file).setLastModified(1_800_000_000_000)
        assertEquals(listOf("city"), Extras.tagsOf(app, listOf(file))[file]!!.map { it.tag })
    }
}

/** The GIF library has native code, which does not exist on a computer. */
@org.robolectric.annotation.Implements(className = "pl.droidsonroids.gif.GifInfoHandle", isInAndroidSdk = false)
class NoGifLibrary {
    companion object {
        @JvmStatic
        @org.robolectric.annotation.Implementation
        fun __staticInitializer__() = Unit
    }
}
