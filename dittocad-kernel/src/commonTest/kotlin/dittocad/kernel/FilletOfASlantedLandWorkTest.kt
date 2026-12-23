package dittocad.kernel

import dittocad.kernel.blend.Section
import dittocad.kernel.blend.SectionCut
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A round bar cut off aslant, with grooves down its side so close that the lands between them are a tenth of a
 * millimetre wide. The rim of one land, a piece of the slanted top's ellipse, is filleted far wider than the land. The
 * cut's ends stand in the next lands. Only a straight edge's cut and a round one's go on past their ends, so nothing
 * is made again for this one: counted here are the Booleans of the one fillet's cut.
 */
class FilletOfASlantedLandWorkTest {
    private fun bar(): Body {
        val round = Solids.cylinder(RADIUS, HEIGHT, "bar").orThrow()
        val lean = Vec3(cos(SLANT), 0.0, sin(SLANT))
        val across = Vec3(0.0, 1.0, 0.0)
        val off = Solids.box(
            Vec3(BLOCK, BLOCK, BLOCK),
            "top",
            Frame(Vec3(0.0, 0.0, SIDE) - (lean + across) * (BLOCK / 2), lean, across),
        ).orThrow()
        val slanted = Booleans.subtract(round, off).orThrow()
        return (0 until GROOVES).fold(slanted) { cut, index ->
            val at = PI / 2 + (index - (GROOVES - 1) / 2.0) * 2 * PI / PITCHES
            val foot = Vec3(cos(at), sin(at), 0.0) * (RADIUS + OUT) - Vec3.Z
            val groove = Solids.cylinder(GROOVE, HEIGHT + 2.0, "groove$index", Frame(foot, Vec3.X, Vec3.Y)).orThrow()
            Booleans.subtract(cut, groove).orThrow()
        }
    }

    /** The rim of the land between the two middle grooves. */
    private fun land(body: Body): Edge = body.edges.filter { edge ->
        edge.curve is Ellipse && body.facesOn(edge).all { it.name.value.startsWith("bar") || it.name.value.startsWith("top") }
    }.minBy { it.midpoint.distanceTo(Vec3(0.0, RADIUS, SIDE)) }

    @Test
    fun aCutThatCannotGoOnPastItsEndsIsMadeOnce() {
        val body = bar()
        val edge = land(body)
        val before = BooleanWork.runs
        checkNotNull(SectionCut.of(body, listOf(edge), Section.Round(FILLET), "f", Tolerance.DEFAULT)).result()
        assertEquals(RUNS, BooleanWork.runs - before, "Booleans for one land's fillet")
    }

    private companion object {
        const val RADIUS = 5.0
        const val HEIGHT = 3.0
        const val SIDE = 1.5
        const val SLANT = 0.3
        const val BLOCK = 40.0
        const val GROOVE = 0.2
        const val OUT = 0.1

        /** Grooves this far apart round the bar leave lands a tenth of a millimetre wide; four of them are cut. */
        const val PITCHES = 72
        const val GROOVES = 4
        const val FILLET = 0.4
        const val RUNS = 1L
    }
}
