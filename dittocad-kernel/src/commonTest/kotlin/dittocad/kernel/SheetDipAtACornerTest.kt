package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.test.Test

private const val SIDE = 2.0
private const val TOP = 10.0
private val CUBIC = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0)

/**
 * The floor of the block, z = (y - x/2)(y - 2x) + (x³ + y³)/2 over x and y from 0 to [SIDE], in Bézier form: it
 * touches z = 0 at the corner at the origin, and dips below it in a loop that leaves that corner and comes back to it.
 */
private val FLOOR = listOf(
    listOf(0.0, 0.0, 4.0 / 3, 8.0),
    listOf(0.0, -10.0 / 9, -8.0 / 9, 14.0 / 3),
    listOf(4.0 / 3, -8.0 / 9, -16.0 / 9, 8.0 / 3),
    listOf(8.0, 14.0 / 3, 8.0 / 3, 6.0),
)

/**
 * How far below the edge along the front the floor's net sags at its first inner point: as a file's surface strays from
 * the edge drawn on it, so that the floor's border dips below the plate a little way from the corner.
 */
private const val SAG = 1e-4

/** How far, as a share of its span each way, the floor's surface reaches on past its edges at the corner. */
private const val REACH = 1e-4

/** The point of the cubic with control [points] at the parameters [at] together: its blossom, a control point of it over any span. */
private fun blossom(points: List<Vec3>, at: List<Double>): Vec3 = at.fold(points) { level, u ->
    level.zipWithNext { a, b -> a * (1 - u) + b * u }
}.single()

/** The volume of the floor's dip below z = 0, sagged as it is: the integral of -z over where it is negative, summed finely. */
private const val DIP = 7.0315e-4

private fun face(name: String, surface: Surface, forward: Boolean, vararg coedges: Coedge) =
    Face(surface, forward, listOf(Loop(coedges.toList())), FaceName(name))

private fun on(edge: Edge) = Coedge(edge, true)

private fun back(edge: Edge) = Coedge(edge, false)

private fun line(from: Vertex, to: Vertex) =
    (to.position - from.position).let { Edge(Line(from.position, it.normalized()), 0.0, it.length, from, to) }

private fun curve(from: Vertex, to: Vertex, points: List<Vec3>) = BSplineCurve(3, CUBIC, points).let { Edge(it, it.from, it.to, from, to) }

/**
 * A block standing on a spline floor that touches a plate's top at one of its corners and dips through it in a loop
 * from that corner. The floor's edges either side of the corner only touch the plate there, and the loop where the floor
 * meets the plate's top leaves the corner and comes back to end on the floor's surface just past the corner, where the
 * floor's border dips below the plate beside the front edge, which only touches the plate: it stops at the corner at
 * both ends, so the dip is cut out. Stopped only where it leaves, it cut nothing.
 */
class SheetDipAtACornerTest {
    private fun block(): Body {
        val net = (0..3).map { i -> (0..3).map { j -> Vec3(SIDE * i / 3, SIDE * j / 3, FLOOR[i][j]) } }
        val low = { i: Int, j: Int -> Vertex(net[3 * i][3 * j]) }
        val (c00, c20, c22, c02) = listOf(low(0, 0), low(1, 0), low(1, 1), low(0, 1))
        val high = { v: Vertex -> Vertex(Vec3(v.position.x, v.position.y, TOP)) }
        val (t00, t20, t22, t02) = listOf(high(c00), high(c20), high(c22), high(c02))
        val bx0 = curve(c00, c02, net[0])
        val bx2 = curve(c20, c22, net[3])
        val by0 = curve(c00, c20, net.map { it[0] })
        val by2 = curve(c02, c22, net.map { it[3] })
        val (p00, p20, p22, p02) = listOf(line(c00, t00), line(c20, t20), line(c22, t22), line(c02, t02))
        val (ty0, tx2, ty2, tx0) = listOf(line(t00, t20), line(t20, t22), line(t02, t22), line(t00, t02))
        // The floor's surface reaches on past its edges either side of the corner, as a file's surfaces do.
        val onPast = { row: List<Vec3> -> (0..3).map { k -> blossom(row, List(3 - k) { -REACH } + List(k) { 1.0 }) } }
        val alongY = net.map(onPast)
        val carried = (0..3).map { j -> onPast(alongY.map { it[j] }) }.let { across -> (0..3).map { i -> across.map { it[i] } } }
        val sagged = carried.mapIndexed { i, row -> row.mapIndexed { j, p -> if (i == 1 && j == 0) p - Vec3.Z * SAG else p } }
        val floor = BSplineSurface(3, 3, CUBIC, CUBIC, sagged)
        return Body(
            listOf(
                face("floor", floor, false, on(bx0), on(by2), back(bx2), back(by0)),
                face("top", Plane(Frame(t00.position, Vec3.X, Vec3.Y)), true, on(ty0), on(tx2), back(ty2), back(tx0)),
                face("front", Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Z)), true, on(by0), on(p20), back(ty0), back(p00)),
                face("right", Plane(Frame(Vec3(SIDE, 0.0, 0.0), Vec3.Y, Vec3.Z)), true, on(bx2), on(p22), back(tx2), back(p20)),
                face("back", Plane(Frame(Vec3(0.0, SIDE, 0.0), Vec3.Z, Vec3.X)), true, back(by2), on(p02), on(ty2), back(p22)),
                face("left", Plane(Frame(Vec3.ZERO, Vec3.Z, Vec3.Y)), true, back(bx0), on(p00), on(tx0), back(p02)),
            ),
        )
    }

    @Test
    fun theDipThroughAPlateFromTheCornerIsCutOut() {
        val block = block()
        val plate = box(SIDE + 2, SIDE + 2, 3.0, Vec3(-1.0, -1.0, -3.0))
        val common = Booleans.intersect(block, plate).orThrow()
        assertNear(1.0, MassProperties.of(common).volume / DIP, 1e-3, "the dip below the plate's top, to its true volume:")
    }
}
