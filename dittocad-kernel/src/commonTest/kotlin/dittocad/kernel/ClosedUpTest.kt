package dittocad.kernel

import dittocad.kernel.check.closedUp
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertSame

/** An edit's result with edges left open is refused, unless the body it was made of was as open before. */
class ClosedUpTest {
    private val whole = box(1.0, 2.0, 3.0)
    private val lidless = Body(whole.faces.drop(1))

    @Test
    fun aBodyWithAFaceMissingIsNoResultOfAWholeOne() {
        assertIs<Outcome.Failed>(outcomeOf { lidless.closedUp(whole) })
    }

    @Test
    fun aBodyAsOpenAsTheOneItWasMadeOfStands() {
        assertSame(lidless, lidless.closedUp(Body(lidless.faces)))
        assertSame(whole, whole.closedUp(lidless))
    }
}
