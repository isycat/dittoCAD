package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.RaisedFloor
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.locatingFace
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RaisedFloorTest {
    private val fit = Tolerance.DEFAULT
    private val inside = 3.0
    private val outside = 5.0
    private val depth = 0.2
    private val height = 4.0
    private val by = 0.5
    private val at = height - depth

    private fun seat(): Part {
        val profile = Profile.polygon(
            listOf(
                Vec2(2.0, 0.0),
                Vec2(7.0, 0.0),
                Vec2(7.0, height),
                Vec2(outside, height),
                Vec2(outside, at),
                Vec2(inside, at),
                Vec2(inside, height),
                Vec2(2.0, height),
            ),
        )
        val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val stock = Solids.revolve(profile, frame, axis, 2 * PI, "seat", fit).orThrow()
        val step = StepExport.write("seat", listOf(StepSolid("seat", stock)), "")
        return StepDocuments.read(step, "seat.step", asDocument = false).document.parts.single()
    }

    private fun body(part: Part): Body {
        val result = Evaluator().evaluate(part)
        assertTrue(result.problems.isEmpty(), result.problems.toString())
        val made = result.bodies.values.single().laidOut()
        assertTrue(BodyCheck.findings(made).isEmpty())
        return made
    }

    private fun floor(stock: Body) = stock.faces.single { it.surface is Plane && abs(it.edges.first().midpoint.z - at) <= fit.linear }

    private fun outside(stock: Body) =
        stock.faces.single { face -> (face.surface as? Cylinder)?.let { abs(it.radius - outside) <= fit.linear } == true }

    private fun shift(land: FaceReference, distance: Double) = FaceLocation(land, listOf("0 mm", "0 mm", "$distance mm"))

    /**
     * How much more a round of [radius] fills where the raised land carries it up, its ball against the wall, than on the
     * land where it lay: there the wall is lower than the ball, which rolls over its top edge.
     */
    private fun keptPast(radius: Double): Double {
        val reach = sqrt(2 * radius * depth - depth * depth)
        // What lies under the ball from under its centre, [from] the axis, to its [reach], that way outward.
        val under = { from: Double ->
            val rest = radius * radius - reach * reach
            radius * (from * reach + reach * reach / 2) - from * (reach * sqrt(rest) + radius * radius * asin(reach / radius)) / 2 +
                (rest.pow(1.5) - radius.pow(3)) / 3
        }
        val strip = PI * depth * (outside * outside - (outside - radius + reach).pow(2))
        return 2 * PI * (under(outside - radius) - under(outside - reach)) + strip
    }

    @Test
    fun theRaisedLandFollowsTheEditedRadius() {
        val blank = seat()
        val stock = body(blank)
        val land = FaceReference(floor(stock).name.value)
        val edge = EdgeReference(land, FaceReference(outside(stock).name.value))
        val request = BlendFeature(listOf(edge), "0.5 mm")
        val (rounded, id) = blank.adding("roll", request)
        val raised = rounded.locatingFace(shift(land, by), null)
        fun check(part: Part, radius: Double) {
            val result = body(part)
            val arc = result.faces.mapNotNull { it.surface as? Torus }.single()
            assertEquals(radius, arc.minor, fit.linear)
            assertEquals(outside - radius, arc.major, fit.linear)
            val back = body(part.locatingFace(shift(land, 0.0), null))
            val area = PI * ((outside - radius) * (outside - radius) - inside * inside)
            assertEquals(area * by + keptPast(radius), MassProperties.of(result).volume - MassProperties.of(back).volume, fit.linear)
        }
        check(raised, 0.5)
        check(raised.updating(id) { it.copy(definition = request.copy(size = "0.6 mm")) }, 0.6)
    }

    @Test
    fun onlyTheOriginalTwoWallsAreRead() {
        val blank = seat()
        val stock = body(blank)
        val land = floor(stock)
        val wall = outside(stock)
        val moved = body(blank.locatingFace(shift(FaceReference(land.name.value), by), null))
        assertNull(RaisedFloor.of(stock, stock, land, fit))
        fun reads(count: Int): Int {
            val far = List(count) { i ->
                val frame = Frame(Vec3(20.0, 2.0 * i, 0.0), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$i", frame).orThrow().faces
            }.flatten()
            val before = Body(stock.faces + far)
            val after = Body(moved.faces + far)
            var seen = 0
            val rim = assertNotNull(RaisedFloor.of(before, after, land, fit) { edge -> before.facesOn(edge).also { seen += it.size } })
            assertNull(rim.rounded(after, wall.name, outside - inside, "wide"))
            val result = assertNotNull(rim.rounded(after, wall.name, 0.5, "round"))
            assertTrue(result.faceNamed(far.last().name) === far.last())
            assertEquals(1, result.faces.count { it.surface is Torus })
            return seen
        }
        val small = reads(10)
        assertTrue(small > 0)
        assertEquals(small, reads(1000))
    }
}
