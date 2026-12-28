package dittocad.exchange.step

import dittocad.kernel.blend.BlendCorner
import dittocad.kernel.blend.Blends
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BlendCornerExportTest {
    private val radius = 2.0
    private val height = 20.0
    private val top = FaceName("box.top")
    private val column = Solids.box(Vec3(40.0, 30.0, height), "box", Frame.WORLD).orThrow().let { block ->
        val uprights = block.edges.filter { it.startVertex.position.z != it.endVertex.position.z }
        Blends.fillet(block, uprights, radius, "upright").orThrow()
    }
    private val rim = column.facesCalled(top).single().edges

    @Test
    fun aFilletChangesFromATorusToABallAndThenToTheInsideOfATorus() {
        listOf(1.0, radius, 3.0).forEach { size ->
            val made = Blends.fillet(column, rim, size, "rim").orThrow()
            val back = roundTrip(made, filletedVolume(size))
            if (size == radius) {
                assertEquals(4, back.faces.count { it.surface is Sphere })
            } else {
                val corners = back.faces.mapNotNull { it.surface as? Torus }
                assertEquals(4, corners.size)
                corners.forEach { corner ->
                    assertEquals(radius - size, corner.major, Tolerance.DEFAULT.linear)
                    assertEquals(size, corner.minor, Tolerance.DEFAULT.linear)
                }
            }
        }
    }

    @Test
    fun anEvenFilletCarriesTheUprightsArcAllTheWayToTheTop() {
        listOf(1.0, radius, 3.0).forEach { size ->
            val made = Blends.fillet(column, rim, size, "rim", corner = BlendCorner.EVEN).orThrow()
            val back = roundTrip(made, sharpFillet(size) - (4 - PI) * radius * radius * height)
            val arcs = back.facesCalled(top).single().edges.mapNotNull { it.curve as? Circle }
            assertEquals(4, arcs.size)
            arcs.forEach { assertEquals(radius, it.radius, Tolerance.DEFAULT.linear) }
            val inset = size * (1 - 1 / sqrt(2.0))
            val x = inset + radius * (1 - 1 / sqrt(2.0))
            assertEquals(Containment.BOUNDARY, back.locate(Vec3(x, x, height - inset), Tolerance.DEFAULT))
        }
    }

    private fun sharpFillet(size: Double): Double =
        40.0 * 30.0 * height - 140 * size * size * (1 - PI / 4) + 4 * size.pow(3) * (5.0 / 3 - PI / 2)

    private fun filletedVolume(size: Double): Double {
        val major = radius - size
        val upper = if (major >= 0.0) {
            major * major * size + PI / 2 * major * size * size + 2 * size.pow(3) / 3
        } else {
            val tip = sqrt(size * size - major * major)
            size * size * (tip + major * acos(-major / size)) - tip.pow(3) / 3
        }
        return sharpFillet(size) - (4 - PI) * (radius * radius * (height - size) + upper)
    }

    @Test
    fun theConeEndsBeforeAtAndBeyondTheTop() {
        listOf(3.0, radius, 1.0).forEach { size -> checkConeRim(size, size) }
    }

    @Test
    fun theTopInsetGovernsWhetherTheConeReachesItsPoint() {
        checkConeRim(4.0, 1.0)
        checkConeRim(1.0, 4.0)
    }

    @Test
    fun anEvenCornerKeepsItsArcAcrossTheWholeChamfer() = listOf(1.0, radius, 3.0).forEach(::checkEvenRim)

    private fun checkEvenRim(size: Double) {
        val made = Blends.chamfer(column, rim, size, "rim", corner = BlendCorner.EVEN).orThrow()
        val back = roundTrip(made, sharpVolume(size, size) - (4 - PI) * radius * radius * height)
        val corners = back.faces.filter { it.surface is BSplineSurface }
        assertEquals(4, corners.size)
        corners.forEach { corner ->
            val arcs = corner.edges.mapNotNull { it.curve as? Circle }.sortedBy { it.frame.origin.z }
            assertEquals(2, arcs.size)
            arcs.forEach { assertEquals(radius, it.radius, Tolerance.DEFAULT.linear) }
            assertEquals(height - size, arcs.first().frame.origin.z, Tolerance.DEFAULT.linear)
            assertEquals(height, arcs.last().frame.origin.z, Tolerance.DEFAULT.linear)
        }
    }

    private fun checkConeRim(inset: Double, drop: Double) {
        val made = Blends.chamfer(column, rim, inset, "rim", second = drop, along = setOf(top)).orThrow()
        val foot = height - drop
        // At each level the four rounded corners take (4 − π) times the square of the remaining radius.
        val upper = (radius - inset).coerceAtLeast(0.0)
        val corners = (4 - PI) * (radius * radius * foot + drop * (radius.pow(3) - upper.pow(3)) / (3 * inset))
        val back = roundTrip(made, sharpVolume(inset, drop) - corners)
        val cones = back.faces.filter { it.surface is Cone }
        assertEquals(4, cones.size)
        cones.forEach { face ->
            val cone = face.surface as Cone
            val tip = cone.frame.origin - cone.frame.z * (cone.radius / cone.slope)
            assertEquals(foot + drop * radius / inset, tip.z, Tolerance.DEFAULT.linear)
            val arcs = face.edges.mapNotNull { it.curve as? Circle }.sortedBy { it.frame.origin.z }
            assertEquals(if (upper > 0.0) 2 else 1, arcs.size)
            assertEquals(radius, arcs.first().radius, Tolerance.DEFAULT.linear)
            assertEquals(foot, arcs.first().frame.origin.z, Tolerance.DEFAULT.linear)
            if (upper > 0.0) assertEquals(upper, arcs.last().radius, Tolerance.DEFAULT.linear)
        }
    }

    private fun sharpVolume(inset: Double, drop: Double): Double =
        40.0 * 30.0 * height - (40.0 + 30.0) * inset * drop + 4 * inset * inset * drop / 3

    private fun roundTrip(body: Body, expected: Double): Body {
        val text = StepExport.write("column", listOf(StepSolid("column", body)), "2026-11-10T00:00:00")
        val read = StepImport.read(text).single()
        assertEquals(emptyList(), read.findings)
        val back = read.body
        assertEquals(body.faces.map { it.name }.toSet(), back.faces.map { it.name }.toSet())
        assertEquals(body.faces.size, back.faces.size)
        assertEquals(body.edges.size, back.edges.size)
        assertEquals(body.vertices.size, back.vertices.size)
        assertEquals(1, back.shells.size)
        listOf(body, back).forEach {
            val volume = MassProperties.of(it).volume
            assertTrue(abs(expected - volume) <= 1e-10 * expected, "expected $expected mm³, found $volume mm³")
        }
        return back
    }
}
