package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.splineBase
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val LONG = 20.0
private const val DEEP = 10.0
private const val HIGH = 8.0
private const val SLANT = 3.0
private const val RADIUS = 2.0

/** How far down the wall the elliptic face reaches. */
private const val TALL = 3.0

/** How many parabolas the file's fillet is fitted with across its quarter turn: each bends 4% less at its ends than the arc. */
private const val PIECES = 4

/**
 * A file's fillet written as a B-spline fitted to it, with no end square across it: the spline lies on the fillet to a
 * few ten-thousandths of a millimetre and bends up to 4% off its radius, and no arc tells the radius either. It is the
 * fillet of the ball that touches both its faces and passes through it.
 */
class FittedRoundReadTest {
    /** A plate whose ends lean from square, so that a fillet along its front edge ends in ellipses. */
    private val plate: Body = Solids.extrude(
        Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.LineTo(Vec2(LONG, 0.0)),
                    Segment.LineTo(Vec2(LONG - SLANT, DEEP)),
                    Segment.LineTo(Vec2(SLANT, DEEP)),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                ),
            ),
        ),
        Frame.WORLD,
        HIGH,
        "plate",
    ).orThrow()

    private val front: Edge = plate.edges.single { it.midpoint.distanceTo(Vec3(LONG / 2, 0.0, HIGH)) < 1e-9 }

    private fun filleted(radius: Double): Body = Blends.fillet(plate, listOf(front), radius, "round").orThrow()

    /** The fillet's quarter turn in [PIECES] parabolas, each touching the arc at its ends, run along x past both ends of the plate. */
    private fun fitted(): BSplineSurface {
        val step = PI / 2 / PIECES
        val across = (0..2 * PIECES).map { i ->
            val angle = i * step / 2
            val out = if (i % 2 == 0) RADIUS else RADIUS / cos(step / 2)
            Vec2(RADIUS - out * cos(angle), HIGH - RADIUS + out * sin(angle))
        }
        return BSplineSurface(
            2,
            1,
            listOf(0.0) + (0..PIECES).flatMap { listOf(it.toDouble(), it.toDouble()) } + PIECES.toDouble(),
            listOf(0.0, 0.0, 1.0, 1.0),
            across.map { (y, z) -> listOf(Vec3(-1.0, y, z), Vec3(LONG + 1.0, y, z)) },
        )
    }

    /** The plate with its fillet as the file writes it. */
    private val file: Body = filleted(RADIUS).let { body ->
        val spline = fitted()
        Body(
            body.faces.map { face ->
                if (face.surface !is Cylinder) return@map face
                val at = face.edges.first().midpoint
                Face(spline, (spline.normal(spline.parameters(at)) dot face.normalAt(at)) > 0.0, face.loops, face.name)
            },
        )
    }

    private val name = file.faces.single { it.surface is BSplineSurface }.name

    private fun volume(body: Body) = checkedProperties(body).volume

    @Test
    fun aFilletFittedLooselyWithNoSquareEndIsTheFilletOfTheBallThatTouchesItsFaces() {
        val round = Rounds.withSwept(file).single()
        assertEquals(name, round.face)
        assertNear(RADIUS, round.radius, 1e-6, "its radius")
        assertTrue(round.arc.convex, "it rounds an outside edge")
        assertEquals(listOf(name), Rounds.of(file).map { it.face }, "a move reads it too")
        assertNear(volume(plate), volume(Rounds.remove(file, setOf(name)).orThrow()), 1e-9, "taken off, the plate is sharp")
        listOf(RADIUS / 2, RADIUS * 1.5).forEach { radius ->
            assertNear(volume(filleted(radius)), volume(Rounds.resize(file, setOf(name), radius).orThrow()), 1e-9, "made again at $radius")
        }
    }

    /** [file] with the plate's top in two faces of one plane, parted across the middle of the fillet's rail, as some files write a wide face. */
    private fun partedTop(): Body {
        val top = file.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.5 }
        val rail = top.edges.single { edge -> file.facesOn(edge).any { it.name == name } }
        val ends = listOf(rail.startVertex, rail.endVertex)
        val back = top.edges.single { it.startVertex !in ends && it.endVertex !in ends }
        val halves = listOf(rail, back).associateWith { edge ->
            val middle = (edge.start + edge.end) / 2
            val vertex = Vertex(edge.curve.point(middle))
            Edge(edge.curve, edge.start, middle, edge.startVertex, vertex) to Edge(edge.curve, middle, edge.end, vertex, edge.endVertex)
        }
        val uses = { loop: Loop ->
            loop.coedges.flatMap { use ->
                val (one, other) = halves[use.edge] ?: return@flatMap listOf(use)
                listOf(Coedge(one, use.forward), Coedge(other, use.forward)).let { if (use.forward) it else it.reversed() }
            }
        }
        val (from, to) = listOf(rail, back).map { halves.getValue(it).first.endVertex }
        val across = (to.position - from.position).let { Edge(Line(from.position, it.normalized()), 0.0, it.length, from, to) }
        // Round the top from the middle of the rail to the middle of the back, and on from there.
        val round = uses(top.loops.single()).let { all ->
            val first = all.indexOfFirst { it.startVertex == from }
            all.drop(first) + all.take(first)
        }
        val turn = round.indexOfFirst { it.startVertex == to }
        val near = Face(top.surface, top.forward, listOf(Loop(round.take(turn) + Coedge(across, false))), FaceName("near"))
        val far = Face(top.surface, top.forward, listOf(Loop(round.drop(turn) + Coedge(across, true))), FaceName("far"))
        return Body(
            file.faces.flatMap { face ->
                if (face ===
                    top
                ) {
                    listOf(near, far)
                } else {
                    listOf(Face(face.surface, face.forward, face.loops.map { Loop(uses(it)) }, face.name))
                }
            },
        )
    }

    /** One of its sides in two faces of one plane, it rolls between the same two planes. */
    @Test
    fun aFilletIsReadBesideASideWrittenInTwoPieces() {
        val body = partedTop()
        assertEquals(file.properties.volume, body.properties.volume, 1e-9)
        val round = Rounds.withSwept(body).single()
        assertEquals(name, round.face)
        // Read through another place of the spline, which lies a few ten-thousandths off the fillet.
        assertNear(RADIUS, round.radius, 1e-3, "its radius")
        assertTrue(
            setOf(FaceName("near"), FaceName("far")) in listOf(round.sides.first, round.sides.second),
            "both pieces are one side: ${round.sides}",
        )
    }

    /** A face that runs smoothly into the two beside it along an ellipse, not an arc, is no fillet: no ball of one radius rolls along it. */
    @Test
    fun aFaceOfAnEllipticSectionIsNoFillet() {
        val (from, to) = Vec3(RADIUS, HIGH, 0.0) to Vec3(0.0, HIGH - TALL, 0.0)
        val ellipse = BSplineCurve(
            2,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(from, Vec3(0.0, HIGH, 0.0), to),
            listOf(1.0, cos(PI / 4), 1.0),
        )
        val outline = ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(LONG, 0.0)),
                Segment.LineTo(Vec2(LONG, HIGH)),
                Segment.LineTo(Vec2(RADIUS, HIGH)),
                Segment.CurveTo(Vec2(0.0, HIGH - TALL), ellipse),
                Segment.LineTo(Vec2(0.0, 0.0)),
            ),
        )
        val body = Solids.extrude(Profile(outline), Frame.WORLD, DEEP, "bar").orThrow()
        assertEquals(1, body.faces.count { it.surface.splineBase != null }, "the elliptic face")
        assertTrue(Rounds.withSwept(body).isEmpty())
    }
}
