package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.splineBase
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertTrue

private const val LONG = 30.0
private const val DEEP = 20.0
private const val HIGH = 10.0
private const val ROUND = 2.0
private const val UP = 1.5

private const val LEAN = 0.2

/** How far a shell's outer corner is set off from its inner one. */
private const val SET_OFF = 0.75

/** The most the patch is searched whole for a volume: 5, where each point of each edge took one, 106. */
private const val MOST_SEARCHES = 7L

/** How far along its tangent a cubic's middle points stand for a quarter of a circle of radius one. */
private const val QUARTER = 0.5522847498307936

private val ONE_PIECE = List(4) { 0.0 } + List(4) { 1.0 }

/**
 * The ball where three rounds of one radius meet, as a file writes it: a B-spline patch closing to a point, a few
 * thousandths of its radius off the ball, its edges great circles of it, one of them a B-spline too. A face moved
 * beside it takes its rounds and the ball with them as it does a sphere's, and the ball is made anew as the sphere it
 * is (cut bench cup "solid 15.face91": its floor went nowhere, 9 s to say so, each corner's patch 0.005 mm off a ball
 * of 3; now 75 ms).
 */
class BallPatchMoveTest {
    /** A block whose +x wall leans out, the three edges at its top corner on +y rounded [ROUND], a ball where they meet. */
    private fun block(): Body {
        val block = Solids.extrude(
            Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(LONG, 0.0), Vec2(LONG + LEAN * HIGH, HIGH), Vec2(0.0, HIGH))),
            Frame(Vec3(0.0, DEEP, 0.0), Vec3.X, Vec3.Z),
            DEEP,
            "a",
        ).orThrow()
        val corner = block.vertices.maxBy { it.position.x + it.position.y + it.position.z }
        return Blends.fillet(block, block.edges.filter { it.startVertex === corner || it.endVertex === corner }, ROUND, "r").orThrow()
    }

    /** The points of a cubic for the arc of a circle of radius one from [from] to [to], ways from its centre a radius long. */
    private fun arc(from: Vec3, to: Vec3): List<Vec3> {
        val reach = 4.0 / 3.0 * tan(acos(from dot to) / 4)
        val (leaving, arriving) = (to - from * (from dot to)).normalized() to (from - to * (from dot to)).normalized()
        return listOf(from, from + leaving * reach, to + arriving * reach, to)
    }

    /**
     * The piece of the ball of [radius] about [centre] between the arc from [from] to [to] and [pole], square to both:
     * cubic each way, each line across it a quarter circle from the arc up to [pole], where it closes.
     */
    private fun patch(centre: Vec3, from: Vec3, to: Vec3, pole: Vec3, radius: Double): BSplineSurface {
        val up = arc(Vec3.X, Vec3.Y)
        val net = arc(from, to).map { out -> up.map { centre + (out * it.x + pole * it.y) * radius } }
        return BSplineSurface(3, 3, ONE_PIECE, ONE_PIECE, net)
    }

    /** [edge], a quarter of a circle about [centre], as the cubic a file fits to it between the same corners. */
    private fun fitted(edge: Edge, centre: Vec3): Edge {
        val (from, to) = edge.startVertex.position to edge.endVertex.position
        val points = listOf(from, from + (to - centre) * QUARTER, to + (from - centre) * QUARTER, to)
        return BSplineCurve(3, ONE_PIECE, points).let { Edge(it, it.from, it.to, edge.startVertex, edge.endVertex) }
    }

    /**
     * [body] with its ball written as a file's patch facing in, and the ball's edge with the upright round as a
     * B-spline: the patch itself, or one of a ball [setOff] larger set off to it.
     */
    private fun asAFileWritesIt(body: Body, setOff: Double = 0.0): Body {
        val ball = body.faces.single { it.surface is Sphere }
        val centre = (ball.surface as Sphere).frame.origin
        val upright = body.faces.single { round ->
            round.edges.any { it in ball.edges } && abs((round.surface as? Cylinder)?.frame?.z?.z ?: 0.0) > 0.5
        }
        val edge = ball.edges.single { it in upright.edges }
        val cubic = fitted(edge, centre)
        val rewritten = { face: Face, surface: Surface, forward: Boolean ->
            val loops = face.loops.map { loop -> Loop(loop.coedges.map { if (it.edge === edge) Coedge(cubic, it.forward) else it }) }
            Face(surface, forward, loops, face.name)
        }
        // Written the way round that turns its normal to its centre: the face holds the body on its other side.
        val corners = ball.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct().map { (it.position - centre).normalized() }
        val (pole, others) = corners.sortedByDescending { it.y }.let { it.first() to it.drop(1) }
        val patch = listOf(others, others.reversed()).map { (from, to) -> patch(centre, from, to, pole, ROUND + setOff) }
            .first { (it.normal(Vec2(0.5, 0.5)) dot (it.point(Vec2(0.5, 0.5)) - centre)) < 0.0 }
        val written: Surface = if (setOff == 0.0) patch else OffsetSurface(patch, setOff)
        return Body(
            body.faces.map { face ->
                when {
                    face === ball -> rewritten(face, written, false)
                    face === upright -> rewritten(face, face.surface, face.forward)
                    else -> face
                }
            },
        )
    }

    @Test
    fun aFaceMovedBesideABallAFileWroteAsAPatchTakesTheBallWithItsRounds() {
        val block = block()
        val file = asAFileWritesIt(block)
        val patch = file.faces.single { it.surface is BSplineSurface }
        val middle = patch.surface.point(Vec2(0.5, 0.5))
        val centre = (block.faces.single { it.surface is Sphere }.surface as Sphere).frame.origin
        assertTrue((patch.normalAt(middle) dot (middle - centre)) > 0.0, "the patch holds the body on its centre's side")
        val off = abs(patch.surface.point(Vec2(0.25, 0.25)).distanceTo(centre) - ROUND)
        assertTrue(off in 1e-4..ROUND * 5e-3, "the patch lies a little off its ball: $off")
        val top = block.faces.filter { it.surface is Plane }.maxBy { it.bounds.center.z }.name
        val (sphered, patched) = listOf(block, file).map { Shells.moveFace(it, top, UP).orThrow() }
        val ball = patched.faces.single { it.name == patch.name }
        val gone = centre + Vec3(LEAN, 0.0, 1.0) * UP
        assertNear(gone, (ball.surface as Sphere).frame.origin, 1e-9, "the ball made anew is a sphere, its centre gone up with the top:")
        val (asSphere, asPatch) = checkedProperties(sphered).volume to checkedProperties(patched).volume
        assertNear(asSphere, asPatch, 1e-9, "the block grown by its patch as by its sphere:")
        assertTrue(asPatch > checkedProperties(block).volume + UP * LONG * (DEEP - ROUND), "it has grown")
    }

    /** The outside of a shell's corner a file writes as the inner corner's patch set off (cut bench cup "solid 15.face128"). */
    @Test
    fun aBallAFileWroteAsAPatchSetOffFromAnotherIsMadeAnewAsItsSphere() {
        val block = block()
        val file = asAFileWritesIt(block, SET_OFF)
        val patch = file.faces.single { it.surface is OffsetSurface }
        val centre = (block.faces.single { it.surface is Sphere }.surface as Sphere).frame.origin
        val off = abs(patch.surface.point(Vec2(0.25, 0.25)).distanceTo(centre) - ROUND)
        assertTrue(off in 1e-5..ROUND * 5e-3, "the patch set off lies a little off its ball: $off")
        val top = block.faces.filter { it.surface is Plane }.maxBy { it.bounds.center.z }.name
        val (sphered, patched) = listOf(block, file).map { Shells.moveFace(it, top, UP).orThrow() }
        val ball = patched.faces.single { it.name == patch.name }
        val gone = centre + Vec3(LEAN, 0.0, 1.0) * UP
        assertNear(gone, (ball.surface as Sphere).frame.origin, 1e-9, "the ball made anew is a sphere, its centre gone up with the top:")
        val (asSphere, asPatch) = checkedProperties(sphered).volume to checkedProperties(patched).volume
        assertNear(asSphere, asPatch, 1e-9, "the block grown by its patch as by its sphere:")
    }

    /**
     * The volume of a solid with such a patch searches the patch's whole spread once for each of its edges: each point
     * an edge is summed at is found from the one before it. Every point was searched for whole, two thirds of the three
     * seconds the volume of the cut bench's bottle took after each cut (106 searches here).
     */
    @Test
    fun theVolumeOfASolidWithAPatchSetOffSearchesThePatchOnceAnEdge() {
        val file = asAFileWritesIt(block(), SET_OFF)
        val patch = file.faces.single { it.surface is OffsetSurface }
        val base = patch.surface.splineBase!!
        val before = base.searches
        val volume = MassProperties.of(file).volume
        val searched = base.searches - before
        assertNear(checkedProperties(block()).volume, volume, 1e-3, "the block's volume by its patch:")
        assertTrue(searched <= MOST_SEARCHES, "$searched searches of the whole patch for a volume")
    }
}
