package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.CoveredDrill
import dittocad.kernel.construct.OffsetMove
import dittocad.kernel.construct.ShellChecks
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.withCollars
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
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
import dittocad.kernel.topology.carriedBody
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClosingCollarsTest {
    private val radius = 3.0
    private val length = 12.0
    private val drill = 1.0
    private val thickness = 0.5
    private val fit = Tolerance.DEFAULT
    private val move = OffsetMove({ -thickness }, fit, closing = true)

    @Test
    fun aWrittenFilletClosesAlongWithItsTwoEnds() {
        val block = Solids.box(Vec3(length, length, length), "box").orThrow()
        val rounded = Blends.fillet(block, block.edges, 0.3, "round").orThrow()
        val face = rounded.faces.first { it.surface is Cylinder }
        val cylinder = face.surface as Cylinder
        val near = face.edges.map { it.midpoint }.reduce(Vec3::plus) / face.edges.size.toDouble()
        val surface = cylinder.written(near, -length, length, true)
        val written = Face(surface, face.forward, face.loops, face.name)
        val body = carriedBody(rounded, mapOf(face to listOf(written)), emptyList())
        val made = ShellChecks(thickness, fit).withCollars(body, emptyList(), move, "cut", thickness, fit)
        val side = length - 2 * thickness
        assertTrue(BodyCheck.findings(made).isEmpty())
        assertEquals(side * side * side, MassProperties.of(made).volume, fit.linear)
    }

    private fun shaft(): Body {
        val barrel = Solids.cylinder(radius, length, "stock").orThrow()
        val frame = Frame(Vec3(0.0, -length, length / 2), Vec3.Z, Vec3.X)
        val hole = Solids.cylinder(drill, 2 * length, "bit", frame).orThrow()
        return Booleans.subtract(barrel, hole).orThrow()
    }

    private fun split(): Body {
        val cut = shaft()
        val bore = cut.faces.single { it.surface is Cylinder && !it.forward }
        val tube = bore.surface as Cylinder
        val frame = tube.frame
        val middle = (Vec3(0.0, 0.0, length / 2) - frame.origin) dot frame.z
        val rings = bore.loops.sortedBy { (it.coedges.first().edge.midpoint - frame.origin) dot frame.z }
        fun edge(station: Double): Edge {
            val circle = Circle(frame.copy(origin = frame.origin + frame.z * station), drill)
            val vertex = Vertex(circle.point(0.0))
            return Edge(circle, 0.0, 2 * PI, vertex, vertex)
        }
        fun ring(edge: Edge, forward: Boolean) = Loop(listOf(Coedge(edge, forward)))
        val lo = edge(middle - drill)
        val hi = edge(middle + drill)
        val skin = tube.written(lo.midpoint, middle - radius, middle + radius, true)
        val lower = Face(skin, false, listOf(rings.first(), ring(lo, true)), FaceName("lower"))
        val upper = Face(skin, false, listOf(ring(hi, false), rings.last()), FaceName("upper"))
        val center = Face(tube, false, listOf(ring(lo, false), ring(hi, true)), bore.name)
        return carriedBody(cut, mapOf(bore to listOf(lower, center, upper)), emptyList())
    }

    // Orthogonal drill and shaft have rectangular common sections at each height.
    private fun removed(): Double {
        val r = radius - thickness
        val a = drill + thickness
        fun sum(n: Int) = (0 until n).sumOf { i ->
            val t = PI * (i + 0.5) / (2 * n)
            val h = a * sin(t)
            val side = a * cos(t)
            side * side * sqrt(r * r - h * h)
        } * (4 * PI / n)
        var pieces = 1
        var last = sum(pieces)
        while (true) {
            pieces *= 2
            val next = sum(pieces)
            if (abs(next - last) < fit.linear) return next
            last = next
        }
    }

    @Test
    fun theDrillReplacesBothWrittenRims() {
        val part = split()
        val seed = part.faces.first { it.surface is BSplineSurface }
        val through = assertNotNull(CoveredDrill(part, thickness, fit).found(seed, "cut"))
        val inner = ShellChecks(thickness, fit).hollow(through.capped, emptyList(), move, "cut")
        val cut = assertNotNull(through.drilled(inner))
        assertTrue(BodyCheck.findings(cut).isEmpty())
        val r = radius - thickness
        val stock = PI * r * r * (length - 2 * thickness)
        assertEquals(stock - removed(), MassProperties.of(cut).volume, fit.linear)
    }

    private fun visits(part: Body, count: Int): Int {
        val boxes = List(count) { i ->
            val at = Frame.WORLD.copy(origin = Vec3(length * (i + 1), 0.0, 0.0))
            Solids.box(Vec3(drill, drill, drill), "box$i", at).orThrow()
        }
        val body = Body(part.faces + boxes.flatMap { it.faces })
        val seed = part.faces.first { it.surface is BSplineSurface }
        var seen = 0
        val reader = CoveredDrill(body, thickness, fit) { face ->
            seen++
            body.facesBeside(face)
        }
        val through = assertNotNull(reader.found(seed, "cut"))
        assertTrue(boxes.all { box -> box.faces.all { through.capped.faceNamed(it.name) === it } })
        return seen
    }

    @Test
    fun readsOnlyBothRimsAndTheirNeighbours() {
        val part = split()
        val small = visits(part, 10)
        assertTrue(small > 0)
        assertEquals(small, visits(part, 1000))
    }

    @Test
    fun aSecondSolidInTheDrillIsNotRemoved() {
        val part = split()
        val plug = Solids.cylinder(drill / 2, length, "plug", Frame(Vec3(0.0, -length / 2, length / 2), Vec3.Z, Vec3.X)).orThrow()
        val body = Body(part.faces + plug.faces)
        val seed = part.faces.first { it.surface is BSplineSurface }
        assertNull(CoveredDrill(body, thickness, fit).found(seed, "cut"))
    }
}
