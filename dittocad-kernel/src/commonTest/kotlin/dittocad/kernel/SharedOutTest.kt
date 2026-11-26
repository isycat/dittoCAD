package dittocad.kernel

import dittocad.kernel.boolean.sharedOut
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Work shared out among pieces stops where taken in turn it would: no ask after one whose answer ends it is worked out. */
class SharedOutTest {
    /** Four pieces, run one after another, each taking the next ask left. */
    private val fourInTurn = object : Tasks {
        override val width: Int get() = 4

        override fun <T> all(work: List<() -> T>): List<T> = work.map { it() }
    }

    @Test
    fun noAskAfterOneThatEndsTheWorkIsWorkedOut() {
        val worked = mutableListOf<Int>()
        val answers = sharedOut(fourInTurn, (0 until 10).toList(), { it == 2 }) { ask, _ -> ask.also { worked += it } }
        assertEquals(listOf(0, 1, 2), worked)
        assertEquals(listOf(0, 1, 2), answers.take(3).map { it?.getOrThrow() })
        answers.drop(3).forEach { assertNull(it) }
    }

    @Test
    fun noAskAfterOneThatFaultsIsWorkedOut() {
        val worked = mutableListOf<Int>()
        val answers = sharedOut(fourInTurn, (0 until 10).toList(), { false }) { ask, _ ->
            worked += ask
            check(ask != 4) { "fault" }
            ask
        }
        assertEquals(listOf(0, 1, 2, 3, 4), worked)
        assertEquals(true, answers[4]?.isFailure)
        answers.drop(5).forEach { assertNull(it) }
    }
}
