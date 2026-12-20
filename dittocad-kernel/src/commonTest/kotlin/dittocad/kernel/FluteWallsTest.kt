package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.FlankStrip
import dittocad.kernel.construct.FlankStrips
import dittocad.kernel.construct.FluteWalls
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.wrapped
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
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FluteWallsTest {
    private val shaft = 10.0
    private val depth = 5.0
    private val cutter = 0.3
    private val distance = shaft + cutter / 2
    private val wall = 0.5
    private val fit = Tolerance.DEFAULT

    private fun blank(inset: Double): Body {
        val radius = shaft - inset
        val top = 8.0 - inset
        val bevel = 17.5 - sqrt(2.0) * inset
        val section = listOf(Vec2(0.0, inset), Vec2(radius, inset), Vec2(radius, bevel - radius), Vec2(bevel - top, top), Vec2(0.0, top))
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(Profile.polygon(section), Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, 2 * PI, "stock").orThrow()
    }

    private fun grooved(): Body {
        val u = cutter / sqrt(2.0)
        val start = Vec2(distance - u, u)
        val center = Vec2(distance, 0.0)
        val outline = ProfileLoop.Path(
            start,
            listOf(
                Segment.ArcTo(Vec2(start.x, -u), center, true),
                Segment.LineTo(Vec2(start.x + 1.0, -u - 1.0)),
                Segment.LineTo(Vec2(start.x + 1.0, u + 1.0)),
                Segment.LineTo(start),
            ),
        )
        val frame = Frame(Vec3.Z * depth, Vec3.Y, -Vec3.X)
        val slot = Solids.extrude(Profile(outline), frame, 4.0, "flute").orThrow()
        return Booleans.subtract(blank(0.0), slot).orThrow()
    }

    private fun split(edge: Edge, at: Vertex): List<Edge> {
        val parameter = edge.curve.parameter(at.position)
        val middle = edge.curve.period?.let { wrapped(parameter, edge.start, it) } ?: parameter
        assertTrue(edge.start < middle && middle < edge.end)
        assertTrue(edge.curve.point(middle).distanceTo(at.position) <= fit.linear)
        return listOf(
            Edge(edge.curve, edge.start, middle, edge.startVertex, at),
            Edge(edge.curve, middle, edge.end, at, edge.endVertex),
        )
    }

    private fun divided(): Body {
        val stock = grooved()
        val roll = stock.faces.single { it.surface is Cylinder && !it.forward }
        val cap = roll.edges.single { edge -> stock.facesOn(edge).any { it.surface is Cone } }
        val floor = roll.edges.single { it !== cap && it.curve !is Line }
        val radial = Vec3(-cutter * 3 / 5, distance - cutter * 4 / 5, 0.0)
        val low = Vertex(radial + Vec3.Z * depth)
        val high = Vertex(radial + Vec3.Z * (17.5 - radial.length))
        val seam = Edge(Line(low.position, Vec3.Z), 0.0, high.position.z - depth, low, high)
        val parts = mapOf(floor to split(floor, low), cap to split(cap, high))
        val faces = stock.faces.flatMap { face ->
            val loops = face.loops.map { loop -> Loop(loop.coedges.flatMap { expand(it, parts) }) }
            if (face === roll) divided(roll, loops.single().coedges, seam) else listOf(face.withLoops(loops))
        }
        return Body(faces).also { assertTrue(BodyCheck.findings(it).isEmpty()) }
    }

    private fun expand(use: Coedge, parts: Map<Edge, List<Edge>>): List<Coedge> {
        val edges = parts[use.edge] ?: return listOf(use)
        return (if (use.forward) edges else edges.asReversed()).map { Coedge(it, use.forward) }
    }

    private fun divided(roll: Face, uses: List<Coedge>, seam: Edge): List<Face> {
        val start = uses.indexOfFirst { it.startVertex === seam.startVertex }
        val path = uses.drop(start) + uses.take(start)
        val end = path.indexOfFirst { it.startVertex === seam.endVertex }
        val first = Loop(path.take(end) + Coedge(seam, false))
        val last = Loop(path.drop(end) + Coedge(seam, true))
        return listOf(roll.withLoops(listOf(first)), Face(roll.surface, false, listOf(last), FaceName("second")))
    }

    private fun cavity(depth: Double): Double {
        val frame = Frame(Vec3(0.0, distance, depth), Vec3.Y, -Vec3.X)
        val slot = Solids.cylinder(cutter + wall, 4.0, "flute", frame).orThrow()
        return MassProperties.of(Booleans.subtract(blank(wall), slot).orThrow()).volume
    }

    private fun hollowed(body: Body, opening: Face): Double {
        val made = Shells.shell(body, wall, setOf(opening.name), "shell", fit).orThrow()
        assertTrue(BodyCheck.findings(made).isEmpty())
        return MassProperties.of(body).volume - MassProperties.of(made).volume
    }

    private fun lens(): Double {
        val a = shaft - wall
        val b = cutter + wall
        val x = (distance * distance + a * a - b * b) / (2 * distance)
        return a * a * acos(x / a) + b * b * acos((distance - x) / b) - distance * sqrt(a * a - x * x)
    }

    @Test
    fun theHollowTouchesOnlyTheRoundPartOfTheWidenedFlute() {
        val body = grooved()
        val roll = body.faces.single { it.surface is Cylinder && !it.forward }
        val planes = body.facesBeside(roll).filter { it.surface is Plane }
        val side = planes.first { abs(it.normalAt(it.edges.first().midpoint).z) <= fit.angular }
        val floor = planes.single { abs(it.normalAt(it.edges.first().midpoint).z) > fit.angular }
        val atFloor = hollowed(body, floor)
        val atSide = hollowed(body, side)
        assertEquals(cavity(depth), atFloor, fit.linear)
        assertEquals(cavity(depth - wall), atSide, fit.linear)
        assertEquals(lens() * wall, atFloor - atSide, fit.linear)
        assertNull(FluteWalls(body, fit).hollow(side.name, wall / 10, "shallower"))
    }

    @Test
    fun aFlutePartedOnTheSideThatClosesStillLeavesOneRound() {
        val body = divided()
        val rolls = body.faces.filter { it.surface is Cylinder && !it.forward }
        assertEquals(2, rolls.size)
        val sides = rolls.flatMap(body::facesBeside).filter {
            it.surface is Plane && abs(it.normalAt(it.edges.first().midpoint).z) <= fit.angular
        }
        val expected = cavity(depth - wall)
        assertEquals(2, sides.size)
        sides.forEach { side -> assertEquals(expected, hollowed(body, side), fit.linear) }
    }

    @Test
    fun aFlankThatRemainsStopsTheSearchAtItsOwnNeighbours() {
        val stock = grooved()
        val roll = stock.faces.single { it.surface is Cylinder && !it.forward }
        val slot = stock.facesBeside(roll).first { it.surface is Plane && abs(it.normalAt(it.edges.first().midpoint).z) <= fit.angular }
        fun lookedAt(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(20.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(stock.faces + others.flatMap { it.faces })
            var read = 0
            val change = FluteWalls(group, fit) {
                group.facesBeside(it).also { faces -> read += faces.size }
            }.hollow(slot.name, wall / 10, "shallower")
            assertNull(change)
            return read
        }
        assertEquals(stock.facesBeside(slot).size, lookedAt(10))
        assertEquals(stock.facesBeside(slot).size, lookedAt(1000))
    }

    @Test
    fun onlyStripEndsAndTheirRailsAreJoined() {
        val stock = grooved()
        val roll = stock.faces.single { it.surface is Cylinder && !it.forward }
        val sides = stock.facesBeside(roll).filter { it.surface is Plane && abs(it.normalAt(it.edges.first().midpoint).z) <= fit.angular }
        val strips = sides.map { side ->
            val outside = side.edges.single { edge -> stock.facesOn(edge).any { it.surface is Cylinder && it.forward } }
            FlankStrip(listOf(side), outside, side.edges.single { it in roll.edges })
        }
        fun lookedAt(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(20.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(stock.faces + others.flatMap { it.faces })
            var read = 0
            val change = FlankStrips(group, strips) { edge ->
                group.facesOn(edge).also { faces -> read += faces.size }
            }
            val clipped = assertNotNull(change.closed())
            assertEquals(group.faces.size - sides.size, clipped.faces.size)
            assertTrue(clipped.faceNamed(others.last().faces.last().name) === others.last().faces.last())
            return read
        }
        val touched = lookedAt(10)
        assertTrue(touched > 0)
        assertEquals(touched, lookedAt(1000))
    }

    @Test
    fun theHollowOnlyFollowsTheConnectedStock() {
        val stock = grooved()
        val roll = stock.faces.single { it.surface is Cylinder && !it.forward }
        val slot = stock.facesBeside(roll).first { it.surface is Plane && abs(it.normalAt(it.edges.first().midpoint).z) <= fit.angular }
        val other = box(4.0, 4.0, 4.0, Vec3(20.0, 0.0, 0.0), "other")
        val group = Body(stock.faces + other.faces)
        val made = Shells.shell(group, wall, setOf(slot.name), "shell", fit).orThrow()
        assertTrue(BodyCheck.findings(made).isEmpty())
        assertTrue(other.faces.all { made.faceNamed(it.name) === it })
        assertEquals(3, made.shells.size)
        assertEquals(cavity(depth - wall), MassProperties.of(group).volume - MassProperties.of(made).volume, fit.linear)
    }
}
