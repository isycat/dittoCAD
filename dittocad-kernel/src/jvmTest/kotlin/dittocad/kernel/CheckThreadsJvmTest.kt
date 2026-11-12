package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import kotlin.test.Test
import kotlin.test.assertEquals

/** A body's faces checked on several threads at once give the findings they give one after another, time after time. */
class CheckThreadsJvmTest {
    private object Threads : Tasks {
        override fun <T> all(work: List<() -> T>): List<T> = work.parallelStream().map { it() }.toList()
    }

    @Test
    fun facesCheckedOnSeveralThreadsGiveTheSameFindings() {
        val expected = BodyCheck.findings(longWallPrism(PIECES).boundariesTurned())
        repeat(ROUNDS) {
            assertEquals(expected, BodyCheck.findings(longWallPrism(PIECES).boundariesTurned(), tasks = Threads))
            assertEquals(emptyList(), BodyCheck.findings(longWallPrism(PIECES), tasks = Threads))
        }
    }

    private companion object {
        const val PIECES = 40
        const val ROUNDS = 50
    }
}
