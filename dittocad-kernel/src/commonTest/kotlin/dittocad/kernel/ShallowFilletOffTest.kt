package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.LoneFillet
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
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
 * in a sharp edge that ends on the balls at its ends, which stay as they are.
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

    @Test
    fun theWallsMeetSharpAndTheBallsStay() {
        val rounded = Blends.fillet(plate, plate.edges.filter(::atCorner), RADIUS, "f").orThrow()
        val upright = rounded.faces.single { face -> (face.surface as? Cylinder)?.let { abs(it.frame.z.z) > 1 - NEAR } == true }
        val coarse = Tolerance(linear = FIT)
        val rounds = Rounds.withSwept(rounded, coarse).associateBy { it.face }
        val made = checkNotNull(LoneFillet(rounded, rounds, coarse).removed(upright)) { "the fillet stays" }
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(rounded), coarse))
        assertEquals(rounded.faces.map(Face::name) - upright.name, made.faces.map(Face::name))
    }

    private companion object {
        const val REACH = 10.0
        const val HEIGHT = 5.0
        const val RADIUS = 0.3
        const val NEAR = 1e-9
        const val FIT = 1e-3
    }
}
