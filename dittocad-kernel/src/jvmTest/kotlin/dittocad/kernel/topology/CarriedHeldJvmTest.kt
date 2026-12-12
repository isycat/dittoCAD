package dittocad.kernel.topology

import dittocad.kernel.Alone
import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.AtRest
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.retainedAll
import dittocad.kernel.geometry.retainedBytes
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A chain of blends, each of the body the one before made, at rest holds no more than its last body made anew from the
 * same faces and asked the same: what the results carry shares their solids' structures, and once only the last is in
 * use, the solids it was made from, and what only they held, are let go.
 */
@Alone
class CarriedHeldJvmTest {
    private val lookups = Body::class.java.declaredFields.filter { it.type == TillRest::class.java }.onEach { it.isAccessible = true }

    private fun boxes(count: Int): Body = Body(
        (0 until count).flatMap { index ->
            val at = Frame(Vec3(index * SPACING, 0.0, 0.0), Vec3.X, Vec3.Y)
            Solids.box(Vec3(SIDE, SIDE, SIDE), "b$index", at).orThrow().faces
        },
    )

    private fun Body.blended(box: Int, name: String): Body =
        Blends.fillet(this, Blends.edgesBetween(this, FaceName("b$box.top"), FaceName("b$box.side0")), RADIUS, name).orThrow()

    @Test
    fun aChainOfBlendsAtRestHoldsNoMoreThanItsLastMadeAnew() {
        val last = (0 until CHAIN).fold(boxes(BOXES)) { body, step -> body.blended(step, "f$step") }
        val anew = Body(last.faces)
        BodyCheck.newFindings(anew, emptyList(), Tolerance.DEFAULT)
        val asked = lookups.filter { (it.get(last) as TillRest<*>).isInitialized() }
        // Both in use as the document comes to rest, then asked every lookup the last of the chain held: what each holds
        // at rest, carried or made anew.
        AtRest.comeToRest { use -> listOf(last, anew).forEach(use::entered) }
        for (body in listOf(last, anew)) {
            body.vertices
            asked.forEach { (it.get(body) as TillRest<*>).value }
        }
        val shared = last.faces + last.edges + last.vertices
        val carried = retainedBytes(last, shared)
        val made = retainedBytes(anew, shared)
        AtRest.comeToRest { use -> listOf(last, anew).forEach(use::left) }
        assertEquals(listOf<Any>(last), retainedAll(last, "Body").filter { it !== anew }, "no solid of the chain is held")
        assertTrue(carried <= made, "$carried bytes held by the chain's last body, $made by it made anew")
    }

    private companion object {
        const val BOXES = 200
        const val CHAIN = 4
        const val SPACING = 20.0
        const val SIDE = 10.0
        const val RADIUS = 0.25
    }
}
