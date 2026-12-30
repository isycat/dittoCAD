package dittocad.kernel

import dittocad.kernel.blend.CutterChecks
import dittocad.kernel.blend.carriedCuts
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The rim of a hole through a flat and the round it runs down into: the ball of the round's part ends on the flat. */
class FilletRollsOntoNextFaceAtEndTest {
    /** A block whose underside is flat where y is positive and turns down in a round of [ROUND] where it is negative, bored upright. */
    private fun bored(): Body {
        val outline = listOf(
            Segment.ArcTo(Vec2(-ROUND, -ROUND), Vec2(0.0, -ROUND), true),
            Segment.LineTo(Vec2(-ROUND, -WIDE)),
            Segment.LineTo(Vec2(-WIDE, -WIDE)),
            Segment.LineTo(Vec2(-WIDE, HIGH)),
            Segment.LineTo(Vec2(WIDE, HIGH)),
            Segment.LineTo(Vec2(WIDE, 0.0)),
            Segment.LineTo(Vec2(0.0, 0.0)),
        )
        val section = Profile(ProfileLoop.Path(Vec2(0.0, 0.0), outline))
        val block = Solids.extrude(section, Frame(Vec3(-WIDE, 0.0, 0.0), Vec3.Y, Vec3.Z), 2 * WIDE, "block").orThrow()
        val hole = Solids.cylinder(BORE, 4 * WIDE, "hole", Frame(Vec3(0.0, -ASIDE, -2 * WIDE), Vec3.X, Vec3.Y)).orThrow()
        return Booleans.subtract(block, hole).orThrow()
    }

    private fun Body.lowerRim(onRound: Boolean): List<Edge> = edges.filter { edge ->
        val at = edge.midpoint
        abs(sqrt(at.x * at.x + (at.y + ASIDE) * (at.y + ASIDE)) - BORE) < 1e-6 && at.z < HIGH / 2 &&
            facesOn(edge).any { it.surface is Plane } != onRound && facesOn(edge).distinct().size == 2
    }

    private fun Body.angleAcross(edge: Edge, face: Face): Double =
        face.normalAt(edge.midpoint).distanceTo(facesOn(edge).single { it !== face }.normalAt(edge.midpoint))

    /** The fillet's faces, none meeting another face at a slight angle: smooth to within [SMOOTH], or a plain corner. */
    private fun filleted(edges: Body.() -> List<Edge>): List<Face> {
        val body = bored()
        val made = CutterChecks(body, "rim").carriedCuts(body.edges(), RADIUS, Tolerance.DEFAULT, trimmed = false).first()
        assertTrue(BodyCheck.findings(made).isEmpty())
        assertTrue(made.properties.volume < body.properties.volume)
        val blend = made.faces.filter { it.name.value.startsWith("rim[") }
        blend.forEach { face ->
            val slight = face.edges.map { made.angleAcross(it, face) }.filter { it > SMOOTH && it < SLIGHT }
            assertEquals(emptyList(), slight, "slight angles round ${face.name}")
        }
        return blend
    }

    @Test
    fun theBallOfTheRoundsPartEndsOnTheFlat() {
        val blend = filleted { lowerRim(onRound = true) }
        assertEquals(2, blend.count { it.surface is Torus }, "ends rolled on the flat")
    }

    @Test
    fun theWholeRimIsOneSmoothFillet() {
        val blend = filleted { lowerRim(onRound = true) + lowerRim(onRound = false) }
        assertEquals(1, blend.count { it.surface is Torus }, "the part rolled on the flat")
    }

    private companion object {
        const val ROUND = 2.0
        const val WIDE = 6.0
        const val HIGH = 4.0
        const val BORE = 1.0
        const val ASIDE = 0.5
        const val RADIUS = 0.3
        const val SMOOTH = 2e-3
        const val SLIGHT = 0.2
    }
}
