package org.fossify.gallery.extras

import org.fossify.gallery.models.Directory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.random.Random

class LogicTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val root = "/storage/emulated/0"

    private fun dir(path: String, count: Int = 1) = Directory(null, path, "$path/a.jpg", path.substringAfterLast('/'), count, 0, 0, 0, 1, 1, "")

    private fun level(prefix: String, vararg dirs: Directory) = FolderTree.level(dirs.toList(), prefix, listOf(root)) { path, members ->
        dir(path, members.sumOf { it.mediaCnt })
    }

    @Test
    fun folderInDcimIsShownInsideDcim() {
        val dcim = dir("$root/DCIM", 5)
        val ninja = dir("$root/DCIM/Ninja", 3)
        val top = level("", dcim, ninja, dir("$root/Download", 2))
        assertEquals(listOf("$root/DCIM", "$root/Download"), top.map { it.path })
        assertEquals(8, top[0].subfoldersMediaCount)
        assertEquals(2, top[0].subfoldersCount)
        assertTrue(top[0].containsMediaFilesDirectly)
        assertEquals(listOf("$root/DCIM", "$root/DCIM/Ninja"), level("$root/DCIM", dcim, ninja).map { it.path })
    }

    @Test
    fun parentWithoutPhotosGetsATileAndLongEmptyPathsAreSkipped() {
        val top = level("", dir("$root/Pictures/A"), dir("$root/Pictures/B/C/D"), dir("$root/Android/media/com.app/Media/Images"))
        assertEquals(listOf("$root/Pictures", "$root/Android/media/com.app/Media/Images"), top.map { it.path })
        assertEquals(false, top[0].containsMediaFilesDirectly)
        assertEquals(listOf("$root/Pictures/A", "$root/Pictures/B/C/D"), level("$root/Pictures", dir("$root/Pictures/A"), dir("$root/Pictures/B/C/D")).map { it.path })
    }

    @Test
    fun pathAboveAFolder() {
        assertEquals(listOf("DCIM" to "$root/DCIM", "Anime" to "$root/DCIM/Anime"), ancestorsOf("$root/DCIM/Anime/Ninja", listOf(root, "")))
        assertEquals(emptyList<Pair<String, String>>(), ancestorsOf("$root/DCIM", listOf(root)))
        assertTrue(FolderTree.isAbove("$root/DCIM", "$root/DCIM/Anime"))
        assertTrue(!FolderTree.isAbove("$root/DCIM/Anime", "$root/DCIM"))
        assertTrue(!FolderTree.isAbove("$root/DCIM", ""))
    }

    @Test
    fun typeOfAFolderReachesFoldersInside() {
        val types = mapOf("/s/komiksy" to Folders.COMIC_SET, "/s/komiksy/szkice" to Folders.PHOTOS)
        assertEquals(Folders.COMIC, Folders.kindOf("/s/Komiksy/akcja/akcja1", types))
        assertEquals(Folders.COMIC_SET, Folders.kindOf("/s/komiksy", types))
        assertEquals(Folders.PHOTOS, Folders.kindOf("/s/komiksy/szkice/a", types))
        assertEquals(Folders.AUTO, Folders.kindOf("/s/komiksy2", types))
    }

    @Test
    fun theCloserFolderDecidesWhatIsBanned() {
        val wanted = mapOf("/a/b" to listOf("male"))
        val bans = mapOf("/a" to listOf("male", "gif"), "/a/b/c" to listOf("elf"))
        assertEquals(setOf("male", "gif"), Folders.bannedIn("/A/x", wanted, bans))
        assertEquals(setOf("gif"), Folders.bannedIn("/a/b", wanted, bans))
        assertEquals(setOf("gif", "elf"), Folders.bannedIn("/a/b/c", wanted, bans))
        assertTrue(Folders.bannedIn("/q", wanted, bans).isEmpty())
    }

    @Test
    fun nextComicName() {
        assertEquals("akcja3", Folders.nextName("akcja", listOf("akcja1", "akcja2")))
        assertEquals("akcja11", Folders.nextName("akcja", listOf("akcja10", "akcja2", "inne")))
        assertEquals("horror1", Folders.nextName("horror", emptyList()))
    }

    @Test
    fun storyPhotosAreShownTogetherInOrder() {
        val groups = listOf(listOf("d", "b", "gone"), listOf("b", "e"), listOf("c", "gone2"))
        assertEquals(listOf("a", "d", "b", "c", "e"), Folders.gather(listOf("a", "b", "c", "d", "e"), groups))
        assertEquals(mapOf("d" to 0, "b" to 0), Folders.claim(listOf("a", "b", "c", "d", "e"), groups))
    }

    @Test
    fun aStoryShowsEveryPhotoOnce() {
        val story = Folders.StoryGroup("1", "", listOf(listOf("/x/1", "/y/1"), listOf("/y/2"), listOf("/y/3", "/z/3")))
        assertEquals(listOf("/y/1", "/y/2", "/y/3"), story.within(setOf("/x/1", "/y/1", "/y/2", "/y/3", "/z/3")))
        assertEquals(listOf("/x/1"), story.within(setOf("/x/1")))
        assertEquals(setOf("/x/1", "/z/3"), Folders.spareCopies(setOf("/x/1", "/y/1", "/y/2", "/y/3", "/z/3", "/q"), listOf(story)))
    }

    private fun page(i: Int, look: Int, time: Long, random: kotlin.random.Random, name: String = "$i-${random.nextInt(100000, 999999)}x", much: Float = 0.45f): StoryPage {
        val x = FloatArray(768) { random.nextFloat() - 0.5f + if (it in look * 60 until look * 60 + 60) much else 0f }.also(::normalize)
        val guesses = (0..7).associate { look * 10 + it to 0.4f + random.nextFloat() / 2 }.filterKeys { random.nextFloat() < 0.8f } + (900 + random.nextInt(50) to 0.5f)
        return StoryPage("$i", "/d/$name.jpg", time, i, x, guesses, emptySet(), if (look % 2 == 0) 1.41f else 1.5f + random.nextFloat())
    }

    @Test
    fun theLineForATagFollowsTheAnswers() {
        assertEquals(PlotTags.ENOUGH, PlotTags.enoughFor(emptyList(), emptyList()), 0f)
        val stricter = PlotTags.enoughFor(emptyList(), listOf(1.2f, 1.6f, 2f))
        val looser = PlotTags.enoughFor(listOf(1f, 1.1f, 1.2f, 1.4f), emptyList())
        println("LINES $looser $stricter")
        assertTrue(stricter > 1.3f && looser < 0.95f)
        val between = PlotTags.enoughFor(listOf(2.5f, 2.6f, 3f, 2.8f), listOf(1.1f, 1.3f, 1.5f, 1.2f))
        assertTrue("$between", between > 1.3f && between < 2.5f)
        listOf("I'm sorry, but I can't help with that.", "I can\u2019t assist with this request.", "I cannot provide a summary of these pages.", "**Sorry**, no.").forEach { assertTrue(it, PlotTags.isRefusal(it)) }
        listOf("A young man cannot help his sister and says he is sorry.", "I cannot tell their names, but a knight fights a dragon.", "The story follows an assistant.").forEach { assertTrue(it, !PlotTags.isRefusal(it)) }
        assertEquals("Mutant Exodus", ComicNames.clean("The cover has no printed title. Based on the story, here is one that fits:\n\n**Mutant Exodus**"))
        assertEquals("Hulk - The Last Stand", ComicNames.clean("\"Hulk: The Last Stand\"."))
        assertEquals("Who Is It", ComicNames.clean("Title: Who/Is It?"))
        listOf("I'm sorry, but I can't help with that.", "...", "").forEach { assertEquals(null, ComicNames.clean(it)) }
        assertEquals("no tag twice", PlotTags.LIBRARY.size, PlotTags.LIBRARY.toSet().size)
    }

    @Test
    fun storiesGrowByWhatFitsThem() {
        val random = kotlin.random.Random(7)
        // two stories of three, then long after: two more pages of the first one, one of the second, and loose photos
        val looks = listOf(0, 0, 0, 1, 1, 1) + List(200) { 4 + it % 8 } + listOf(0, 0, 1, 2, 3)
        val pages = looks.mapIndexed { i, look -> page(i, look, i * 20_000L, random, much = 0.8f) }
        val stories = listOf(pages.subList(0, 3), pages.subList(3, 6))
        val usual = StoryFinder.learn(emptyList(), emptyList())
        val chanceOf = { a: StoryPage, b: StoryPage -> StoryFinder.chance(usual, StoryFinder.anyTime(StoryFinder.clues(a, b) { 5f })) }
        val late = pages.takeLast(5)
        val groups = listOf(late.take(2)) + late.drop(2).map { listOf(it) }
        fun found(isRefused: (Int, StoryPage) -> Boolean) = StoryFinder.extend(groups, stories, isRefused, chanceOf).mapValues { (_, list) -> list.map { it.rank } }
        println("GROW " + groups.map { g -> stories.map { s -> g.flatMap { a -> s.map { b -> chanceOf(a, b) } }.let { (it.average() + it.max()) / 2 } } })
        assertEquals(mapOf(0 to listOf(206, 207), 1 to listOf(208)), found { _, _ -> false })
        assertEquals("a no to one page is a no to its group there", mapOf(1 to listOf(208)), found { story, page -> story == 0 && page.rank == 207 })

        // pages saved from the last to the first: the new ones, saved later, come before
        val story = listOf(pages[2], pages[1], pages[0])
        assertEquals(listOf(207, 206, 2, 1, 0), StoryFinder.insert(story, late.take(2), true).map { it.rank })
        val own = listOf(pages[1], pages[2], pages[0])
        assertEquals("the owner's own order stays", listOf(1, 2, 0, 207, 206), StoryFinder.insert(own, late.take(2), true).map { it.rank })
    }

    @Test
    fun photosWithOnePlotAreGrouped() {
        val random = kotlin.random.Random(5)
        // 0..4 one story, 5..9 loose photos, 10..12 another one
        val pages = (0 until 13).map { i -> page(i, if (i < 5) 0 else if (i < 10) 2 + i - 5 else 1, i * 20_000L, random) }
        val usual = StoryFinder.learn(emptyList(), emptyList())
        val clues = { a: StoryPage, b: StoryPage -> StoryFinder.clues(a, b) { 5f } }
        val found = StoryFinder.group(pages) { a, b -> StoryFinder.chance(usual, clues(a, b)) }
        assertEquals(listOf((0..4).toList(), (10..12).toList()), found.map { story -> story.map { it.rank } })
        // photos of someone who puts everything of one look apart
        val strict = StoryFinder.learn(emptyList(), pages.take(5).zipWithNext { a, b -> clues(a, b) } + pages.drop(10).zipWithNext { a, b -> clues(a, b) })
        assertTrue(StoryFinder.chance(strict, clues(pages[0], pages[1])) < StoryFinder.chance(usual, clues(pages[0], pages[1])))
        // and of someone whose stories do not look alike, only their order tells
        val loose = StoryFinder.learn(listOf((5..8).map { clues(pages[it], pages[it + 1]) }), emptyList())
        assertTrue(StoryFinder.chance(loose, clues(pages[6], pages[7])) > StoryFinder.chance(usual, clues(pages[6], pages[7])))

        assertTrue("the last page is saved first, unless shown otherwise", StoryFinder.isNewestFirst(emptyList()) && StoryFinder.isNewestFirst(listOf(listOf(3, 2, 1))))
        assertTrue(!StoryFinder.isNewestFirst(listOf(listOf(1, 2, 3), listOf(2, 1))))
        assertEquals(listOf(2, 1, 0), StoryFinder.arrange(pages.take(3), true).map { it.rank })
        val numbered = listOf(2, 0, 1).map { page(it, 0, it * 1000L, random, "art_551_p$it") }
        assertEquals("numbers in the names decide", listOf(0, 1, 2), StoryFinder.arrange(numbered, true).map { it.rank })
    }

    @Test
    fun aLotOfPhotosAreGroupedInReasonableTime() {
        val random = kotlin.random.Random(9)
        val pages = (0 until 1200).map { page(it, it / 6 % 12, it * 20_000L, random) }
        val usual = StoryFinder.learn(emptyList(), emptyList())
        val started = System.nanoTime()
        val found = StoryFinder.group(pages) { a, b -> StoryFinder.chance(usual, StoryFinder.clues(a, b) { 5f }) }
        val seconds = (System.nanoTime() - started) / 1e9
        java.io.File("/tmp/stories.txt").writeText("$seconds s, ${found.size} groups of ${found.groupingBy { it.size }.eachCount()}\n")
        assertTrue("$seconds", seconds < 60)
    }

    @Test
    fun pagesAreMovedAndNumbered() {
        val pages = listOf(file("b.JPG", byteArrayOf(1), 5), file("a.png", byteArrayOf(2), 5))
        val folder = File(temp.root, "set/akcja1")
        assertEquals(2, moveAsPages(pages, folder).size)
        assertEquals(setOf("1.jpg", "2.png"), folder.list()!!.toSet())
        assertEquals(1, File(folder, "1.jpg").readBytes()[0].toInt())
        assertTrue(pages.none { it.exists() })
    }

    @Test
    fun similarNamesAreNotMixedUp() {
        val top = level("", dir("$root/DCIM"), dir("$root/DCIM2"), dir("$root/DCIM 3/x"))
        assertEquals(3, top.size)
        assertEquals(1, level("$root/DCIM", dir("$root/DCIM"), dir("$root/DCIM2")).size)
    }

    @Test
    fun specialFoldersOnlyOnTheMainScreen() {
        assertEquals(listOf("favorites", "$root/DCIM"), level("", dir("favorites"), dir("$root/DCIM")).map { it.path })
        assertEquals(1, level("$root/DCIM", dir("favorites"), dir("$root/DCIM")).size)
    }

    @Test
    fun orderOfOneLevelDoesNotEraseAnother() {
        val main = FolderTree.mergeOrder(emptyList(), listOf("b", "a"))
        val both = FolderTree.mergeOrder(main, listOf("a/2", "a/1"))
        assertEquals(listOf("b", "a"), both.filter { !it.contains('/') })
        val again = FolderTree.mergeOrder(both, listOf("a", "b"))
        assertEquals(listOf("a/2", "a/1"), again.filter { it.contains('/') })
        assertEquals(listOf("a", "b"), again.filter { !it.contains('/') })
    }

    private fun story(id: String, vararg paths: String) = ResolvedStory(Story(id, "Story $id", 0), paths.toList(), paths.toList())

    @Test
    fun storyIsDrawnWholeAndItsPhotosNotAlone() {
        val units = buildUnits(listOf("1", "2", "3", "4"), listOf(story("s", "3", "1", "outside"), story("other", "elsewhere")))
        assertEquals(listOf(listOf("3", "1", "outside"), listOf("2"), listOf("4")), units.map { it.paths })
    }

    @Test
    fun nothingRepeatsBeforeEverythingWasShown() {
        repeat(200) { seed ->
            val bag = RandomBag(List(6) { PlayUnit("$it", null, listOf("$it")) }, Random(seed))
            val drawn = List(18) { bag.next()!!.id }
            drawn.chunked(6).forEach { assertEquals(6, it.toSet().size) }
            drawn.zipWithNext().forEach { (a, b) -> assertNotEquals(a, b) }
        }
        assertNull(RandomBag(emptyList()).next())
        val single = RandomBag(listOf(PlayUnit("x", null, listOf("x"))))
        assertEquals(listOf("x", "x"), List(2) { single.next()!!.id })
    }

    @Test
    fun feedPrefersLikedTopicsButShowsEverythingOnceAndHidesDisliked() {
        val items = List(60) { i ->
            val tag = if (i % 2 == 0) "sword" else "food"
            FeedItem(PlayUnit("$i", null, listOf("$i")), "f${i % 5}", setOf(tag), liked = i % 2 == 0 && i < 16, disliked = i == 59)
        }
        var early = 0
        repeat(40) { seed ->
            val engine = FeedEngine(items, 0, Random(seed))
            val order = generateSequence { engine.next() }.toList()
            assertEquals(59, order.map { it.unit.id }.toSet().size)
            assertTrue(order.none { it.disliked })
            early += order.take(15).count { "sword" in it.tags }
        }
        val share = early / (40 * 15.0)
        assertTrue("share $share", share > 0.6 && share < 0.95)
    }

    @Test
    fun tagRules() {
        assertEquals("red hood", cleanTag("  Red   Hood, "))
        val tags = setOf("ninja", "sword")
        assertTrue(matchesTags(tags, setOf("sword"), setOf("samurai")))
        assertTrue(!matchesTags(tags, setOf("sword", "hood"), emptySet()))
        assertTrue(!matchesTags(tags, setOf("sword"), setOf("ninja")))
    }

    private fun file(name: String, bytes: ByteArray, time: Long) = File(temp.root, name).apply { writeBytes(bytes); setLastModified(time) }

    @Test
    fun onlyIdenticalFilesAreDuplicatesAndTheOldestIsFirst() {
        val big = Random(1).nextBytes(300_000)
        val middleDiffers = big.clone().also { it[150_000] = (it[150_000] + 1).toByte() }
        val new = file("new.jpg", big, 2_000_000)
        val old = file("old.jpg", big, 1_000_000)
        val other = file("other.jpg", middleDiffers, 1_000)
        val empty = List(2) { file("empty$it.jpg", ByteArray(0), 0) }
        // same beginning, end and size, so the short key alone would be fooled
        assertEquals(contentKey(old), contentKey(other))
        val groups = findDuplicates((listOf(new, old, other) + empty).map { it.path })
        assertEquals(listOf(listOf(old, new)), groups)
    }

    @Test
    fun keyFollowsTheFile() {
        val bytes = Random(2).nextBytes(90_000)
        val file = file("a.jpg", bytes, 1000)
        val key = contentKey(file)
        val moved = File(temp.root, "b.jpg")
        file.renameTo(moved)
        assertEquals(key, contentKey(moved))
        assertNull(contentKey(file))
    }

    @Test
    fun workInLanesComesBackInOrder() {
        val random = kotlin.random.Random(3)
        val waits = List(40) { random.nextLong(1, 8) }
        fun run(lanes: Int) = ArrayList<Int>().also { all -> inLanes(lanes, waits.indices.toList(), work = { Thread.sleep(waits[it]); it * 2 }) { all.add(it) } }
        assertEquals(run(1), run(5))
        assertEquals(waits.indices.map { it * 3 }, spread(waits.indices.toList()) { it * 3 })
        // stopped: what has been started comes back, nothing new begins
        var isStopped = false
        val some = ArrayList<Int>()
        inLanes(3, waits.indices.toList(), { isStopped }, { it }) {
            some.add(it)
            if (it == 5) isStopped = true
        }
        assertEquals(some.indices.toList(), some)
        assertTrue(some.size in 6..12)
        val error = try {
            inLanes(3, listOf(1, 2, 3, 4), work = { if (it == 3) throw OutOfMemoryError("full") else it }) { }
            null
        } catch (e: OutOfMemoryError) {
            e.message
        }
        assertEquals("the same error as without lanes", "full", error)

        // tags learned at the same time are learned the same
        fun lessons(seed: Int) = kotlin.random.Random(seed).let { r -> List(120) { i -> Example(FloatArray(768) { r.nextFloat() - 0.5f + if (i < 30 && it < 40) 0.8f else 0f }.also(::normalize), 0f, i < 30) } }
        val alone = (1..6).map { learnTag(lessons(it), false).threshold }
        assertEquals(alone, spread((1..6).toList()) { learnTag(lessons(it), false).threshold })
        val a = FloatArray(771) { random.nextFloat() }
        val b = FloatArray(771) { random.nextFloat() }
        assertEquals(a.indices.sumOf { a[it].toDouble() * b[it] }, dot(a, b).toDouble(), 1e-3)
    }

    @Test
    fun learningIsQuickAndFindsTheFeature() {
        val random = kotlin.random.Random(5)
        fun photo(isYes: Boolean) = unpackFeatures(packFeatures(FloatArray(768) { random.nextFloat() - 0.5f + if (isYes && it < 40) 0.8f else 0f }))
        val examples = List(30) { Example(photo(true), 0f, true) } + List(300) { Example(photo(false), 0f, false) } +
            List(300) { Example(photo(it < 60), 0f, false, 0.3f) }
        val started = System.nanoTime()
        val rule = learnTag(examples, false)
        println("LEARNED in ${(System.nanoTime() - started) / 1_000_000} ms")
        val found = (1..200).count { rule.score(photo(true), 0f) > rule.threshold }
        val mistaken = (1..200).count { rule.score(photo(false), 0f) > rule.threshold }
        assertTrue("found $found, mistaken $mistaken", found > 100 && mistaken < 4)
    }

    @Test
    fun knownTagKeepsTheOpinionOfTheModel() {
        val nothing = FloatArray(0)
        assertTrue(TagRule.known().score(nothing, logit(0.5f)) > 0)
        assertTrue(TagRule.known().score(nothing, logit(0.2f)) < 0)
    }

    @Test
    fun foldersAreToldApartAndStrangersAreNot() {
        val random = kotlin.random.Random(7)
        // all folders share a strong common style, each differs in a few features only
        fun photo(kind: Int) = unpackFeatures(packFeatures(FloatArray(768) {
            random.nextFloat() - 0.5f + (if (it < 200) 1f else 0f) + if (kind >= 0 && it in 300 + kind * 30 until 330 + kind * 30) 0.8f else 0f
        }))
        val sizes = listOf(40, 25, 8, 12)
        val raw = sizes.flatMapIndexed { kind, count -> List(count) { photo(kind) to kind } }
        val mean = FloatArray(768) { i -> raw.map { it.first[i] }.average().toFloat() }
        fun centered(x: FloatArray) = FloatArray(768) { x[it] - mean[it] }.also(::normalize)
        val none = FloatArray(4)
        val started = System.nanoTime()
        val judge = FolderJudge(raw.map { (x, kind) -> FolderLesson(centered(x), kind, none) }, 4)
        println("FOLDERS in ${(System.nanoTime() - started) / 1_000_000} ms, ${judge.right}/${judge.checked}")
        fun answer(kind: Int, fit: FloatArray = none): Int? {
            val lesson = FolderLesson(centered(photo(kind)), 0, fit)
            val p = judge.judge(lesson.x, fit)
            val best = p.indices.maxBy { p[it] }
            return best.takeIf { judge.isSure(p, best, listOf(lesson)) }
        }
        val answers = (0..3).map { kind -> (1..50).map { answer(kind) } }
        answers.forEachIndexed { kind, list ->
            assertTrue("$kind: $list", list.count { it == kind } > 40 && list.count { it != null && it != kind } < 3)
        }
        assertTrue("strangers stay out", (1..50).count { answer(-1) == null } > 40)
        assertTrue("the tag of a folder decides where the picture alone does not", (1..50).count { answer(-1, floatArrayOf(0f, 0f, 1f, 0f)) == 2 } > 40)
    }

    @Test
    fun aFilmShowsWhatHalfOfItsFramesShow() {
        fun frame(a: Float, b: Float) = Sight(floatArrayOf(a), floatArrayOf(a, b))
        val film = together(listOf(frame(0.9f, 0.9f), frame(0.9f, 0f), frame(0f, 0f), frame(0f, 0f)))
        assertEquals(0.9f, film.scores[0], 0.001f)
        assertEquals("seen only for a moment", 0.45f, film.scores[1], 0.001f)
        assertEquals(0.45f, film.features[0], 0.001f)
    }

    @Test
    fun ownWordsAreUnderstoodThroughWhatTheModelKnows() {
        val vocabulary = File("src/main/assets/agent/tags.tsv").readLines().mapIndexed { i, line -> line.split('\t').let { KnownTag(i, it[0], it[1] == "4", it[2].toInt(), it[3] == "1") } }
        val byName = vocabulary.associate { it.name to it.index }
        val concepts = Concepts(vocabulary)
        fun given(vararg seen: Pair<String, Float>) = seen.associate { byName.getValue(it.first) to it.second }
            .let { photo -> concepts.names.filter { concepts.meaningOf(it)!!(photo) > 0.35f }.toSet() }
        assertEquals(setOf("male", "human", "human male"), given("1boy" to 0.9f, "solo" to 0.9f, "samurai" to 0.8f))
        assertEquals(setOf("female", "half human", "half human female"), given("1girl" to 0.9f, "solo" to 0.9f, "wolf ears" to 0.9f))
        assertEquals("a costume", setOf("female", "human", "human female"), given("1girl" to 0.9f, "solo" to 0.9f, "rabbit ears" to 0.9f, "fake animal ears" to 0.9f))
        assertEquals("a knight against a monster", setOf("male", "human", "human male", "monster"), given("1boy" to 0.9f, "monster" to 0.9f, "sword" to 0.9f))
        assertEquals(setOf("goblin", "monster", "male"), given("1boy" to 0.8f, "solo" to 0.9f, "goblin" to 0.9f))
        assertEquals(setOf("centaur", "half human", "half human male", "male"), given("1boy" to 0.9f, "solo" to 0.9f, "centaur" to 0.9f))
        assertEquals(setOf("league of legends"), given("jinx (league of legends)" to 0.8f))
        assertEquals("a saved child", setOf("child", "male", "human", "human male"), given("1boy" to 0.9f, "child" to 0.7f))
        assertEquals(0.9f, concepts.meaningOf("woman")!!(mapOf(byName.getValue("1girl") to 0.9f)), 0f)
        assertEquals(0.9f, concepts.meaningOf("half-human")!!(mapOf(byName.getValue("centaur") to 0.9f)), 0f)
        assertEquals(null, concepts.meaningOf("moi ninja"))
    }

    @Test
    fun thereIsOneMainCharacterUnderAllItsNames() {
        val recipes = listOf(RecipePart("moja ahri", "ahri (league of legends)", PART_NEEDED), RecipePart("moja ahri", "hat", PART_NEEDED), RecipePart("jinx", "hat", PART_NEEDED))
        val library = listOf(LibraryTag("ahri (league of legends)", 9, true), LibraryTag("star guardian ahri", 9, true), LibraryTag("jinx", 9, true), LibraryTag("hat", 9, false))
        val kin = Kin(Characters(library, recipes, emptySet(), emptySet(), emptySet()), recipes)
        fun main(isCrowd: Boolean, vararg sure: Pair<String, Float>) = mainCharacters(sure.toMap(), isCrowd, kin::isSame)
        assertTrue(kin.isSame("moja ahri", "ahri (league of legends)") && kin.isSame("ahri (league of legends)", "star guardian ahri"))
        assertTrue("a hat is not a person", !kin.isSame("moja ahri", "jinx"))
        assertEquals(setOf("jinx"), main(false, "jinx" to 0.9f, "moja ahri" to 0.85f))
        assertEquals(setOf("jinx", "moja ahri"), main(true, "jinx" to 0.9f, "moja ahri" to 0.85f))
        assertEquals("somebody behind", setOf("jinx"), main(true, "jinx" to 0.9f, "moja ahri" to 0.6f))
        assertEquals(setOf("moja ahri", "ahri (league of legends)", "star guardian ahri"), main(false, "moja ahri" to 0.9f, "jinx" to 0.8f, "star guardian ahri" to 0.4f, "ahri (league of legends)" to 0.5f))
        assertEquals(emptySet<String>(), main(false))
    }

    @Test
    fun looksAloneDoNotMakeACharacter() {
        val vocabulary = File("src/main/assets/agent/tags.tsv").readLines().mapIndexed { i, line -> line.split('\t').let { KnownTag(i, it[0], it[1] == "4", it[2].toInt(), it[3] == "1") } }
        val number = vocabulary.associate { it.name to it.index }
        val ahri = "ahri (league of legends)"
        val concepts = Concepts(vocabulary, listOf(
            RecipePart(ahri, "fox ears", PART_NEEDED), RecipePart("moja ahri", ahri, PART_NEEDED), RecipePart("moja ahri", "sword", PART_NEEDED), RecipePart("moja", "fox ears", PART_NEEDED)
        ))
        fun sure(tag: String, vararg seen: Pair<String, Float>) = concepts.meaningOf(tag)!!(seen.associate { number.getValue(it.first) to it.second })
        assertEquals(0f, sure(ahri, "fox ears" to 0.9f), 0.001f)
        assertEquals(0.8f, sure(ahri, ahri to 0.8f), 0.001f)
        assertEquals(0.7f, sure("moja ahri", ahri to 0.8f, "sword" to 0.7f), 0.001f)
        assertEquals(listOf(true, true, false), listOf(ahri, "moja ahri", "moja").map(concepts::knowsCharacter))
        fun crowd(vararg seen: Pair<String, Float>) = concepts.crowd(seen.associate { number.getValue(it.first) to it.second }) >= 0.5f
        assertEquals(listOf(true, true, false, false), listOf(crowd("2girls" to 0.9f), crowd("1girl" to 0.9f, "1boy" to 0.8f), crowd("1girl" to 0.9f), crowd("1girl" to 0.9f, "1boy" to 0.8f, "solo" to 0.9f)))
    }

    @Test
    fun aTagCanBeMadeOfOthers() {
        val vocabulary = File("src/main/assets/agent/tags.tsv").readLines().mapIndexed { i, line -> line.split('\t').let { KnownTag(i, it[0], it[1] == "4", it[2].toInt(), it[3] == "1") } }
        val number = vocabulary.associate { it.name to it.index }
        val concepts = Concepts(vocabulary, listOf(
            RecipePart("ronin", "samurai", PART_NEEDED), RecipePart("ronin", "katana", PART_NEEDED), RecipePart("ronin", "japanese armor", PART_BANNED),
            RecipePart("old ronin", "ronin", PART_NEEDED), RecipePart("old ronin", "old man", PART_NEEDED),
            RecipePart("samurai", "japanese armor", PART_NEEDED), RecipePart("samurai", "katana", PART_NEEDED),
            RecipePart("a", "b", PART_NEEDED), RecipePart("b", "a", PART_NEEDED), RecipePart("mine", "moj tag", PART_NEEDED),
            RecipePart("fighter", "armor", PART_NEEDED), RecipePart("fighter", "sword", PART_EITHER), RecipePart("fighter", "polearm", PART_EITHER),
            RecipePart("beast", "wolf", PART_EITHER), RecipePart("beast", "lion", PART_EITHER)
        ))
        fun sure(tag: String, vararg seen: Pair<String, Float>) = concepts.meaningOf(tag)!!(seen.associate { number.getValue(it.first) to it.second })
        assertEquals("the weakest part decides", 0.6f, sure("ronin", "samurai" to 0.9f, "katana" to 0.6f), 0.001f)
        assertEquals(0f, sure("ronin", "samurai" to 0.9f), 0.001f)
        assertEquals("a forbidden part", 0.1f, sure("ronin", "samurai" to 0.9f, "katana" to 0.9f, "japanese armor" to 0.9f), 0.001f)
        assertEquals("made of a made one", 0.7f, sure("old ronin", "samurai" to 0.9f, "katana" to 0.8f, "old man" to 0.7f), 0.001f)
        assertEquals("known without its parts", 0.9f, sure("samurai", "samurai" to 0.9f), 0.001f)
        assertEquals("or by its parts alone", 0.7f, sure("samurai", "japanese armor" to 0.7f, "katana" to 0.8f), 0.001f)
        assertEquals("one of the weapons is enough", 0.8f, sure("fighter", "armor" to 0.9f, "polearm" to 0.8f), 0.001f)
        assertEquals("but there must be one", 0f, sure("fighter", "armor" to 0.9f), 0.001f)
        assertEquals("and the rest as well", 0f, sure("fighter", "sword" to 0.9f), 0.001f)
        assertEquals("only alternatives", 0.7f, sure("beast", "lion" to 0.7f), 0.001f)
        assertEquals("two made of each other do not loop", 0f, sure("a"), 0.001f)
        val byHand = concepts.withOwnTags(mapOf(number.getValue("samurai") to 0.9f), setOf("katana", "moj tag"), emptySet())
        assertEquals("tagged by hand counts as seen", 0.9f, concepts.meaningOf("ronin")!!(byHand), 0.001f)
        assertEquals("also a word the model does not know", 1f, concepts.meaningOf("mine")!!(byHand), 0.001f)
        val refused = concepts.withOwnTags(mapOf(number.getValue("samurai") to 0.9f, number.getValue("katana") to 0.9f), emptySet(), setOf("katana"))
        assertEquals("taken off by hand is not there", 0f, concepts.meaningOf("ronin")!!(refused), 0.001f)
    }

    @Test
    fun mixedChaptersAreReadOneAfterAnother() {
        val folder = java.nio.file.Files.createTempDirectory("komiks").toFile()
        fun make(vararg names: String, time: Long) = names.forEachIndexed { i, name -> File(folder, name).also { it.writeText("x"); it.setLastModified(1_700_000_000_000 + (time + i) * 1000) } }
        fun read(order: Int = ComicOrder.AUTO) = ComicOrder.sort(folder.listFiles()!!.toList().shuffled(), order) { it }.map { it.name }
        fun clear() = folder.listFiles()!!.forEach { it.delete() }

        val first = (1..11).map { "$it.jpg" }.toTypedArray()
        val second = (1..12).map { "$it (1).jpg" }.toTypedArray()
        make(*first, time = 0)
        make(*second, time = 100)
        assertEquals(first.toList() + second, read())
        assertEquals("1 (1).jpg", read(ComicOrder.NAMES).first { it.startsWith("1") })
        assertEquals((first.toList() + second).reversed(), read(ComicOrder.NEWEST))
        clear()
        make(*second, time = 0)
        make(*first, time = 100)
        assertEquals("the one saved first", second.toList() + first, read())
        clear()
        // one chapter in two kinds of files
        make("1.jpg", "2.png", "3.jpg", "4.png", "5.jpg", "6.png", time = 0)
        assertEquals((1..6).toList(), read().map { it[0].digitToInt() })
        clear()
        make("page 3.jpg", "page 1.jpg", "page 2.jpg", "x4.jpg", "x5.jpg", "x6.jpg", time = 0)
        assertEquals("nothing repeats, so names decide", listOf("page 1.jpg", "page 2.jpg", "page 3.jpg", "x4.jpg", "x5.jpg", "x6.jpg"), read())
        clear()
        // names that already say which chapter it is
        make("ch2_1.jpg", "ch2_2.jpg", "ch2_3.jpg", time = 0)
        make("ch1_1.jpg", "ch1_2.jpg", "ch1_3.jpg", time = 50)
        assertEquals(listOf("ch1_1.jpg", "ch1_2.jpg", "ch1_3.jpg", "ch2_1.jpg", "ch2_2.jpg", "ch2_3.jpg"), read())
        assertEquals("ch2_1.jpg", read(ComicOrder.OLDEST)[0])
        folder.deleteRecursively()
    }

    @Test
    fun someLabelsAreOffLimits() {
        val names = File("src/main/assets/agent/tags.tsv").readLines().map { it.substringBefore('\t') }
        assertEquals(7, names.count(::isOffLimits))
        listOf("child", "lolita fashion", "gothic lolita", "monster girl", "female").forEach { assertTrue(it, !isOffLimits(it)) }
    }

    @Test
    fun aKindBringsTheWholeItBelongsTo() {
        val vocabulary = listOf("1girl", "cat ears", "dog ears", "dog tail").mapIndexed { i, name -> KnownTag(i, name, false, 1, true) }
        val before = listOf(
            RecipePart("stwor", "female", PART_NEEDED), RecipePart("stwor", "psia", PART_EITHER, 1), RecipePart("stwor", "kocia", PART_EITHER, 1),
            RecipePart("psia", "dog ears", PART_EITHER), RecipePart("psia", "dog tail", PART_EITHER), RecipePart("psia", "female", PART_NEEDED, 1),
            RecipePart("kocia", "cat ears", PART_NEEDED), RecipePart("kocia", "female", PART_NEEDED)
        )
        val both = before + RecipePart("psia", "stwor", PART_NEEDED, 2) + RecipePart("kocia", "stwor", PART_NEEDED, 2)
        val photos = listOf(mapOf(0 to 0.9f, 2 to 0.8f), mapOf(0 to 0.9f, 1 to 0.7f), mapOf(0 to 0.9f), mapOf(3 to 0.9f))
        listOf("stwor", "psia", "kocia").forEach { tag ->
            val (old, new) = listOf(before, both).map { Concepts(vocabulary, it).meaningOf(tag)!! }
            photos.forEach { assertEquals("$tag is recognized as before", old(it), new(it), 0f) }
        }
        assertEquals(setOf("stwor", "female"), Companions(both).of("psia", emptySet()) { 0.9f } - setOf("dog ears", "dog tail"))
        assertEquals("the other way only one that is seen", setOf("female"), Companions(both).of("stwor", emptySet()))
    }

    @Test
    fun aTagBringsWhatItIsMadeOf() {
        val companions = Companions(listOf(
            RecipePart("swordswoman", "female", PART_NEEDED), RecipePart("swordswoman", "sword", PART_NEEDED), RecipePart("swordswoman", "gun", PART_BANNED),
            RecipePart("old swordswoman", "swordswoman", PART_NEEDED), RecipePart("old swordswoman", "old", PART_NEEDED),
            RecipePart("knight", "helmet", PART_EITHER, 1), RecipePart("knight", "armor", PART_EITHER, 1),
            RecipePart("a", "b", PART_NEEDED), RecipePart("b", "a", PART_NEEDED), RecipePart("sword", "toy", PART_BANNED)
        ))
        assertEquals(setOf("female", "sword"), companions.of("swordswoman", setOf("swordswoman")))
        assertEquals(setOf("swordswoman", "old", "female", "sword"), companions.of("old swordswoman", emptySet()))
        assertEquals("a part that must not be here", setOf("female"), companions.of("swordswoman", setOf("toy")))
        assertEquals("none of them seen", emptySet<String>(), companions.of("knight", emptySet()))
        assertEquals(setOf("armor"), companions.of("knight", setOf("armor")) { 1f })
        assertEquals(setOf("helmet"), companions.of("knight", emptySet()) { if (it == "helmet") 0.6f else 0.4f })
        assertEquals(setOf("b"), companions.of("a", emptySet()))
    }

    @Test
    fun aTagCanOnlyExcludeOthers() {
        val vocabulary = listOf("knight", "samurai", "old man", "fighter").mapIndexed { i, name -> KnownTag(i, name, false, 1000, true) }
        fun ban(tag: String, part: String) = RecipePart(tag, part, PART_BANNED)
        val concepts = Concepts(vocabulary, listOf(
            ban("moje", "knight"), ban("knight", "samurai"), ban("samurai", "knight"),
            RecipePart("ronin", "fighter", PART_NEEDED), ban("ronin", "old ronin"), RecipePart("old ronin", "ronin", PART_NEEDED), RecipePart("old ronin", "old man", PART_NEEDED),
            ban("fighter", "obce")
        ))
        val both = mapOf(0 to 0.9f, 1 to 0.9f)
        assertEquals("still learned from examples only", null, concepts.meaningOf("moje"))
        assertTrue(concepts.vetoOf("moje")!!(mapOf(0 to 0.9f)))
        assertTrue("no knight either where a samurai forbids him", !concepts.vetoOf("moje")!!(both))
        assertTrue(!concepts.vetoOf("moje")!!(mapOf(1 to 0.9f)))
        assertEquals(null, concepts.vetoOf("old ronin"))
        assertEquals("both forbid each other", 0.1f, concepts.meaningOf("knight")!!(both), 0.001f)
        assertEquals(0.1f, concepts.meaningOf("samurai")!!(both), 0.001f)
        assertEquals(0.9f, concepts.meaningOf("samurai")!!(mapOf(1 to 0.9f)), 0.001f)
        val old = mapOf(3 to 0.9f, 2 to 0.8f)
        assertEquals("without a special kind of itself", 0.2f, concepts.meaningOf("ronin")!!(old), 0.001f)
        assertEquals(0.8f, concepts.meaningOf("old ronin")!!(old), 0.001f)
        assertEquals(0.9f, concepts.meaningOf("ronin")!!(mapOf(3 to 0.9f)), 0.001f)
        assertEquals(listOf("obce"), concepts.strangersIn("fighter"))
    }

    @Test
    fun rulesAreReadAsTyped() {
        assertEquals(RecipeRule(listOf("female", "male")), parseRule("Female / male "))
        assertEquals(RecipeRule(listOf("european armor"), true), parseRule("-european armour "))
        assertEquals(null, parseRule(" - "))
        val rules = listOf(RecipeRule(listOf("japanese armor")), RecipeRule(listOf("female", "male")), RecipeRule(listOf("half human", "human")), RecipeRule(listOf("knight"), true))
        assertEquals(rules, rulesOf(partsOf("samurai", rules)))
        assertEquals("japanese armor + female / male + half human / human \u2212 knight", recipeText(partsOf("samurai", rules)))
        val vocabulary = listOf("a", "b", "c", "d").mapIndexed { i, name -> KnownTag(i, name, false, 1, true) }
        val meaning = Concepts(vocabulary, partsOf("x", listOf(RecipeRule(listOf("a", "b")), RecipeRule(listOf("c", "d"))))).meaningOf("x")!!
        assertEquals("one of each pair", 0.8f, meaning(mapOf(0 to 0.9f, 3 to 0.8f)), 0f)
        assertEquals(0f, meaning(mapOf(0 to 0.9f, 1 to 0.8f)), 0f)
    }

    @Test
    fun rulesAreFoundInPhotos() {
        fun bits(which: (Int) -> Boolean) = java.util.BitSet().apply { (0 until 1000).filter(which).forEach(::set) }
        // 100 samurai: all in japanese armor, half with a katana and half with a naginata. 60 others in the same armor are statues.
        val words = mapOf(
            "japanese armor" to bits { it < 160 }, "katana" to bits { it < 50 || it in 200..230 }, "naginata" to bits { it in 50..99 || it in 300..320 },
            "statue" to bits { it in 100..175 }, "male" to bits { it % 2 == 0 }, "tree" to bits { it % 3 == 0 }
        )
        val found = RecipeFinder.combine("samurai", bits { it < 100 }, bits { it >= 100 }, words)
        val text = recipeText(partsOf("samurai", found.rules))
        println("FOUND $text ${found.hits}/${found.examples} +${found.strangers}")
        assertEquals(100, found.hits)
        assertEquals(0, found.strangers)
        assertTrue(text, "male" !in text && "tree" !in text && "japanese armor" in text)
        val none = RecipeFinder.combine("x", bits { it % 7 == 0 }, bits { it % 7 != 0 }, words)
        assertTrue("nothing in common", none.rules.isEmpty())
    }

    @Test
    fun movingNeverWritesOverAnotherFile() {
        val root = java.nio.file.Files.createTempDirectory("move").toFile()
        val from = File(root, "a").apply { mkdirs() }
        val to = File(root, "b").apply { mkdirs() }
        File(to, "x.png").writeText("old")
        val moved = moveFile(File(from, "x.png").apply { writeText("new") }, to)!!
        assertEquals("x_1.png", moved.name)
        assertEquals(listOf("old", "new"), listOf(File(to, "x.png"), moved).map { it.readText() })
        assertTrue(from.list()!!.isEmpty())
        root.deleteRecursively()
    }
}
