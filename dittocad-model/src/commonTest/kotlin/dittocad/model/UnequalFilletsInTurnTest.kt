package dittocad.model

import dittocad.kernel.blend.BlendCorner
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.area
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Torus
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.EdgeChain
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Fillets of different radii at a box's corners, the uprights one row and the top's rim another: they are made in the
 * order their rows stand in, whichever way the rim was picked, and take material away only.
 */
class UnequalFilletsInTurnTest {
    private val size = Triple(90.0, 60.0, 24.0)
    private val base = ExtrudeFeature(ProfileDefinition.Rectangle("90 mm", "60 mm"), "24 mm")
    private val top = FaceReference("F1.top")
    private val rimEdges = (0..3).map { between("F1.side$it", "F1.top") }
    private val picks: Map<String, (String) -> BlendFeature> = mapOf(
        "the top face" to { radius -> BlendFeature(emptyList(), radius, faces = listOf(top)) },
        "the loop" to { radius -> BlendFeature(emptyList(), radius, chains = listOf(EdgeChain(rimEdges, top))) },
        "its edges" to { radius -> BlendFeature(rimEdges, radius) },
    )

    private val byKindAndArea = compareBy<Pair<String, Double>>({ it.first }, { it.second })

    private fun between(a: String, b: String) = EdgeReference(FaceReference(a), FaceReference(b))

    private fun uprights(count: Int, radius: Int) =
        BlendFeature((0 until count).map { between("F1.side$it", "F1.side${(it + 1) % 4}") }, "$radius mm")

    private fun evaluated(vararg rows: BlendFeature, lastFirst: Boolean = false): Evaluation {
        val part = rows.foldIndexed(Part().adding("base", base).first) { index, part, row ->
            part.adding("fillet $index", row, priority = if (lastFirst && index == rows.lastIndex) -1 else 0).first
        }
        return Evaluator().evaluate(part)
    }

    private fun made(vararg rows: BlendFeature, lastFirst: Boolean = false): Body {
        val evaluation = evaluated(*rows, lastFirst = lastFirst)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        return evaluation.solids.values.single()
    }

    private fun volume(body: Body) = MassProperties.of(body).volume

    private inline fun <reified S : Surface> Body.count() = faces.count { it.surface is S }

    private fun assertInsideTheBox(body: Body, what: String) {
        val (x, y, z) = size
        val points = Tessellator().mesh(body).orThrow().faces.flatMap { it.positions }
        val past = points.maxOf { maxOf(maxOf(-it.x, it.x - x), maxOf(-it.y, it.y - y), maxOf(-it.z, it.z - z)) }
        assertTrue(past < 1e-9, "$what: the solid stands $past out of the box")
    }

    @Test
    fun evenCornersKeepTheFullUprightArcForSmallerEqualAndLargerRims() {
        val column = uprights(4, 2)
        BlendShape.entries.forEach { shape ->
            listOf(1, 2, 3).forEach { size ->
                val rim = BlendFeature(emptyList(), "$size mm", shape, faces = listOf(top), corner = BlendCorner.EVEN)
                val cap = made(column, rim).faces.single { it.name.value == top.value }
                val arcs = cap.edges.mapNotNull { it.curve as? Circle }
                assertEquals(4, arcs.size, "$shape at $size mm")
                arcs.forEach { assertEquals(2.0, it.radius, 1e-9) }
            }
        }
    }

    /** With the uprights first, the rim runs evenly round each: a quarter torus on a cylinder that reaches up to it. */
    @Test
    fun aSmallerRimRunsEvenlyRoundTheUprightsMadeBeforeIt() {
        for ((how, rim) in picks) {
            for (count in listOf(1, 4)) {
                val inTurn = made(uprights(count, 8), rim("3 mm"))
                val movedUp = made(rim("3 mm"), uprights(count, 8), lastFirst = true)
                for (body in listOf(inTurn, movedUp)) {
                    assertEquals(count, body.count<Torus>(), "$how, $count uprights: an even rim round each")
                    assertInsideTheBox(body, "$how, $count uprights")
                }
                val upright = inTurn.faces.filter { (it.surface as? Cylinder)?.radius?.let { r -> abs(r - 8.0) < 1e-9 } == true }
                assertEquals(count, upright.size, how)
                upright.forEach { assertEquals(8 * PI / 2 * (24 - 3), it.area(), 1e-6, "$how: up to the rim") }
            }
        }
    }

    /** With the rim first, each upright cuts through it: the three fillets meet in creases, with no face of their own there. */
    @Test
    fun uprightsMadeAfterTheRimMeetItInAPoint() {
        for ((upright, rim) in listOf(8 to 3, 3 to 8, 8 to 5, 2 to 3)) {
            val volumes = picks.map { (how, pick) ->
                val body = made(pick("$rim mm"), uprights(4, upright))
                assertEquals(8, body.count<Cylinder>(), "$how: four of the rim, four uprights")
                assertEquals(6 + 8, body.faces.size, "$how: no face of its own at a corner")
                assertInsideTheBox(body, "rim $rim by $how, then uprights $upright")
                volume(body)
            }
            assertTrue(volumes.all { abs(it - volumes.first()) < 1e-6 }, "rim $rim, uprights $upright: one solid however picked, $volumes")
        }
    }

    /** A rim larger than the uprights before it eases down to them, the same however it was picked, inside the box. */
    @Test
    fun aLargerRimStaysInsideTheBox() {
        for ((upright, rim) in listOf(3 to 8, 2 to 3)) {
            val volumes = picks.map { (how, pick) ->
                made(uprights(4, upright), pick("$rim mm")).also { assertInsideTheBox(it, "uprights $upright, then rim $rim by $how") }
            }.map(::volume)
            assertTrue(volumes.all { abs(it - volumes.first()) < 1e-6 }, "rim $rim, uprights $upright: one solid however picked, $volumes")
        }
    }

    private fun assertAlikeHoweverPicked(
        what: String,
        ways: Collection<(String) -> BlendFeature> = picks.values,
        build: ((String) -> BlendFeature) -> Evaluation,
    ) {
        val evaluations = ways.map(build)
        assertEquals(1, evaluations.map { made -> made.problems.map { it.said } }.distinct().size, "$what: refused alike")
        val (first, others) = evaluations.map { it.solids.values.single() }.let { it.first() to it.drop(1) }
        val surfaces = { body: Body -> body.faces.map { it.surface::class.simpleName.orEmpty() to it.area() }.sortedWith(byKindAndArea) }
        for (other in others) {
            assertEquals(first.faces.map { it.name }.toSet(), other.faces.map { it.name }.toSet(), what)
            assertEquals(volume(first), volume(other), 1e-6, what)
            surfaces(first).zip(surfaces(other)).forEach { (a, b) ->
                assertEquals(a.first, b.first, what)
                assertEquals(a.second, b.second, 1e-6, "$what: ${a.first}")
            }
        }
    }

    /**
     * A face stands for its edges: the rim by the top face, its loop or its edges is one solid, face by face. Four edges
     * picked on their own on a box whose uprights are chamfered are four of the top's eight: they end on the chamfers.
     */
    @Test
    fun aRimIsTheSameSolidHoweverItWasPicked() {
        val shapes = BlendShape.entries.flatMap { rim -> BlendShape.entries.map { rim to it } }
        val sizes = listOf(8 to 3, 3 to 3, 3 to 8)
        for ((shapeOf, size) in shapes.flatMap { shape -> sizes.map { shape to it } }) {
            val (shape, upright) = shapeOf
            val (leg, radius) = size
            val legs = uprights(4, leg).copy(shape = upright)
            val what = "$shape rim $radius, $upright uprights $leg"
            val ways = if (upright == BlendShape.CHAMFER) picks.filterKeys { it != "its edges" } else picks
            assertAlikeHoweverPicked("$what, uprights first", ways.values) { evaluated(legs, it("$radius mm").copy(shape = shape)) }
            assertAlikeHoweverPicked("$what, rim first") { evaluated(it("$radius mm").copy(shape = shape), legs) }
        }
    }

    /** Beside an upright of the rim's own radius the corner is a ball, whatever another corner's is and whichever row stands first. */
    @Test
    fun aCornerOfOneRadiusStaysABallBesideAnUnequalOne() {
        val small = BlendFeature(listOf(between("F1.side0", "F1.side1")), "3 mm")
        val large = BlendFeature(listOf(between("F1.side2", "F1.side3")), "8 mm")
        val rim = BlendFeature(rimEdges, "3 mm")
        for (rows in listOf(listOf(small, large, rim), listOf(small, rim, large), listOf(rim, small, large), listOf(rim, large, small))) {
            val body = made(*rows.toTypedArray())
            assertInsideTheBox(body, "$rows")
            assertEquals(1, body.count<Sphere>(), "$rows")
        }
    }
}
