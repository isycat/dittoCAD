package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A fillet along the foot of a groove that runs out of a round bar at both ends, its ball larger than the groove is deep or wide. */
class FilletFillsAShallowGrooveTest {
    @Test
    fun theBarsOwnFaceEndsTheFillet() {
        val body = groovedBar()
        val foot = body.edges
            .filter { edge -> body.facesOn(edge).all { it.name.value.startsWith("groove") } }
            .minBy { it.midpoint.y }
        val covered = body.facesOn(foot).map { it.name }
        val filled = Blends.filletMade(body, listOf(foot), RADIUS, "f").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(filled).map { it.message })
        assertEquals(body.faces.size - covered.size + 1, filled.faces.size, filled.faces.joinToString { it.name.value })
        assertTrue(covered.none { filled.faceNamed(it) != null }, "the ball passes over the floor and the flank whole")
        assertEquals(expected(), filled.properties.volume - body.properties.volume, 1e-5)
    }

    /** A bar along y with a groove across it, its floor and flanks splines drawn along arcs about an axis off the bar's. */
    private fun groovedBar(): Body {
        val bar = Solids.cylinder(BAR, 4.0, "bar", Frame(Vec3(OFF, -2.0, 0.0), Vec3.Z, Vec3.X)).orThrow()
        val floor = Solids.extrude(Profile(over(FLOOR)), square(-WIDTH / 2), WIDTH, "groove").orThrow()
        val groove = listOf(-1.0, 1.0).fold(floor) { tool, way ->
            val sections = listOf(FLOOR to WIDTH / 2, BAR + 1.0 to WIDTH / 2 + (BAR + 1.0 - FLOOR) * LEAN)
                .map { (out, along) -> LoftSection.Planar(Profile(over(out)), square(way * along)) }
            Booleans.union(tool, Solids.loft(sections, "groove$way", ruled = true).orThrow()).orThrow()
        }
        return Booleans.subtract(bar, groove).orThrow()
    }

    private fun square(along: Double) = Frame(Vec3(0.0, along, 0.0), Vec3.Z, Vec3.X)

    /** What lies past the arc of radius [out] about the groove's axis, the arc written as a spline. */
    private fun over(out: Double): ProfileLoop {
        val arc = hermitesThrough(
            listOf({ t: Double -> Vec3(sin(t), cos(t), 0.0) * out } to { t: Double -> Vec3(cos(t), -sin(t), 0.0) * out }),
            -TURN,
            TURN,
            1e-7,
        ).single()
        val (from, to) = listOf(-TURN, TURN).map { Vec2(arc.point(it).x, arc.point(it).y) }
        val corners = listOf(Vec2(to.x, 2 * BAR), Vec2(from.x, 2 * BAR), from)
        return ProfileLoop.Path(from, listOf(Segment.CurveTo(to, arc)) + corners.map(Segment::LineTo))
    }

    /** What lies under the ball at each distance from the groove's axis, from flank to ball or flank, all round to the bar's face. */
    private fun expected(): Double {
        val steps = 100_000
        val deep = BAR + OFF - FLOOR
        val foot = RADIUS * tan((PI / 2 - atan(LEAN)) / 2)
        return (0 until steps).sumOf { step ->
            val height = deep * (step + 0.5) / steps
            val out = FLOOR + height
            val wide = height * LEAN + minOf(WIDTH + height * LEAN, foot - sqrt(RADIUS * RADIUS - (RADIUS - height) * (RADIUS - height)))
            wide * out * 2 * acos((out * out + OFF * OFF - BAR * BAR) / (2 * OFF * out)) * deep / steps
        }
    }

    private companion object {
        const val BAR = 3.0
        const val OFF = 0.5
        const val FLOOR = 3.26
        const val WIDTH = 0.15
        const val RADIUS = 0.5
        const val TURN = 1.2

        /** How far a flank leans out for each unit it rises: 30 degrees. */
        val LEAN = 1 / sqrt(3.0)
    }
}
