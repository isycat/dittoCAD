package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.BasisWork
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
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
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val PER_TURN = 20
private const val TURNS = 6
private const val PITCH = 1.25
private const val ROOT = 3.0
private const val CREST = 4.0
private const val BORE = 3.4
private const val WIDTH = 1.0
private const val START = 1.0
private const val BLOCK = 12.0
private const val HEIGHT = 11.0

/** Turns enough that the parameter along a flank spans hundreds of times the length the one across it does. */
private const val LONG = 14

/** What brings a cubic's control points at the angles of a circle out to it: the curve lies within a thousandth of the radius. */
private val SWELL = 3.0 / (2.0 + cos(2 * PI / PER_TURN))

/** The most cells the searches for the curves look at, a quarter above what they take. */
private const val CELLS = 23_800L

/** The most searches for a flank's nearest point, a quarter above the 21,690 taken: 74,553 before a curve's points kept parameters. */
private const val SEARCHES = 27_000L

/** The most turns of nearest points chased along slides, twice the 8 taken. */
private const val SLIDE_TURNS = 16L

/** The most times the flanks' functions are worked out at a parameter in the cut, a twentieth above the 693,303 taken: 842,368 before they were kept. */
private const val FILLS = 730_000L

private fun helix(radius: Double, lift: Double, turns: Int = TURNS): BSplineCurve = (PER_TURN * turns).let { pieces ->
    BSplineCurve(
        3,
        List(4) { 0.0 } + (1 until pieces).map { it.toDouble() / pieces } + List(4) { 1.0 },
        (0 until pieces + 3).map { i ->
            (2 * PI * i / PER_TURN).let { Vec3(radius * SWELL * cos(it), radius * SWELL * sin(it), lift + PITCH * i / PER_TURN) }
        },
    )
}

private fun ruled(from: BSplineCurve, to: BSplineCurve) =
    BSplineSurface(1, 3, listOf(0.0, 0.0, 1.0, 1.0), from.knots, listOf(from.points, to.points))

private fun line(from: Vertex, to: Vertex): Edge =
    (to.position - from.position).let { Edge(Line(from.position, it.normalized()), 0.0, it.length, from, to) }

private fun face(name: String, surface: Surface, same: Boolean, loop: List<Coedge>) =
    Face(surface, same, listOf(Loop(loop)), FaceName(name))

/**
 * A thread's ridge alone, of [turns]: two flanks ruled between helices, as a file gives a thread's, a band at their root
 * and two flat ends.
 */
internal fun threadRidge(turns: Int = TURNS): Body {
    val curves = listOf(helix(ROOT, START, turns), helix(ROOT, START + WIDTH, turns), helix(CREST, START + WIDTH / 2, turns))
    val (low, high, crest) = curves
    val starts = curves.map { Vertex(it.point(it.from)) }
    val ends = curves.map { Vertex(it.point(it.to)) }
    val (e0, e1, ec) = curves.indices.map { Edge(curves[it], curves[it].from, curves[it].to, starts[it], ends[it]) }
    val (s01, s0c, s1c) = listOf(line(starts[0], starts[1]), line(starts[0], starts[2]), line(starts[1], starts[2]))
    val (t01, t0c, t1c) = listOf(line(ends[0], ends[1]), line(ends[0], ends[2]), line(ends[1], ends[2]))
    val (on, back) = { edge: Edge -> Coedge(edge, true) } to { edge: Edge -> Coedge(edge, false) }
    val out = (ends[0].position - Vec3.Z * ends[0].position.z).normalized()
    return Body(
        listOf(
            face("under", ruled(low, crest), false, listOf(on(e0), on(t0c), back(ec), back(s0c))),
            face("over", ruled(high, crest), true, listOf(on(ec), back(t1c), back(e1), on(s1c))),
            face("root", ruled(low, high), true, listOf(back(e0), on(s01), on(e1), back(t01))),
            face("start", Plane(Frame(starts[0].position, Vec3.X, Vec3.Z)), true, listOf(on(s0c), back(s1c), back(s01))),
            face("end", Plane(Frame(ends[0].position, Vec3.Z, out)), true, listOf(on(t01), on(t1c), back(t0c))),
        ),
    )
}

/**
 * A thread whose flanks a file gives as ruled B-splines, in a bore between its root and its crest: the bore's cylinder
 * crosses each flank in a helix as long as the thread. A cylinder finds that curve over the flank's own parameters, as
 * a plane does, in a third of the cells a search of space took: a file's thread of twenty turns asked more cells than
 * are looked at, and its solid was refused against its bore's.
 */
class ThreadInBoreTest {
    @Test
    fun aThreadIsCutByItsBoreAlongEachFlank() {
        val ridge = threadRidge()
        assertEquals(emptyList(), BodyCheck.findings(ridge))
        val drill = cylinder(BORE, HEIGHT + 2.0, Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y))
        val block = Booleans.subtract(box(BLOCK, BLOCK, HEIGHT, Vec3(-BLOCK / 2, -BLOCK / 2, 0.0)), drill).orThrow()
        val flanks = ridge.faces.mapNotNull { it.surface as? BSplineSurface }.distinct()
        val (before, searched) = TracingWork.cells to flanks.sumOf { it.searches }
        val outer = Booleans.intersect(block, ridge).orThrow()
        val looked = TracingWork.cells - before
        val searches = flanks.sumOf { it.searches } - searched
        val inner = Booleans.intersect(drill, ridge).orThrow()
        listOf(outer, inner).forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
        val (whole, parts) = MassProperties.of(ridge).volume to listOf(outer, inner).sumOf { MassProperties.of(it).volume }
        assertTrue(abs(whole - parts) <= 1e-6 * whole, "the thread's two parts hold $parts of its $whole")
        assertTrue(looked <= CELLS, "the searches looked at $looked cells")
        assertTrue(searches <= SEARCHES, "the flanks' nearest points were searched for $searches times")
    }

    /**
     * Where a curve of the bore's passes a vertex of the thread off by more than the tolerance, whether it stops there is
     * told by the edges whose crossings slide along them that far: only a slide further than the tolerance may hold it,
     * the furthest first, and a chase of nearest points that comes back to where it started ends there. Every slide
     * there was chased its twenty-four turns: 192 turns, 8 now.
     */
    @Test
    fun aThreadIsCutByItsBoreChasingFewSlides() {
        val ridge = threadRidge()
        val drill = cylinder(BORE, HEIGHT + 2.0, Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y))
        val block = Booleans.subtract(box(BLOCK, BLOCK, HEIGHT, Vec3(-BLOCK / 2, -BLOCK / 2, 0.0)), drill).orThrow()
        val before = BooleanWork.slideTurns
        Booleans.intersect(block, ridge).orThrow()
        Booleans.intersect(drill, ridge).orThrow()
        val turns = BooleanWork.slideTurns - before
        assertTrue(turns <= SLIDE_TURNS, "the slides were chased for $turns turns")
    }

    /**
     * The block's cut asks the flanks' points along lines of one parameter, the other held: the functions at a parameter
     * asked twice running are kept, not worked out again for each point.
     */
    @Test
    fun aThreadIsCutByItsBoreWorkingEachParameterOnce() {
        val ridge = threadRidge()
        val drill = cylinder(BORE, HEIGHT + 2.0, Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y))
        val block = Booleans.subtract(box(BLOCK, BLOCK, HEIGHT, Vec3(-BLOCK / 2, -BLOCK / 2, 0.0)), drill).orThrow()
        val before = BasisWork.filled
        Booleans.intersect(block, ridge).orThrow()
        val filled = BasisWork.filled - before
        assertTrue(filled <= FILLS, "the functions were worked out $filled times")
    }

    /**
     * A bore a file gives in two halves meets a long thread's flank in an arc each turn. The seed of each arc is stepped
     * to by the shortest way on the flank: the shortest in its parameters ran turns away along it, further the longer
     * the thread, and of fourteen turns no arc was found.
     */
    @Test
    fun aBoreInHalvesMeetsALongFlankOnceEachTurn() {
        val flank = ruled(helix(ROOT, START, LONG), helix(CREST, START + WIDTH / 2, LONG))
        val half = Aabb(Vec3(-BLOCK / 2, -BLOCK / 2, 0.0), Vec3(0.0, BLOCK / 2, START + PITCH * LONG + 2.0))
        val found = assertIs<SurfaceIntersection.Curves>(intersect(Cylinder(Frame.WORLD, BORE), flank, Tolerance.DEFAULT, half))
        val lengths = found.curves.map { assertIs<IntersectionCurve>(it).knots.last() }
        assertEquals(LONG, lengths.size, "arcs of lengths $lengths")
        assertTrue(lengths.all { it > PI * BORE }, "arcs of lengths $lengths")
    }
}
