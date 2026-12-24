package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.LoneFillet
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.foldsOffset
import dittocad.kernel.geometry.splineBase
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val LONG = 30.0
private const val DEEP = 20.0
private const val HIGH = 10.0
private const val ROUND = 2.0
private const val UP = 1.5

/** How far a ball is moved itself. */
private const val BALL_MOVE = 0.05

private const val LEAN = 0.2

/** How far a shell's outer corner is set off from its inner one. */
private const val SET_OFF = 0.75

/** The most the patch is searched whole for a volume: 5, where each point of each edge took one, 106. */
private const val MOST_SEARCHES = 7L

/** The cubic pieces a file writes a quarter circle in. */
private const val PIECES = 4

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

    /**
     * [edge], a quarter of a circle about [centre], as the cubic a file fits to it between the same corners: in
     * [PIECES] pieces, as nearly as a file writes an arc (cut bench cup: 1e-7 of its radius).
     */
    private fun fitted(edge: Edge, centre: Vec3): Edge {
        val (from, to) = (edge.startVertex.position - centre) to (edge.endVertex.position - centre)
        val turn = acos((from dot to) / (from.length * to.length))
        val across = (to - from * ((from dot to) / (from dot from))).normalized() * from.length
        val at = { k: Int -> from * cos(turn * k / PIECES) + across * sin(turn * k / PIECES) }
        val reach = 4.0 / 3.0 * tan(turn / PIECES / 4)
        val points = listOf(centre + from) + (0 until PIECES).flatMap { k ->
            val (a, b) = at(k) to at(k + 1)
            val (ta, tb) = (across * cos(turn * k / PIECES) - from * sin(turn * k / PIECES)) to
                (across * cos(turn * (k + 1) / PIECES) - from * sin(turn * (k + 1) / PIECES))
            listOf(centre + a + ta * reach, centre + b - tb * reach, centre + b)
        }
        val knots = List(4) { 0.0 } + (1 until PIECES).flatMap { k -> List(3) { k.toDouble() } } + List(4) { PIECES.toDouble() }
        return BSplineCurve(3, knots, points).let { Edge(it, it.from, it.to, edge.startVertex, edge.endVertex) }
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

    /**
     * A round moved beside the ball a file wrote as a patch is the round made anew a size larger, with the rounds it
     * meets at the ball and the ball itself: the patch is that chain's ball, as a sphere is, though its edge with the
     * upright round is a B-spline (cut bench cup "solid 15.face43": its rounds and their corner patches stood still).
     */
    @Test
    fun aRoundMovedBesideABallAFileWroteAsAPatchTakesItsChainAndTheBall() {
        val block = block()
        val file = asAFileWritesIt(block)
        val patch = file.faces.single { it.surface is BSplineSurface }
        val upright = file.faces.single { round ->
            round.edges.any { it in patch.edges } && abs((round.surface as? Cylinder)?.frame?.z?.z ?: 0.0) > 0.5
        }.name
        val (sphered, patched) = listOf(block, file).map { Shells.moveFace(it, upright, -UP / 10).orThrow() }
        val ball = patched.faces.single { it.name == patch.name }
        assertTrue(ball.surface is Sphere, "the ball made anew is a sphere: ${ball.surface::class.simpleName}")
        val (asSphere, asPatch) = checkedProperties(sphered).volume to checkedProperties(patched).volume
        assertNear(asSphere, asPatch, 1e-6, "the block with its rounds made anew by its patch as by its sphere:")
        assertTrue(asPatch < checkedProperties(block).volume, "the rounds made larger take more of it")
    }

    /**
     * A ball at a corner whose faces do not meet square, moved itself, takes its chain to the radius whose ball's middle,
     * its point towards the corner, lies that much further out: as a sphere, as a file's patch, and as a patch set off
     * from another, which closes to a point (cut bench cup "solid 15.face117", "face68", and the rim corner patch
     * "face55": refused, the patch said to fold over itself at its point and the corner not square).
     */
    @Test
    fun aBallAtACornerNotSquareMovedItselfTakesItsChainWhateverItIsWrittenAs() {
        val block = block()
        val corner = Vec3(LONG + LEAN * HIGH, DEEP, HIGH)
        val towards = { body: Body -> body.faces.single { it.name == ballName(body) } }
        for (by in listOf(BALL_MOVE, -BALL_MOVE)) {
            val moved = listOf(block, asAFileWritesIt(block), asAFileWritesIt(block, SET_OFF)).map { body ->
                val made = Shells.moveFace(body, towards(body).name, by).orThrow()
                assertEquals(emptyList(), BodyCheck.findings(made).map { it.message }, "the ball moved $by is sound")
                made
            }
            val spheres = moved.map { (towards(it).surface as Sphere) }
            val reach = { sphere: Sphere -> corner.distanceTo(sphere.frame.origin) - sphere.radius }
            val was = (block.faces.single { it.surface is Sphere }.surface as Sphere).let(reach)
            spheres.forEach { assertNear(was - by, reach(it), 1e-9, "its middle moved $by out from the corner:") }
            val volumes = moved.map { checkedProperties(it).volume }
            volumes.drop(1).forEach { assertNear(volumes.first(), it, 1e-9, "the chain made anew alike from each:") }
        }
    }

    /**
     * A round taken off alone with a wall at the patch it runs into, which is left as the file wrote it: its two sides
     * run on to the edge they meet in, and the flat wall stands across them where the patch begins.
     */
    @Test
    fun aRoundTakenOffAloneEndsAtAWallWhereAFilesPatchBegins() {
        val block = block()
        val file = asAFileWritesIt(block)
        val patch = file.faces.single { it.surface is BSplineSurface }
        val centre = (block.faces.single { it.surface is Sphere }.surface as Sphere).frame.origin
        val round = file.faces.single { face -> abs((face.surface as? Cylinder)?.frame?.z?.x ?: 0.0) > 1 - 1e-9 }
        val rounds = Rounds.withSwept(file, Tolerance.DEFAULT).associateBy { it.face }
        val was = file.faces.map { it.name }
        val made = listOf(0, 1)
            .mapNotNull { end -> outcomeOf { LoneFillet(file, rounds, Tolerance.DEFAULT, walled = setOf(end)).removed(round) }.orNull() }
            .single { made -> made.faces.any { it.name !in was && it.edges.any { edge -> edge in patch.edges } } }
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(file), Tolerance.DEFAULT).map { it.message }, "taken off soundly")
        assertEquals(patch.surface, made.faces.single { it.name == patch.name }.surface, "the patch stays as it was")
        val wall = made.faces.single { it.name !in was }
        assertNear(1.0, wall.normalAt(wall.edges.first().midpoint) dot Vec3.X, 1e-9, "the wall faces the patch:")
        val corner = (1 - PI / 4) * ROUND * ROUND
        assertNear(corner, abs(wall.measure.area), 1e-6, "the wall is what the round left of the square corner:")
        val grown = MassProperties.of(made).volume - MassProperties.of(file).volume
        assertNear(corner * centre.x, grown, 1e-5, "the corner comes back as far as the patch:")
    }

    /** The ball's name in [body]: its sphere, or the file's patch written for it. */
    private fun ballName(body: Body) =
        body.faces.single { it.surface is Sphere || it.surface is BSplineSurface || it.surface is OffsetSurface }.name

    /** A file's ball patch closes to a point, where it has no normal of its own: moved a little either way, it folds nowhere. */
    @Test
    fun aBallPatchClosingToAPointMovedALittleFoldsNowhere() {
        val patch = asAFileWritesIt(block()).faces.single { it.surface is BSplineSurface }.surface as BSplineSurface
        assertTrue(listOf(BALL_MOVE, -BALL_MOVE).none { patch.foldsOffset(it) }, "a ball of $ROUND moved $BALL_MOVE does not fold")
        assertTrue(patch.foldsOffset(ROUND * 1.5) || patch.foldsOffset(-ROUND * 1.5), "moved in past its radius, it folds")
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
