package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

private const val BORE = 6.0
private const val OUTSIDE = 20.0
private const val HIGH = 8.0
private const val ROUND = 1.0
private const val DRAFT = PI / 180
private const val APART = 3.7
private const val STEP = 0.5
private const val PULLS = 20

/**
 * Owner's report: the Wabeco round plate's top ("Plateau rond", face 123 of Extrusion3) pulled 5 mm where the plate is
 * placed in its assembly was refused, though pulled where the file draws it, it moved. Its counterbores widen upwards
 * and are rounded at the rim, the cone and the round each in two halves, so the round is made anew beside the cone and
 * a corner of it lies where the halves' seams meet. The middle lines of the round's two halves are one circle; turned
 * into place, their centres came out a rounding error apart, which was taken for two circles side by side, and the
 * corner was put where that error pointed.
 */
class PlacedCounterborePullTest {
    /** A ring about the y axis whose bore widens upwards by [DRAFT], its rim rounded [ROUND], the cone and round in halves. */
    private fun ring(): Body {
        val centre = Vec2(BORE + (ROUND + (HIGH - ROUND) * sin(DRAFT)) / cos(DRAFT), HIGH - ROUND)
        val foot = Vec2(centre.x - ROUND * cos(DRAFT), centre.y + ROUND * sin(DRAFT))
        val section = ProfileLoop.Path(
            Vec2(BORE, 0.0),
            listOf(
                Segment.LineTo(Vec2(OUTSIDE, 0.0)),
                Segment.LineTo(Vec2(OUTSIDE, HIGH)),
                Segment.LineTo(Vec2(centre.x, HIGH)),
                Segment.ArcTo(foot, centre, counterclockwise = true),
                Segment.LineTo(Vec2(BORE, 0.0)),
            ),
        )
        val whole = Solids.revolve(Profile(section), Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "ring").orThrow()
        return halved(whole, whole.faces.filter { it.surface is Torus || it.surface is Cone })
    }

    /** Where the file's assembly places the plate. */
    private val placing = Transform(
        Vec3(-0.30619124822194393, -0.17364817766692475, 0.9359985202473583),
        Vec3(0.9504378061448449, -3.400058012914542E-16, 0.3109147417710753),
        Vec3(-0.0539897783183294, 0.9848077530122091, 0.1650417930228023),
        Vec3(-9.116529327513529, -17.50000000000021, 200.70240703314096),
    )

    /**
     * The rim's round deleted, either half of it: both halves come off and the bore's wall goes on up to the top in a
     * sharp rim, the wall staying though it is a cone that ends on the round at its widest. A cone was taken to close
     * with a fillet it ended on so, as a chamfer's turn does round a rounded upright; one the fillet runs smoothly
     * into is a face the fillet rounds. On the reference plate this kept the top from being pushed in past its
     * counterbores, whose rim rounds come off for the move.
     */
    @Test
    fun theRimsRoundInHalvesComesOffTheDraftedBore() {
        val ring = ring()
        val sharp = Profile(
            ProfileLoop.Path(
                Vec2(BORE, 0.0),
                listOf(
                    Segment.LineTo(Vec2(OUTSIDE, 0.0)),
                    Segment.LineTo(Vec2(OUTSIDE, HIGH)),
                    Segment.LineTo(Vec2(BORE + HIGH * tan(DRAFT), HIGH)),
                    Segment.LineTo(Vec2(BORE, 0.0)),
                ),
            ),
        )
        val wanted = MassProperties.of(Solids.revolve(sharp, Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "sharp").orThrow())
        val halves = ring.faces.filter { it.surface is Torus }
        assertEquals(2, halves.size, "the round in halves: ${ring.faces.map { it.name.value }}")
        halves.forEach { half ->
            val left = Heals.deleteFaces(ring, setOf(half.name)).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(left).map { it.message }, "without ${half.name}: the check")
            assertEquals(ring.faces.size - halves.size, left.faces.size, "without ${half.name}: ${left.faces.map { it.name.value }}")
            assertNear(wanted.volume, MassProperties.of(left).volume, what = "without ${half.name}: the ring with a sharp rim,")
        }
    }

    @Test
    fun theTopPulledWherePlacedMovesAsWhereDrawn() {
        val drawn = ring()
        val placed = drawn.transformed(placing)
        val top = drawn.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).y > 0.0 }.name
        (1..PULLS).map { it * STEP }.forEach { by ->
            val moved = Shells.moveFace(placed, top, by).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "the top pulled $by: the check")
            assertNear(
                MassProperties.of(Shells.moveFace(drawn, top, by).orThrow()).volume,
                MassProperties.of(moved).volume,
                what = "the top pulled $by: its volume placed and where drawn",
            )
        }
        assertMovesBack(placed, top, PULLS * STEP / 2, Shells.moveFace(placed, top, PULLS * STEP / 2).orThrow(), near = 1e-6)
    }
}

/**
 * [body] with each of [faces], a face of revolution between two circles round the y axis, in two halves split along the
 * plane of the x and y axes, as a file writes such faces: each circle in two arcs, a seam from each arc's end to the
 * other circle, and the second half on a surface of its own ([turnedHalf]).
 */
private fun halved(body: Body, faces: List<Face>): Body {
    val rims = faces.flatMap { it.edges }.distinct()
    val ends = rims.associateWith { rim ->
        val circle = rim.curve as Circle
        listOf(1.0, -1.0).map { side ->
            val at = circle.point(circle.parameter(circle.frame.origin + Vec3.X * side))
            if (at.distanceTo(rim.startVertex.position) < 1e-9) rim.startVertex else Vertex(at)
        }
    }
    val arcs = rims.associateWith { rim ->
        val (from, to) = ends.getValue(rim)
        val start = rim.curve.parameter(from.position)
        val middle = rim.curve.parameter(to.position).let { if (it <= start) it + 2 * PI else it }
        Edge(rim.curve, start, middle, from, to) to Edge(rim.curve, middle, start + 2 * PI, to, from)
    }
    val split = { coedge: Coedge ->
        arcs[coedge.edge]?.let { (first, second) ->
            (if (coedge.forward) listOf(first, second) else listOf(second, first)).map { Coedge(it, coedge.forward) }
        } ?: listOf(coedge)
    }
    val pieces = faces.flatMap { face ->
        val (one, other) = face.loops.map { it.coedges.single().edge }
        val seams = ends.getValue(one).zip(ends.getValue(other)).map { (from, to) -> seam(face, from, to) }
        val around = face.loops.flatMap { it.coedges }.flatMap(split)
        val across = ends.getValue(one).zip(ends.getValue(other)).flatMap { (a, b) -> listOf(a to b, b to a) }.toMap()
        val seamFrom = { from: Vertex ->
            seams.single { it.startVertex === from || it.endVertex === from }.let { Coedge(it, it.startVertex === from) }
        }
        around.filter { it.edge in arcs.getValue(one).toList() }.zip(listOf("a", "b")).map { (first, tag) ->
            val second = around.single { it.startVertex === across.getValue(first.endVertex) }
            val name = FaceName("${face.name.value}.$tag")
            val loop = Loop(listOf(first, seamFrom(first.endVertex), second, seamFrom(second.endVertex)))
            Face(if (tag == "a") face.surface else turnedHalf(face.surface), face.forward, listOf(loop), name, setOf(name))
        }
    }
    val others = body.faces.filter { it !in faces }.map { face ->
        Face(face.surface, face.forward, face.loops.map { loop -> Loop(loop.coedges.flatMap(split)) }, face.name, face.origins)
    }
    val halved = Body(others + pieces)
    assertEquals(emptyList(), BodyCheck.findings(halved).map { it.message }, "the halved solid is sound")
    return halved
}

/** The seam along [face], a cone or a torus about the y axis, from [from] to [to], at one turn round the axis. */
private fun seam(face: Face, from: Vertex, to: Vertex): Edge {
    val surface = face.surface
    val (curve, end) = if (surface is Torus) {
        val out = (from.position - surface.frame.origin).let { it - surface.frame.z * (it dot surface.frame.z) }.normalized()
        val middle = surface.frame.origin + out * surface.major
        val x = (from.position - middle).normalized()
        val y = (to.position - middle).let { it - x * (it dot x) }.normalized()
        Circle(Frame(middle, x, y), surface.minor) to (to.position - middle).let { atan2(it dot y, it dot x) }
    } else {
        val rise = to.position - from.position
        Line(from.position, rise.normalized()) to rise.length
    }
    return Edge(curve as Curve, 0.0, end, from, to)
}

/** [surface] placed from half a turn round its axis, and a cone from [APART] further along it: the same surface written anew. */
private fun turnedHalf(surface: Surface): Surface = when (surface) {
    is Torus -> surface.copy(frame = surface.frame.copy(x = -surface.frame.x, y = -surface.frame.y))
    is Cone -> surface.copy(
        frame = surface.frame.copy(origin = surface.frame.origin + surface.frame.z * APART, x = -surface.frame.x, y = -surface.frame.y),
        radius = surface.radius + surface.slope * APART,
    )
    else -> surface
}
