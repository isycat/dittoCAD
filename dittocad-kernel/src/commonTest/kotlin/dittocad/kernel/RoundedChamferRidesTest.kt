package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A chamfer whose own edges are filleted rides along with the face it lies beside, as one with sharp edges does: the part
 * is the one made with the face there from the start, by less than the chamfer is wide and by more, in and out.
 */
class RoundedChamferRidesTest {
    private enum class Filleted { BOTH, WALL, TOP }

    /** A block with a bore through it, or a pin on it, [radius] round, its rim chamfered, and the chamfer's edges filleted. */
    private fun round(pin: Boolean, radius: Double, filleted: Filleted): Body {
        val block = box(20.0, 20.0, HIGH, Vec3(-10.0, -10.0, 0.0), "block")
        val tool = cylinder(radius, 2 * HIGH, Frame(Vec3(0.0, 0.0, if (pin) HIGH / 2 else -HIGH / 2), Vec3.X, Vec3.Y), "wall")
        val body = (if (pin) Booleans.union(block, tool) else Booleans.subtract(block, tool)).orThrow()
        val top = if (pin) HIGH * 2.5 else HIGH
        val cut = Blends.chamfer(body, body.edges.filter { it.curve is Circle && abs(it.midpoint.z - top) < NEAR }, CUT, "cut").orThrow()
        val cone = cut.faces.single { it.surface is Cone }
        return filleted(cut, cone.name, filleted) { abs(it.midpoint.z - top) < NEAR }
    }

    /** A block [wide], the edge of its side and top chamfered, and the chamfer's edges filleted. */
    private fun block(wide: Double, filleted: Filleted): Body {
        val block = box(wide, 20.0, HIGH)
        val cut = Blends.chamfer(block, Blends.edgesBetween(block, SIDE, TOP), CUT, "cut").orThrow()
        return filleted(cut, cut.faces.single { it.name.value.startsWith("cut") }.name, filleted) { abs(it.midpoint.z - HIGH) < NEAR }
    }

    private fun filleted(body: Body, chamfer: FaceName, filleted: Filleted, onTop: (Edge) -> Boolean): Body {
        val beside = body.faces.single { it.name == chamfer }.edges.filter { edge -> body.facesOn(edge).size == 2 && long(body, edge) }
        val picked = beside.filter { filleted == Filleted.BOTH || onTop(it) == (filleted == Filleted.TOP) }
        return Blends.fillet(body, picked, ROUND, "round").orThrow()
    }

    /** Whether [edge] is one of the chamfer's two long edges, not one across its end. */
    private fun long(body: Body, edge: Edge) = edge.curve is Circle || body.facesOn(edge).any { it.name == SIDE || it.name == TOP }

    private fun assertRides(made: (Double) -> Body, wall: (Body) -> FaceName, grows: Double, what: String) {
        val body = made(AT)
        for (by in listOf(-0.5, -0.2, 0.2, 0.5)) {
            val expected = made(AT + grows * by)
            val moved = Shells.moveFace(body, wall(body), by).orThrow()
            assertNear(checkedProperties(expected).volume, checkedProperties(moved).volume, what = "$what moved $by")
            val named = moved.faces.map { it.name }.toSet()
            assertEquals(body.faces.map { it.name }.toSet(), named, "$what moved $by: each face under its name")
        }
    }

    @Test
    fun aBoreAndAPinTakeTheirChamferAlong() {
        for (filleted in Filleted.entries) {
            for (pin in listOf(false, true)) {
                val wall = { body: Body -> body.faces.single { (it.surface as? Cylinder)?.radius == AT }.name }
                assertRides({ round(pin, it, filleted) }, wall, if (pin) 1.0 else -1.0, "${if (pin) "pin" else "bore"} filleted $filleted")
            }
        }
    }

    @Test
    fun aFlatWallTakesItsChamferAlong() {
        for (filleted in Filleted.entries) assertRides({ block(it, filleted) }, { SIDE }, 1.0, "block filleted $filleted")
    }

    private companion object {
        val SIDE = FaceName("box.side1")
        val TOP = FaceName("box.top")
        const val HIGH = 6.0
        const val AT = 3.0
        const val CUT = 0.3
        const val ROUND = 0.1
        const val NEAR = 1e-6
    }
}
