package dittocad.kernel

import dittocad.kernel.blend.Section
import dittocad.kernel.blend.SectionCut
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A knurled knob: a round body with a bevelled top, grooves cut down its side so close that the lands between them are
 * a tenth of a millimetre wide. The rim of one land, between the bevel and the side, is filleted far wider than the
 * land and than a groove. The cut's ends stand in the next lands, and carried on round the rim's circle past the last
 * groove it stops in the solid again at every reach: the cuts that would stop inside are not made. Counted here are
 * the Booleans of the one fillet's cut.
 */
class FilletOfAKnurlLandWorkTest {
    private fun knob(): Body {
        val outline = listOf(
            Vec2(0.0, 0.0),
            Vec2(RADIUS, 0.0),
            Vec2(RADIUS, SIDE),
            Vec2(RADIUS - BEVEL, SIDE + BEVEL),
            Vec2(
                0.0,
                SIDE + BEVEL,
            ),
        )
        val round = Solids.revolve(
            Profile.polygon(outline),
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "knob",
        )
        return (0 until GROOVES).fold(round.orThrow()) { cut, index ->
            val at = (index - (GROOVES - 1) / 2.0) * 2 * PI / PITCHES
            val foot = Vec3(cos(at), sin(at), 0.0) * (RADIUS + OUT) - Vec3.Z
            val groove = Solids.cylinder(GROOVE, SIDE + BEVEL + 2.0, "groove$index", Frame(foot, Vec3.X, Vec3.Y)).orThrow()
            Booleans.subtract(cut, groove).orThrow()
        }
    }

    /** The rim of the land between the two middle grooves. */
    private fun land(body: Body): Edge = body.edges.filter { edge ->
        edge.curve is Circle && body.facesOn(edge).any { it.surface is Cone } &&
            body.facesOn(edge).any { it.name.value.startsWith("knob") && it.surface !is Cone }
    }.minBy { it.midpoint.distanceTo(Vec3(RADIUS, 0.0, SIDE)) }

    @Test
    fun theCutIsNotCarriedOnToWhereItWouldStopInTheSolidAgain() {
        val body = knob()
        val edge = land(body)
        val before = BooleanWork.runs
        checkNotNull(SectionCut.of(body, listOf(edge), Section.Round(FILLET), "f", Tolerance.DEFAULT)).result()
        val runs = BooleanWork.runs - before
        assertTrue(runs <= MOST_RUNS, "$runs Booleans for one land's fillet")
    }

    private companion object {
        const val RADIUS = 5.0
        const val SIDE = 0.7
        const val BEVEL = 0.15
        const val GROOVE = 0.2
        const val OUT = 0.1

        /** Grooves this far apart round the knob leave lands a tenth of a millimetre wide; four of them are cut. */
        const val PITCHES = 72
        const val GROOVES = 4
        const val FILLET = 0.4

        /** The cut, and the cut made again held to the faces at the land's ends; carried on round the rim it was made five times more. */
        const val MOST_RUNS = 2L
    }
}
