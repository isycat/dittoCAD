package dittocad.kernel.topology

import dittocad.kernel.Alone
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.AtRest
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The document come to rest is told only what came into use and went out of it since it last did ([AtRest.comeToRest]):
 * what is worked out of the bodies in use stays, whenever it was worked out; what a body gone out of use held is let go
 * but what one in use shares; and a rest looks at what the edit before it changed and what was worked out since, never
 * at every body still in use. Counted, never timed.
 */
@Alone
class RestInUseJvmTest {
    private fun cylinder(x: Double) = Solids.cylinder(5.0, 12.0, "pin", Frame(Vec3(x, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()

    private fun Body.round() = faces.filter { it.surface !is Plane }

    /** Its round faces' rims, and its volume, which sums along its edges: what the edges keep. */
    private fun Body.worked() = round().map { it.rim.held } to MassProperties.of(this).volume

    private fun Body.kept() = round().map { it.workHeld?.rimKnown == true } + edges.map { it.readsHeld != null }

    /** What one rest looked at, with [bodies] in use, one replaced by an edit and worked out again. */
    private fun lookedAtOneEditAmong(bodies: Int): Int {
        val used = List(bodies) { cylinder(20.0 * it) }
        AtRest.forgetAllBut(emptySet())
        AtRest.comeToRest { use -> used.forEach(use::entered) }
        used.forEach { it.worked() }
        AtRest.comeToRest { }
        val edited = cylinder(-20.0)
        edited.worked()
        used.first().worked()
        val before = AtRest.restedOver
        AtRest.comeToRest { use ->
            use.left(used.first())
            use.entered(edited)
        }
        val looked = AtRest.restedOver - before
        assertTrue(used.drop(1).all { body -> body.kept().all { it } }, "what the bodies still in use hold stays")
        assertTrue(edited.kept().all { it }, "what the body come into use holds stays")
        assertTrue(used.first().kept().none { it }, "what the body gone out of use held is let go")
        AtRest.comeToRest { use ->
            use.left(edited)
            used.drop(1).forEach(use::left)
        }
        return looked
    }

    @Test
    fun aRestLooksAtWhatChangedHoweverManyBodiesStayInUse() {
        val few = lookedAtOneEditAmong(FEW)
        val many = lookedAtOneEditAmong(MANY)
        assertTrue(few > 0, "the edit's bodies looked at")
        assertEquals(few, many, "looked at among $FEW bodies in use and among $MANY")
    }

    @Test
    fun whatIsWorkedOutOfABodyInUseAfterItCameIntoUseStays() {
        val used = cylinder(0.0)
        val unused = cylinder(40.0)
        AtRest.comeToRest { use -> use.entered(used) }
        used.worked()
        unused.worked()
        AtRest.comeToRest { }
        assertTrue(used.kept().all { it }, "worked out after it came into use, and kept")
        assertTrue(unused.kept().none { it }, "what no body in use holds is let go")
        AtRest.comeToRest { use -> use.left(used) }
        assertTrue(used.kept().none { it }, "let go once it went out of use")
    }

    /**
     * A body in use moved from another, renamed after, as an element placed in its part is: its moved surfaces and curves
     * and its faces' work, shared with the moved body it was renamed from, stay; the body it was moved from is not in use.
     */
    @Test
    fun aPlacedBodyInUseKeepsWhatItSharesWithTheBodyItWasRenamedFrom() {
        val source = cylinder(0.0)
        val placed = source.transformed(Transform.translation(Vec3(0.0, 30.0, 0.0))).renamed { it }
        AtRest.comeToRest { use -> use.entered(placed) }
        placed.worked()
        AtRest.comeToRest { }
        val moved = placed.faces.map { it.surfaceHeld } + placed.edges.map { it.curveHeld }
        assertTrue(moved.all { it.isInitialized() }, "its moved surfaces and curves stay")
        assertTrue(placed.round().all { it.workHeld?.rimKnown == true }, "the work it shares stays")
        AtRest.comeToRest { use -> use.left(placed) }
        assertTrue(moved.none { it.isInitialized() }, "let go once it went out of use")
    }

    private companion object {
        const val FEW = 4
        const val MANY = 64
    }
}
