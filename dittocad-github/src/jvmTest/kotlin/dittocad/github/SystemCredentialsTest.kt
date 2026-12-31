package dittocad.github

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The store of the system the test runs on; where it has none, as on a build machine, what is kept while the app runs. */
class SystemCredentialsTest {
    private fun store() = SystemCredentials("dittoCAD test", "https://sign.example/${ProcessHandle.current().pid()}/")

    @Test
    fun whatIsKeptIsReadReplacedAndForgotten() = runTest {
        val store = store()
        assertNull(store.kept())
        try {
            listOf("first", "sécond, ${"long ".repeat(200)}").forEach { value ->
                store.keep(value)
                assertEquals(value, store.kept())
                if (store.lasts) assertEquals(value, store().kept(), "the next start reads it")
            }
        } finally {
            store.keep(null)
        }
        assertNull(store.kept())
        assertNull(store().kept())
    }
}
