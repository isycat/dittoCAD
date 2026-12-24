package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.LoneFillet
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Two walls that turn 8.5 degrees into each other, their edge filleted at 0.3 mm with the edges over them, meet 0.8
 * microns off that fillet. Taken off alone where the solid fits no closer than that, the fillet leaves the walls meeting
 * in a sharp edge. The balls it met the others in go with it, and those run on into each other; a flat face it ended on
 * stays as it is.
 */
class ShallowFilletOffTest {
    private val turn = 0.15
    private val far = Vec2(REACH + REACH * cos(turn), REACH * sin(turn))
    private val plate: Body = Solids.extrude(
        Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(REACH, 0.0), far, Vec2(REACH, REACH), Vec2(0.0, REACH))),
        Frame.WORLD,
        HEIGHT,
        "p",
    ).orThrow()

    private fun atCorner(edge: Edge): Boolean =
        listOf(edge.startVertex, edge.endVertex).any { abs(it.position.x - REACH) < NEAR && abs(it.position.y) < NEAR }

    private val coarse = Tolerance(linear = FIT)

    private fun upright(body: Body): Face =
        body.faces.single { face -> (face.surface as? Cylinder)?.let { abs(it.frame.z.z) > 1 - NEAR } == true }

    private fun withoutUpright(rounded: Body): Body {
        val rounds = Rounds.withSwept(rounded, coarse).associateBy { it.face }
        val made = checkNotNull(LoneFillet(rounded, rounds, coarse).removed(upright(rounded))) { "the fillet stays" }
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(rounded), coarse))
        return made
    }

    @Test
    fun theWallsMeetSharpAndTheBallsGo() {
        val rounded = Blends.fillet(plate, plate.edges.filter(::atCorner), RADIUS, "f").orThrow()
        val balls = rounded.faces.filter { it.surface is Sphere }.map(Face::name)
        assertEquals(2, balls.size)
        assertEquals(rounded.faces.map(Face::name) - upright(rounded).name - balls, withoutUpright(rounded).faces.map(Face::name))
    }

    @Test
    fun aFlatFaceItEndedOnKeepsItsEdge() {
        val edge = plate.edges.single { atCorner(it) && abs(it.startVertex.position.z - it.endVertex.position.z) > NEAR }
        val rounded = Blends.fillet(plate, listOf(edge), RADIUS, "f").orThrow()
        val made = withoutUpright(rounded)
        assertEquals(rounded.faces.map(Face::name) - upright(rounded).name, made.faces.map(Face::name))
        val top = made.faces.single { it.name.value == "p.top" }
        assertEquals(2, top.edges.count { it.curve is Circle }, "the fillet's end arc, parted where the walls meet")
    }

    private companion object {
        const val REACH = 10.0
        const val HEIGHT = 5.0
        const val RADIUS = 0.3
        const val NEAR = 1e-9
        const val FIT = 1e-3
    }
}
