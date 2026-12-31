package dittocad.github

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A project opened, saved and committed in a repository on the stand-in, with what others commit meanwhile. */
class RepositoryTest {
    private class InMemory : KeptCopy {
        var copy: WorkingCopy? = null
        val texts = mutableMapOf<String, String>()

        override suspend fun copy() = copy

        override suspend fun keep(copy: WorkingCopy) {
            this.copy = copy
        }

        override suspend fun text(blob: String) = texts[blob]

        override suspend fun keep(blob: String, text: String) {
            texts[blob] = text
        }

        override suspend fun forget() {
            copy = null
            texts.clear()
        }
    }

    private val gitHub = StandInGitHub()
    private val kept = InMemory()

    private fun repository() = Repository(Link(1, "somebody/part", "main"), GitHubApi(gitHub, "somebody/part") { "token" }, kept)

    private suspend fun opened() = repository().apply { open() }

    @Test
    fun saves_stay_here_until_they_are_committed() = runTest {
        gitHub.commit(mapOf("a" to "1", "b" to "1"))
        val repository = opened()
        repository.write(mapOf("a" to "2", "c" to "new", "b" to null))
        assertEquals("1", gitHub.files()["a"])
        repository.change { it.stage(it.edited.keys) }
        repository.commit("Widen the plate")
        assertEquals(mapOf("a" to "2", "c" to "new"), gitHub.files())
        assertEquals("Widen the plate", gitHub.message())
        assertTrue(repository.copy.clean)
    }

    @Test
    fun a_file_saved_as_it_was_is_no_change() = runTest {
        gitHub.commit(mapOf("a" to "1"))
        val repository = opened()
        repository.write(mapOf("a" to "2"))
        repository.write(mapOf("a" to "1"))
        assertTrue(repository.copy.clean)
    }

    @Test
    fun what_is_staged_is_committed_as_it_was_staged() = runTest {
        gitHub.commit(mapOf("a" to "1"))
        val repository = opened()
        repository.write(mapOf("a" to "2"))
        repository.change { it.stage(listOf("a")) }
        repository.write(mapOf("a" to "3"))
        repository.commit("Two")
        assertEquals("2", gitHub.files()["a"])
        assertEquals("3", repository.read("a"))
    }

    @Test
    fun edits_outlive_the_session_and_need_no_network() = runTest {
        gitHub.commit(mapOf("a" to "1"))
        opened().run {
            read("a")
            write(mapOf("a" to "2"))
        }
        gitHub.away = true
        val again = opened()
        assertEquals("2", again.read("a"))
        assertEquals("1", again.committed("a"))
        again.change { it.stage(listOf("a")) }
        assertFailsWith<GitHubFailure.Offline> { again.commit("Away") }
        gitHub.away = false
        again.commit("Back")
        assertEquals("2", gitHub.files()["a"])
    }

    @Test
    fun a_commit_never_overwrites_a_newer_one() = runTest {
        gitHub.commit(mapOf("a" to "1", "b" to "1"))
        val repository = opened()
        repository.write(mapOf("a" to "2"))
        repository.change { it.stage(listOf("a")) }
        gitHub.commit(mapOf("b" to "theirs"))
        assertFailsWith<GitHubFailure.Moved> { repository.commit("Mine") }
        assertEquals("1", gitHub.files()["a"])
        repository.update()
        assertEquals("theirs", repository.read("b"))
        repository.change { it.stage(listOf("a")) }
        repository.commit("Mine")
        assertEquals(mapOf("a" to "2", "b" to "theirs"), gitHub.files())
    }

    @Test
    fun a_file_changed_on_both_sides_waits_for_a_choice() = runTest {
        gitHub.commit(mapOf("a" to "1", "b" to "1"))
        val repository = opened()
        repository.write(mapOf("a" to "mine", "b" to "mine"))
        gitHub.commit(mapOf("a" to "theirs", "b" to null))
        repository.update()
        assertEquals(mapOf("a" to Edit("theirs"), "b" to Edit(null)), repository.copy.conflicts)
        assertEquals("mine", repository.read("a"))
        repository.change { it.resolve("a", ours = true).resolve("b", ours = false) }
        assertNull(repository.read("b"))
        repository.change { it.stage(listOf("a")) }
        repository.commit("Mine")
        assertEquals(mapOf("a" to "mine"), gitHub.files())
    }

    @Test
    fun the_same_change_on_both_sides_is_no_conflict() = runTest {
        gitHub.commit(mapOf("a" to "1"))
        val repository = opened()
        repository.write(mapOf("a" to "2"))
        gitHub.commit(mapOf("a" to "2"))
        repository.update()
        assertTrue(repository.copy.clean && repository.copy.conflicts.isEmpty())
    }

    @Test
    fun an_empty_repository_takes_its_first_commit() = runTest {
        val repository = opened()
        repository.write(mapOf("a" to "1", "b" to "2"))
        repository.change { it.stage(it.edited.keys) }
        repository.commit("Start")
        assertEquals(mapOf("a" to "1", "b" to "2"), gitHub.files())
    }

    @Test
    fun ended_access_says_so_and_loses_nothing() = runTest {
        gitHub.commit(mapOf("a" to "1"))
        val repository = opened()
        repository.write(mapOf("a" to "2"))
        repository.change { it.stage(listOf("a")) }
        gitHub.signedIn = false
        assertFailsWith<GitHubFailure.SignedOut> { repository.commit("Late") }
        assertEquals("2", repository.read("a"))
    }

    @Test
    fun a_file_read_once_is_not_asked_for_again() = runTest {
        gitHub.commit(mapOf("a" to "1"))
        opened().read("a")
        opened().read("a")
        assertEquals(1, gitHub.asked.count { "git/blobs" in it })
    }
}
