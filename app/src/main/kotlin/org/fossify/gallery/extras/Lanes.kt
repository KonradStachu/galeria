package org.fossify.gallery.extras

import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/** Threads for hard work. One core stays free, so that the phone goes on answering. */
val spareCores get() = (Runtime.getRuntime().availableProcessors() - 1).coerceAtLeast(1)

private fun <R> Future<R>.result(): R = try {
    get()
} catch (e: ExecutionException) {
    throw e.cause ?: e
}

/**
 * Does [work] on several [items] at once and gives the results to [use] one by one, in the order of the items. With one lane all
 * happens on this thread. When it [isStopped], what has been started is still finished.
 */
fun <T, R> inLanes(lanes: Int, items: Collection<T>, isStopped: () -> Boolean = { false }, work: (T) -> R, use: (R) -> Unit) {
    if (lanes <= 1 || items.size <= 1) {
        for (item in items) {
            if (isStopped()) break
            use(work(item))
        }
        return
    }
    val pool = Executors.newFixedThreadPool(lanes) { task -> Thread(task, "agent-lane").apply { priority = Thread.NORM_PRIORITY - 1 } }
    try {
        val started = ArrayDeque<Future<R>>()
        val left = items.iterator()
        while (true) {
            // not all at once, the results wait in the memory
            while (started.size < lanes * 2 && left.hasNext() && !isStopped()) {
                val item = left.next()
                started.add(pool.submit(Callable { work(item) }))
            }
            use((started.removeFirstOrNull() ?: break).result())
        }
    } finally {
        pool.shutdownNow()
        // whoever called may close now what the lanes work with
        pool.awaitTermination(1, TimeUnit.MINUTES)
    }
}

/** [work] done on all [items], on all spare cores. The results are the same as of a usual map. */
fun <T, R> spread(items: Collection<T>, work: (T) -> R): List<R> = ArrayList<R>(items.size).also { all -> inLanes(spareCores, items, work = work) { all.add(it) } }
