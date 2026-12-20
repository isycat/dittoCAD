package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.StrokeBoundary
import dittocad.kernel.construct.StrokeEnvelope
import dittocad.kernel.construct.Traced
import dittocad.kernel.construct.WallStroke
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecessWallsTest {
    private val width = 0.5
    private val radius = 5.0
    private val bore = radius + width
    private val outer = 10.0
    private val height = 4.0
    private val end = 6.5
    private val start = 5.1
    private val half = 0.15
    private val depth = 0.05
    private val fit = Tolerance.DEFAULT
    private val centre = Vec2(0.0, 0.0)
    private val circle = Traced.Round(centre, bore)

    private fun parabola(a: Vec3, b: Vec3, c: Vec3) = BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), listOf(a, b, c))

    @Test
    fun aStraightRunCutsOffAtTheChordAcrossTheWidenedBore() {
        val line = Line(Vec3.ZERO, Vec3.X)
        val edge = Edge(line, 0.0, end, Vertex(Vec3.ZERO), Vertex(Vec3.X * end))
        val outline = StrokeEnvelope(Frame.WORLD, width, fit)
        val path = assertNotNull(outline.path(listOf(edge), circle))
        val run = end - sqrt(bore * bore - width * width)
        assertEquals(2 * run * width + PI * width * width / 2, abs(path.signedArea()), fit.linear)
    }

    @Test
    fun aSplineReachingPastTheOtherWallsExtendsTheEnclosedRun() {
        val line = Line(Vec3.ZERO, Vec3.X)
        val a = Vertex(line.point(0.0))
        val b = Vertex(line.point(end))
        val c = Vertex(line.point(end + width))
        val rail = Edge(line, 0.0, end, a, b)
        val curve = parabola(b.position, (b.position + c.position) * 0.5, c.position)
        val beyond = Edge(curve, 0.0, 1.0, b, c)
        val path = assertNotNull(StrokeEnvelope(Frame.WORLD, width, fit).path(listOf(rail, beyond), circle))
        val run = end + width - sqrt(bore * bore - width * width)
        assertEquals(2 * run * width + PI * width * width / 2, abs(path.signedArea()), fit.linear)
    }

    @Test
    fun aSeparateMarkDoesNotCutAnArcFromTheBore() {
        val line = Line(Vec3.X * end, Vec3.X)
        val a = Vertex(line.point(0.0))
        val b = Vertex(line.point(width))
        val edge = Edge(line, 0.0, width, a, b)
        assertNull(StrokeEnvelope(Frame.WORLD, width, fit).path(listOf(edge), circle))
    }

    private class Counted(private val edges: List<WallStroke>) : List<WallStroke> by edges {
        var reads = 0
            private set

        override fun get(index: Int): WallStroke {
            reads++
            return edges[index]
        }
    }

    private fun overlaps(others: Int): Int {
        val source = WallStroke(centre, Vec2(end, 0.0), width)
        val hole = WallStroke(centre, centre, bore)
        val remote = List(others) { i ->
            val y = outer * (i + 1)
            WallStroke(Vec2(0.0, y), Vec2(end, y), width)
        }
        val strokes = Counted(listOf(source, hole) + remote)
        val boundary = StrokeBoundary(strokes, fit)
        val built = strokes.reads
        val exposed = boundary.exposed(source).map { it.piece() }
        val alone = StrokeBoundary(listOf(source, hole), fit).exposed(source).map { it.piece() }
        assertEquals(alone.map { it.ends }, exposed.map { it.ends })
        assertTrue(exposed.isNotEmpty())
        return strokes.reads - built
    }

    @Test
    fun onlyNeighbouringStrokesTakePartInClipping() {
        val reads = overlaps(10)
        assertTrue(reads > 0)
        assertEquals(reads, overlaps(1000))
    }

    private fun engraved(): Body {
        val annulus = Profile(ProfileLoop.Round(centre, outer), listOf(ProfileLoop.Round(centre, radius)))
        val blank = Solids.extrude(annulus, Frame.WORLD, height, "blank").orThrow()
        val low = Vec2(start, -half)
        val recess = parabola(Vec3(start, half, 0.0), Vec3(start + 2 * half, 0.0, 0.0), Vec3(start, -half, 0.0))
        val path = ProfileLoop.Path(
            low,
            listOf(
                Segment.LineTo(Vec2(end, -half)),
                Segment.LineTo(Vec2(end, half)),
                Segment.LineTo(Vec2(start, half)),
                Segment.CurveTo(low, recess),
            ),
        )
        val frame = Frame(-Vec3.Z * depth, Vec3.X, Vec3.Y)
        val cut = Solids.extrude(Profile(path), frame, 2 * depth, "mark").orThrow()
        return Booleans.subtract(blank, cut).orThrow()
    }

    @Test
    fun theEndWallExtendsUnderAShallowRecessBesideTheBore() {
        val stock = engraved()
        val side = stock.faces.single { it.surface is Cylinder && it.forward }
        val made = Shells.shell(stock, width, setOf(side.name), "shell", fit).orThrow()
        val h = half + width
        val underBore = h * sqrt(bore * bore - h * h) + bore * bore * asin(h / bore)
        val covered = 2 * h * end - underBore + 2 * half * width + PI * width * width / 2
        val cavity = PI * (outer * outer - bore * bore) * (height - 2 * width) - depth * covered
        assertTrue(BodyCheck.findings(made).isEmpty())
        assertEquals(cavity, MassProperties.of(stock).volume - MassProperties.of(made).volume, fit.linear)
    }
}
