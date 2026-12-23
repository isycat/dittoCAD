package dittocad.kernel

import dittocad.kernel.boolean.Arrangement
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.meeting
import dittocad.kernel.topology.over
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val LONG = 10.0
private const val DEEP = 6.0
private const val HIGH = 4.0
private const val TOOL = 3.0

/** How far the block's top front edge strays off its two faces, a fifth of a micron. */
private const val STRAY = 2e-4

/** The tool's low face rises along the edge by this slope, as the edge crosses it, and across the top by the other. */
private const val ALONG = 0.0057
private const val ACROSS = 0.002

/** How nearly the cut of the loose block takes what the cut of the true one does. */
private const val SAME_VOLUME = 1e-5

/** How far the second tool's face is turned off square to the edge, so the curve on the top crosses it a little askew. */
private const val ASKEW = 10.0 * PI / 180

/** A file's edge straying as a gear's flanks do, and where along x it splits it, a little past where the second tool crosses it. */
private const val WIDE_STRAY = 2.5e-3
private const val SPLIT = LONG / 2 + 4e-3

/** How nearly what a face grazing the loose edge takes measures as what it takes of the true one: the gap is its own. */
private const val TAKEN_ALIKE = 1e-3

/** A file's edge straying further than a micron, the finest size a fit is taken within. */
private const val LOOSER_STRAY = 1.5e-3

/** How steeply the third tool's face crosses the block's top, falling along the edge: 13 degrees, as a cowling's side crosses a coupler's root band. */
private const val SHALLOW = 13.0 * PI / 180

/** How far that block's top front edge strays above its top, lying on its front as an edge lies on a round tangent to the top. */
private const val BAND_STRAY = 2e-3

/** An edge straying little enough for the solid to be worked on at its fit, and the fourth tool's face, passing its crossing within that. */
private const val FINE_STRAY = 6e-4
private const val SLANTED = 32.0 * PI / 180

/** How much of the way from the edge to the curve that passes it a vertex set amid them stands off either, with a little to spare. */
private const val AMID = 0.55

/**
 * [block] with its edge along x at the top of its front moved [stray] out of both faces, or by [off], as a file's fitted edge lies;
 * where [split] is given, in two at that x.
 */
private fun loosened(block: Body, split: Double? = null, stray: Double = STRAY, off: Vec3 = Vec3(0.0, -stray, stray)): Body {
    val brow = block.edges.single { edge -> edge.midpoint.let { abs(it.y) < 1e-9 && abs(it.z - HIGH) < 1e-9 } }
    val line = brow.curve as Line
    val moved = Line(line.origin + off, line.direction)
    val pieces = split?.let { x ->
        val at = (x - line.origin.x) / line.direction.x
        val middle = Vertex(moved.point(at))
        listOf(Edge(moved, brow.start, at, brow.startVertex, middle), Edge(moved, at, brow.end, middle, brow.endVertex))
    } ?: listOf(Edge(moved, brow.start, brow.end, brow.startVertex, brow.endVertex))
    val retraced = { loop: Loop -> Loop(loop.coedges.flatMap { replaced(it, brow, pieces) }) }
    return Body(block.faces.map { Face(it.surface, it.forward, it.loops.map(retraced), it.name, it.origins) })
}

/** [use], or where it is of [brow], uses of [pieces] in the order it runs along them. */
private fun replaced(use: Coedge, brow: Edge, pieces: List<Edge>): List<Coedge> = when {
    use.edge !== brow -> listOf(use)
    use.forward -> pieces.map { Coedge(it, true) }
    else -> pieces.reversed().map { Coedge(it, false) }
}

/**
 * A tool's face all but level with a block's top crosses the block's loose top front edge at a third of a degree, as a
 * gear's tooth edge lies along the other gear's flank. The face crosses the top in a line from where it crosses the
 * edge's true corner, and the loose edge a fifth of a micron off its faces [STRAY] over the sine of that angle along it,
 * tens of microns away: the line was not stopped at the edge's crossing, which a curve was let pass only four times the
 * edge's stray off, and the cut was refused.
 */
class LooseEdgeCrossingTest {
    @Test
    fun aFaceGrazingALooseEdgeCutsWhereItCrossesIt() {
        val block = box(LONG, DEEP, HIGH)
        val corner = Vec3(LONG / 2, 0.0, HIGH)
        val normal = Vec3(ALONG, ACROSS, 1.0).normalized()
        val tool = box(LONG + 2 * TOOL, TOOL, TOOL, corner - Vec3(LONG / 2 + TOOL, TOOL / 2, 0.0))
            .transformed(Transform.rotation((Vec3.Z cross normal).normalized(), acos(normal.z), corner))
        val truly = MassProperties.of(Booleans.subtract(block, tool).orThrow()).volume
        val loosely = MassProperties.of(Booleans.subtract(loosened(block), tool).orThrow()).volume
        assertTrue(abs(truly - loosely) <= SAME_VOLUME * truly, "the loose block keeps $loosely of it, the true one $truly")
    }

    /**
     * The same face grazing an edge written [LOOSER_STRAY] off its faces, more than a micron: the cut stops that far off
     * the crossing, and the piece of the edge from there runs to the block's corner, which the file left as far off the
     * edge's curve as the edge strays. The corner is held as the file wrote it, not only the crossing: both cuts are made,
     * and each holds what it should either side of the face.
     */
    @Test
    fun aFaceGrazingAnEdgeLooserThanAMicronCutsWhereItCrossesIt() {
        val block = loosened(box(LONG, DEEP, HIGH), stray = LOOSER_STRAY)
        val corner = Vec3(LONG / 2, 0.0, HIGH)
        val normal = Vec3(ALONG, ACROSS, 1.0).normalized()
        val tool = box(LONG + 2 * TOOL, TOOL, TOOL, corner - Vec3(LONG / 2 + TOOL, TOOL / 2, 0.0))
            .transformed(Transform.rotation((Vec3.Z cross normal).normalized(), acos(normal.z), corner))
        val above = Vec3(LONG - 1.0, 0.5, HIGH - 0.01)
        val below = Vec3(LONG - 1.0, 0.5, HIGH - 0.05)
        val left = Booleans.subtract(block, tool).orThrow()
        val taken = Booleans.intersect(block, tool).orThrow()
        val where = { body: Body -> listOf(above, below).map { body.locate(it, Tolerance.DEFAULT) } }
        assertEquals(listOf(Containment.OUTSIDE, Containment.INSIDE), where(left), "what is left")
        assertEquals(listOf(Containment.INSIDE, Containment.OUTSIDE), where(taken), "what is taken")
    }

    /**
     * What the face grazing the loose edge takes measures as what it takes of the true block: the cut's vertex where the
     * face crosses the edge lies 0.12 mm off each curve that meets there, and each face summed only to its curves' ends
     * was left open by that gap, the whole measuring less than nothing.
     */
    @Test
    fun whatAFaceGrazingALooseEdgeTakesMeasuresAsItDoesOfTheTrueEdge() {
        val corner = Vec3(LONG / 2, 0.0, HIGH)
        val normal = Vec3(ALONG, ACROSS, 1.0).normalized()
        val tool = box(LONG + 2 * TOOL, TOOL, TOOL, corner - Vec3(LONG / 2 + TOOL, TOOL / 2, 0.0))
            .transformed(Transform.rotation((Vec3.Z cross normal).normalized(), acos(normal.z), corner))
        val truly = MassProperties.of(Booleans.intersect(box(LONG, DEEP, HIGH), tool).orThrow()).volume
        listOf(STRAY, LOOSER_STRAY).forEach { stray ->
            val loosely = MassProperties.of(Booleans.intersect(loosened(box(LONG, DEEP, HIGH), stray = stray), tool).orThrow()).volume
            assertTrue(abs(truly - loosely) <= TAKEN_ALIKE * truly, "with the edge $stray off, $loosely is taken, of the true one $truly")
        }
    }

    /**
     * A tool's face crossing the block's top at [SHALLOW], falling along the loose top front edge: the line where it meets
     * the top passes the edge's crossing as far off as the edge strays over the sine of that angle, further than four
     * times the stray (the edge lies on the front, as a round's edge lies on the round), and a line, unlike a traced
     * curve, was never asked whether the crossing lies on both its planes.
     * Not stopped there, the top's cut ran on into the front and was refused, as a cowling's side crossing a coupler's
     * root band beside the band's tangent round was. It stops there, and takes what it takes of the true edge.
     */
    @Test
    fun aFaceCrossingTheTopShallowlyStopsWhereItCrossesTheLooseEdge() {
        val corner = Vec3(LONG / 2, 0.0, HIGH)
        val tool = box(2 * TOOL, TOOL, TOOL, corner - Vec3(TOOL, TOOL / 2, 0.0)).transformed(Transform.rotation(Vec3.Y, SHALLOW, corner))
        val truly = MassProperties.of(Booleans.intersect(box(LONG, DEEP, HIGH), tool).orThrow()).volume
        val loosely = MassProperties.of(
            Booleans.intersect(loosened(box(LONG, DEEP, HIGH), off = Vec3(0.0, 0.0, BAND_STRAY)), tool).orThrow(),
        ).volume
        assertTrue(abs(truly - loosely) <= TAKEN_ALIKE * truly, "the loose block gives $loosely, the true one $truly")
    }

    /**
     * A tool's face crossing a file's loose edge all but square, beside where the file splits it: the curve passes the
     * crossing and the split's vertex both within the edge's reach, at one place on it, and a piece of it between the
     * two, shorter than the split lies off it, would end microns from where it runs. A gear's flank cut so was left a
     * sliver its region tracing took for a hole lying in no region. The curve stops at the crossing alone.
     */
    @Test
    fun aCurveCrossingALooseEdgeBesideItsSplitStopsOnlyWhereItCrosses() {
        val block = loosened(box(LONG, DEEP, HIGH), SPLIT, WIDE_STRAY)
        val corner = Vec3(LONG / 2, 0.0, HIGH)
        val tool = box(TOOL, TOOL, TOOL, Vec3(LONG / 2, -TOOL / 2, HIGH - TOOL / 2)).transformed(Transform.rotation(Vec3.Z, ASKEW, corner))
        val split = block.vertices.single { abs(it.position.x - SPLIT) < 1e-9 }
        val stopped = Arrangement(block, tool, Tolerance.DEFAULT.over(block, tool)).loosened
        assertTrue(split !in stopped, "a curve stopped ${stopped[split]} off the split beside its crossing")
    }

    /**
     * A tool's face crossing the top at a slant where its edge strays [FINE_STRAY] above it: the line where the two meet
     * passes the edge's crossing further off than the edge strays, though within the tolerance the solid's fit raises.
     * The corner stood on the edge, the whole gap from the line's end, and the cut left the solid looser than its file.
     * It stands amid the two, so the gap is shared between them.
     */
    @Test
    fun aCornerWithinTheRaisedToleranceStandsAmidTheEdgesThatMeetThere() {
        val corner = Vec3(LONG / 2, 0.0, HIGH)
        val block = loosened(box(LONG, DEEP, HIGH), off = Vec3(0.0, 0.0, FINE_STRAY))
        val tool = box(2 * TOOL, TOOL, TOOL, corner - Vec3(TOOL, TOOL / 2, 0.0)).transformed(Transform.rotation(Vec3.Y, SLANTED, corner))
        val passed = FINE_STRAY / sin(SLANTED)
        assertTrue(passed > block.fit && passed < Tolerance.DEFAULT.over(block, tool).linear, "the line passes $passed off")
        val cut = Booleans.subtract(block, tool).orThrow()
        val gaps = cut.edges.flatMap { edge ->
            listOf(edge.startVertex to edge.curve.point(edge.start), edge.endVertex to edge.curve.point(edge.end))
        }.filter { (vertex, _) -> vertex.position.distanceTo(corner) < 2 * passed }.map { (vertex, end) -> vertex.position.distanceTo(end) }
        assertTrue(gaps.isNotEmpty() && gaps.max() <= AMID * passed, "the corner stands ${gaps.maxOrNull()} off, of $passed")
    }

    private fun drill(rise: Double): Body {
        val foot = Vec3(-DEEP - LONG / 2, DEEP / 2, HIGH - sqrt(2.0) + rise)
        return cylinder(1.0, 1.0, Frame.fromZ(foot, Vec3.X + Vec3.Z, Vec3.Y))
    }

    private fun stock(distant: Int): Body {
        val plate = box(LONG, DEEP, HIGH, -Vec3.X * (LONG + DEEP), "plate")
        val loose = loosened(box(LONG, DEEP, HIGH, Vec3.ZERO, "fit"), off = Vec3.Z * FINE_STRAY)
        val others = (1..distant).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (LONG + DEEP * it), "far$it").faces }
        return Body(plate.faces + loose.faces + others)
    }

    @Test
    fun aTiltedRimBreakingThroughByLessThanTheFitCutsAnOpening() {
        val tool = drill(FINE_STRAY)
        val counts = listOf(10, 1_000).map { distant ->
            val block = stock(distant)
            assertTrue(Tolerance.DEFAULT.meeting(block, tool).linear > FINE_STRAY)
            val before = BooleanWork.pairs
            val result = Booleans.subtract(block, tool).orThrow()
            val work = BooleanWork.pairs - before
            val opening = result.facesAnswering(FaceName("plate.top")).single().loops.drop(1).single()
            val edges = opening.coedges.map(Coedge::edge)
            assertEquals(2, edges.size)
            val chord = edges.single { it.curve is Line }
            val arc = edges.single { it.curve is Ellipse }
            assertTrue(chord.midpoint.distanceTo(arc.midpoint) > Tolerance.DEFAULT.linear)
            assertTrue(BodyCheck.findingsSince(result, listOf(block, tool), Tolerance.DEFAULT).isEmpty())
            work
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aTiltedRimStoppingShortOfTheTopLeavesItWhole() {
        val block = stock(0)
        val tool = drill(-FINE_STRAY)
        val result = Booleans.subtract(block, tool).orThrow()
        assertEquals(1, result.facesAnswering(FaceName("plate.top")).single().loops.size)
        assertTrue(BodyCheck.findingsSince(result, listOf(block, tool), Tolerance.DEFAULT).isEmpty())
    }
}
