package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.BallAnew
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.written
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val ROUND = 2.0

/** How far the part line between the round's two pieces leans from square across it: thirty degrees. */
private const val LEAN = PI / 6

/** How far inside its circle a file wrote each rim of a ball's patch: as loosely as cut bench cup "solid 15" laid its corner patches' rims. */
private const val SAG = 7e-5

/**
 * The most whole searches of the round's pieces' surfaces reading the rounds takes: 217 on 2026-12-02, 252 before each
 * face kept its normal at each edge's middle, 330 before each radius and normal was found once.
 */
private const val FIRST_SEARCHES = 220L

/**
 * A file's rounds where they are no arcs to read: a round written as a B-spline in two pieces parted along a line that
 * leans across it, each piece ending at that line and at a ball, as a file writes the round between a cup's flared rim
 * and a wall (cut bench cup "solid 15", faces 54 and 56); and a ball written as a B-spline patch whose rims sag inside
 * their circles as loosely as the file laid them on it (its corner patches). The pieces are read by how they roll
 * between their faces, the patch as the ball it is, and all are one chain with the rounds they meet.
 */
class RolledRoundPiecesTest {
    /** A block with the three edges at its top corner rounded [ROUND], a ball where they meet. */
    private val block: Body = run {
        val block = box(30.0, 20.0, 10.0)
        val corner = block.vertices.maxBy { it.position.x + it.position.y + it.position.z }
        Blends.fillet(block, block.edges.filter { it.startVertex === corner || it.endVertex === corner }, ROUND, "r").orThrow()
    }

    private val ball: Face = block.faces.single { it.surface is Sphere }

    /** The round along x, between the block's top and its side at y = 20. */
    private val alongX: Face = block.faces.single { abs((it.surface as? Cylinder)?.frame?.z?.x ?: 0.0) > 0.5 }

    private val rounds: Set<FaceName> = block.faces.filter { it.surface is Cylinder || it.surface is Sphere }.mapTo(HashSet()) { it.name }

    @Test
    fun aRoundInTwoPiecesPartedAtASlantIsOneWithTheRoundsItMeetsAndComesOffWhole() {
        val (file, other) = inTwoPieces(block)
        val found = Rounds.withSwept(file)
        val chain = rounds + other
        listOf(alongX.name, other).forEach { piece ->
            val round = assertNotNull(found.firstOrNull { it.face == piece }, "$piece is a round")
            assertEquals(chain, round.chain, "$piece's chain")
            assertNear(ROUND, round.radius, 1e-6, "$piece's radius")
        }
        val sharp = Rounds.remove(file, setOf(other)).orThrow()
        assertEquals(6, sharp.faces.size, "the block's faces, sharp again")
        assertNear(30.0 * 20.0 * 10.0, checkedProperties(sharp).volume, 1e-9, "the sharp block's volume")
    }

    @Test
    fun aBallPatchWhoseRimsSagAsLooselyAsTheFileLaidThemIsTheBall() {
        val file = withLooseBall(block)
        val patch = file.faces.single { it.name == ball.name }
        val sphere = assertNotNull(BallAnew.sphereOf(patch), "the patch is read as a ball")
        assertNear(ROUND, sphere.radius, 1e-3, "the ball's radius")
        Rounds.withSwept(file).filter { it.face in rounds }.forEach { assertEquals(rounds, it.chain, "${it.face}'s chain") }
    }

    /**
     * [body] with [alongX] written as a B-spline and parted in two along the line where a plane leaning [LEAN] from
     * square across it cuts it, halfway along: the piece toward the ball keeps the round's name. Also the other's name.
     */
    @Test
    fun aRoundReadByHowItRollsIsReadOnceAmongTheSameFaces() {
        val (file, _) = inTwoPieces(block)
        val surfaces = file.faces.mapNotNull { it.surface as? BSplineSurface }.distinct()
        val searches = { surfaces.sumOf { it.searches } }
        val searched = { found: () -> Unit ->
            val before = searches()
            found()
            searches() - before
        }
        val first = searched { Rounds.withSwept(file) }
        assertTrue(first in 1..FIRST_SEARCHES, "the pieces' surfaces searched $first times to read the rounds first")
        assertEquals(0L, searched { Rounds.withSwept(file) }, "searches to read the same body's rounds again, as each step of a move asks")
    }

    private fun inTwoPieces(body: Body): Pair<Body, FaceName> {
        val cylinder = alongX.surface as Cylinder
        val axis = cylinder.frame.z
        val along = alongX.edges.flatMap { listOf(it.startVertex, it.endVertex) }.map { (it.position - cylinder.frame.origin) dot axis }
        val middle = cylinder.frame.origin + axis * ((along.min() + along.max()) / 2.0)
        val across = Vec3(0.0, 1.0, 0.0)
        val leaning = (axis * cos(LEAN) + (axis cross across) * sin(LEAN)).normalized()
        val major = (leaning cross across).normalized()
        val seamCurve = Ellipse(Frame(middle, major, across), ROUND / cos(LEAN), ROUND)
        val rails = alongX.edges.filter { it.curve is Line }
        // Each rail parted where the plane through the middle, square to [leaning], crosses it.
        val parted = rails.associateWith { rail ->
            val line = rail.curve as Line
            val t = ((middle - line.origin) dot leaning) / (line.direction dot leaning)
            Vertex(line.point(t)) to t
        }
        val pieces = parted.mapValues { (rail, at) ->
            Edge(rail.curve, rail.start, at.second, rail.startVertex, at.first) to
                Edge(rail.curve, at.second, rail.end, at.first, rail.endVertex)
        }
        val (fromVertex, toVertex) = parted.values.map { it.first }.sortedByDescending { it.position.z }
        assertTrue(abs(tan(LEAN)) > 0.1 && abs(fromVertex.position.x - toVertex.position.x) > 0.5, "the part line leans across the round")
        // The quarter of the ellipse across the round, the short way between the rails.
        val (t1, t2) = seamCurve.parameter(fromVertex.position) to seamCurve.parameter(toVertex.position)
        val turn = (t2 - t1).let { it - 2 * PI * kotlin.math.round(it / (2 * PI)) }
        val seam = if (turn >
            0.0
        ) {
            Edge(seamCurve, t1, t1 + turn, fromVertex, toVertex)
        } else {
            Edge(seamCurve, t2, t2 - turn, toVertex, fromVertex)
        }
        val splitLoops = { face: Face -> partedLoops(face, pieces) }
        val round = splitLoops(alongX).single().coedges
        val atFrom = round.indexOfFirst { it.endVertex === fromVertex }
        val atTo = round.indexOfFirst { it.endVertex === toVertex }
        val between = { from: Int, to: Int ->
            generateSequence((from + 1) % round.size) { (it + 1) % round.size }.takeWhile {
                it !=
                    (to + 1) % round.size
            }.map(round::get).toList()
        }
        val one = between(atFrom, atTo) + Coedge(seam, seam.startVertex === toVertex)
        val two = between(round, atTo, atFrom) + Coedge(seam, seam.startVertex === fromVertex)
        return withPieces(body, one to two, splitLoops, cylinder, along)
    }

    /** [face]'s loops with each edge of [pieces] in the two it is parted into, run the way it ran. */
    private fun partedLoops(face: Face, pieces: Map<Edge, Pair<Edge, Edge>>): List<Loop> = face.loops.map { loop ->
        Loop(
            loop.coedges.flatMap { use ->
                pieces[use.edge]?.let { (first, second) ->
                    if (use.forward) {
                        listOf(
                            Coedge(first, true),
                            Coedge(second, true),
                        )
                    } else {
                        listOf(Coedge(second, false), Coedge(first, false))
                    }
                } ?: listOf(use)
            },
        )
    }

    /** The uses of [round], a loop, after the one at [from] up to the one at [to], round the loop. */
    private fun between(round: List<Coedge>, from: Int, to: Int): List<Coedge> = generateSequence((from + 1) % round.size) {
        (it + 1) % round.size
    }.takeWhile { it != (to + 1) % round.size }.map(round::get).toList()

    /** [body] with [alongX]'s place taken by [one] and [two], and every other face's loops [parted]. */
    private fun withPieces(
        body: Body,
        loops: Pair<List<Coedge>, List<Coedge>>,
        partedLoops: (Face) -> List<Loop>,
        cylinder: Cylinder,
        along: List<Double>,
    ): Pair<Body, FaceName> {
        val (one, two) = loops
        // A file writes each piece as a B-spline of its own.
        val written = { reach: Double -> cylinder.written(alongX.bounds.center, along.min() - reach, along.max() + reach, alongX.forward) }
        val towardBall = listOf(one, two).single { loop -> loop.any { it.edge in ball.edges } }
        val other = FaceName(alongX.name.value + "+")
        val faces = body.faces.flatMap { face ->
            when (face) {
                alongX -> listOf(
                    Face(written(1.0), true, listOf(Loop(towardBall)), face.name),
                    Face(written(2.0), true, listOf(Loop(if (towardBall === one) two else one)), other),
                )
                else -> listOf(Face(face.surface, face.forward, partedLoops(face), face.name))
            }
        }
        return Body(faces) to other
    }

    /** [body] with [ball] written as a B-spline patch of its sphere, each of its rims a spline sagging [SAG] inside its circle. */
    private fun withLooseBall(body: Body): Body {
        val sphere = ball.surface as Sphere
        val middle = (ball.edges.map { it.midpoint }.reduce(Vec3::plus) / ball.edges.size.toDouble() - sphere.frame.origin).normalized()
        val written = sphereAsBSpline(sphere.frame.origin, sphere.radius, middle * -1.0)
        val sagged = ball.edges.associateWith { edge ->
            val circle = edge.curve as Circle
            Edge(sagging(circle, edge.startVertex.position, edge.endVertex.position), 0.0, 1.0, edge.startVertex, edge.endVertex)
        }
        val swapped = { face: Face -> face.loops.map { loop -> Loop(loop.coedges.map { Coedge(sagged[it.edge] ?: it.edge, it.forward) }) } }
        val at = ball.edges.first().midpoint
        return Body(
            body.faces.map { face ->
                when {
                    face === ball -> Face(
                        written,
                        (written.normal(written.parameters(at)) dot face.normalAt(at)) > 0.0,
                        swapped(face),
                        face.name,
                    )
                    face.edges.any { it in sagged } -> Face(face.surface, face.forward, swapped(face), face.name)
                    else -> face
                }
            },
        )
    }

    /** The arc [circle] from [from] to [to] as a rational quadratic, its middle drawn [SAG] toward the centre. */
    private fun sagging(circle: Circle, from: Vec3, to: Vec3): BSplineCurve {
        val centre = circle.frame.origin
        val half = acos(((from - centre).normalized() dot (to - centre).normalized()).coerceIn(-1.0, 1.0)) / 2
        val middle = ((from - centre) + (to - centre)).normalized()
        val weight = cos(half)
        val drawn = centre + middle * (circle.radius / weight - SAG * (1 + weight) / weight)
        return BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), listOf(from, drawn, to), listOf(1.0, weight, 1.0))
    }
}

/** The sphere about [centre] of [radius] as a rational B-spline of degree 2 each way, its seam where [seam] points from the centre. */
private fun sphereAsBSpline(centre: Vec3, radius: Double, seam: Vec3): BSplineSurface {
    val x = seam.normalized()
    val y = x.anyPerpendicular()
    val z = x cross y
    val half = sqrt(0.5)
    val round = listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0, -1.0 to -1.0, 0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0)
    val profile = listOf(0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0)
    val roundWeights = List(round.size) { if (it % 2 == 0) 1.0 else half }
    val profileWeights = List(profile.size) { if (it % 2 == 0) 1.0 else half }
    return BSplineSurface(
        2,
        2,
        listOf(0.0, 0.0, 0.0, 0.25, 0.25, 0.5, 0.5, 0.75, 0.75, 1.0, 1.0, 1.0),
        listOf(0.0, 0.0, 0.0, 0.5, 0.5, 1.0, 1.0, 1.0),
        round.map { (a, b) -> profile.map { (out, up) -> centre + (x * (out * a) + y * (out * b) + z * up) * radius } },
        roundWeights.map { a -> profileWeights.map { b -> a * b } },
    )
}
