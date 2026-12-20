package dittocad.kernel

import dittocad.kernel.diagnostics.withCause
import kotlin.test.Test
import kotlin.test.assertEquals

/** A failure never says its reason twice: a cause whose every word the failure says already is left off (regression case 694). */
class FailureCauseTest {
    @Test
    fun aCauseSaidAlreadyIsLeftOff() {
        val unmet = "the offsets of the faces round a corner do not meet at one point"
        assertEquals(unmet, withCause(unmet, "the faces round a corner do not meet at one point"))
        assertEquals("$unmet: F3 meets F7", withCause(unmet, "F3 meets F7"), "a cause that says more is kept")
    }
}
