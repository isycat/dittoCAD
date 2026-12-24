package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.ConeShoulders
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.abovePlane
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConeShouldersTest {
    private val fit = Tolerance.DEFAULT
    private val radius = 5.0
    private val base = 5.0
    private val height = 16.0
    private val taper = 1.0 / height
    private val slope = 0.125
    private val thickness = 0.5
    private val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))

    private fun stock(): Body {
        val span = 2.0 * radius
        val flange = listOf(Vec2(-span, 0.0), Vec2(span, 0.0), Vec2(span, base + slope * span), Vec2(-span, base - slope * span))
        val side = Frame(Vec3.Y * span, Vec3.X, Vec3.Z)
        val block = Solids.extrude(Profile.polygon(flange), side, 2.0 * span, "block").orThrow()
        val h = base / 2.0
        val section = listOf(Vec2(0.0, h), Vec2(radius - taper * h, h), Vec2(radius - taper * height, height), Vec2(0.0, height))
        val cone = Solids.revolve(Profile.polygon(section), Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, TWO_PI, "cone").orThrow()
        return Booleans.union(block, cone).orThrow()
    }

    private fun wall(cone: Cone, low: Double): Profile {
        fun end(z: Double): List<Vec2> {
            val h = (Vec3.Z * z - cone.frame.origin) dot cone.frame.z
            val radiusHere = cone.radius + h * cone.slope
            return listOf(Vec2(radiusHere - thickness * hypot(1.0, taper), h), Vec2(radiusHere, h))
        }
        return Profile.polygon(end(low) + end(height).asReversed())
    }

    private fun checkEnd(wall: Body, side: Double) {
        val middle = radius - thickness / 2.0
        val inset = base - thickness * hypot(1.0, slope)
        val z = (inset + slope * side * middle) / (1.0 + slope * side * taper)
        val at = Vec3(side * (middle - z * taper), 0.0, z)
        val rise = Vec3.Z * (thickness / 2.0)
        assertEquals(Containment.BOUNDARY, wall.locate(at, fit))
        assertEquals(Containment.INSIDE, wall.locate(at + rise, fit))
        assertEquals(Containment.OUTSIDE, wall.locate(at - rise, fit))
    }

    @Test
    fun bothSidesReachTheSameInclinedPlane() {
        checkShoulder(stock(), false)
    }

    @Test
    fun aSecondPlaneOnTheSideDoesNotSetTheEndHeight() {
        val rib = box(4.0, 12.0, 7.0, Vec3(4.0, -6.0, 1.0), "rib")
        checkShoulder(Booleans.union(stock(), rib).orThrow(), true)
    }

    private fun checkShoulder(block: Body, hasRib: Boolean) {
        val faces = block.faces.filter { it.surface is Cone }
        val cone = faces.first().surface as Cone
        val flat = block.faces.single { face ->
            face.surface is Plane && abs(face.normalAtMiddleOf(face.edges.first()).z) in fit.angular..(1 - fit.angular)
        }
        val low = (base - slope * radius) / (1.0 - slope * taper)
        val outline = wall(cone, low)
        val open = ConeShoulders(setOf(flat.name), fit, block::facesOn)
        assertNull(open.section(faces, cone, outline, thickness))
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 * it), "far$it").faces }
            val stock = Body(block.faces + far)
            var seen = 0
            val neighbours = mutableSetOf<Plane>()
            val shoulders = ConeShoulders(emptySet(), fit) { edge ->
                val pair = stock.facesOn(edge)
                seen++
                pair.mapNotNullTo(neighbours) { it.surface as? Plane }
                pair
            }
            val shape = assertNotNull(shoulders.section(faces, cone, outline, thickness))
            assertEquals(flat, shape.plane)
            assertEquals(hasRib, neighbours.any { abs(it.frame.z.x) > 1.0 - fit.angular })
            val frame = Frame(cone.frame.origin, cone.frame.x, cone.frame.z)
            val full = Solids.revolve(shape.outline, frame, axis, TWO_PI, "wall").orThrow()
            val tool = assertNotNull(full.abovePlane(shape.plane, thickness, fit))
            checkEnd(tool, 1.0)
            checkEnd(tool, -1.0)
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
