package app.yonto.sync

import java.nio.file.Files
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StorePullTest {
    private val store = Store(TestDatabases.fresh(Files.createTempDirectory("pull").toFile()))

    @AfterTest
    fun close() = store.close()

    private fun push(id: String, millis: Long) = store.push(
        ACCOUNT,
        listOf(WireRecord(id, 1, Stamp(millis, 0, "dev1"), deleted = false, kept = false, sealed = "AAAA")),
        { _, _ -> null },
        Long.MAX_VALUE,
        Int.MAX_VALUE,
        0,
    )

    @Test
    fun `an answer is whole or says there is more, whatever is pushed while it is made`() {
        store.createAccount(ACCOUNT, "v", 1, NewDevice("dev1", "tv", "pk", "sk", "sh"), null, 0)
        val ids = listOf("a", "b", "c")
        ids.forEach { push(it, millis = 1) }

        // Changes every record of the page once its size is known, or as soon as the store lets it.
        fun pullWhilePushing(since: Long, limit: Int, millis: Long): Store.Page {
            val pushing = thread(start = false) { ids.forEach { push(it, millis) } }
            return store.pull(ACCOUNT, since, limit, Long.MAX_VALUE) {
                pushing.start()
                pushing.join(500)
            }.also { pushing.join() }
        }

        val whole = pullWhilePushing(since = 0, limit = 10, millis = 2)
        assertEquals(ids, whole.records.map { it.id })
        assertEquals(false, whole.more)

        val first = pullWhilePushing(since = 0, limit = 2, millis = 3)
        assertEquals(listOf("a", "b"), first.records.map { it.id })
        assertTrue(first.more)
        assertEquals(ids, store.pull(ACCOUNT, first.last, 10, Long.MAX_VALUE) { }.records.map { it.id })
    }
}
