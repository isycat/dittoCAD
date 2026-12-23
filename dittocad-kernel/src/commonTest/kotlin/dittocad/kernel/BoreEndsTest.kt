package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.BoreEnds
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.TaperedRims
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BoreEndsTest {
    private val t = 0.5
    private val fit = Tolerance.DEFAULT
    private val side = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
    private val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))

    private fun among(part: Body, count: Int): Body {
        val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
        return Body(part.faces + boxes)
    }

    @Test
    fun aBoreThroughARoundWallCarriesOnlyItsArcDownToTheInsetFloor() {
        val barrel = cylinder(5.0, 12.0, Frame(Vec3(-6.0, 0.0, 0.0), Vec3.Y, Vec3.Z))
        val drill = cylinder(2.0, 4.0, Frame(Vec3(0.0, 5.0, 3.0), Vec3.X, Vec3.Y), "drill")
        val stock = Booleans.subtract(barrel, drill).orThrow()
        val face = stock.faces.single { !it.forward && it.surface is Cylinder }
        val floor = stock.faces.single { it.surface is Plane && it.bounds.min.z > 0.0 }
        val shaft = face.surface as Cylinder
        assertNull(BoreEnds(setOf(floor.name), fit, stock::facesOn).bottom(face, shaft, t))
        val counts = listOf(10, 1000).map { count ->
            val body = among(stock, count)
            var seen = 0
            val rims = BoreEnds(emptySet(), fit) { edge ->
                seen++
                body.facesOn(edge)
            }
            val tool = assertNotNull(rims.bottom(face, shaft, t))
            assertNear(3.0 - t, tool.bounds.min.z)
            assertNear(4.0, tool.bounds.max.z)
            assertNear(PI / 3.0 * (2.5 * 2.5 - 2.0 * 2.0) * (1.0 + t), checkedProperties(tool).volume)
            assertEquals(Containment.INSIDE, tool.locate(Vec3(0.0, 2.75, 2.75), fit))
            assertEquals(Containment.OUTSIDE, tool.locate(Vec3(0.0, 4.0, 2.75), fit))
            seen
        }
        assertEquals(listOf(2, 2), counts)
    }

    @Test
    fun onlyTheAnnulusReachesTheOffsetFloor() {
        val profile = listOf(Vec2(1.0, 0.0), Vec2(8.0, 0.0), Vec2(8.0, 6.0), Vec2(4.0, 6.0), Vec2(4.0, 3.0), Vec2(1.0, 3.0))
        val stock = Solids.revolve(Profile.polygon(profile), side, axis, TWO_PI, "socket").orThrow()
        val face = stock.faces.single { (it.surface as? Cylinder)?.radius == 4.0 }
        val floor = stock.faces.single { it.surface is Plane && it.bounds.min.z > 0.0 && it.bounds.max.z < 6.0 }
        val bore = face.surface as Cylinder
        val open = BoreEnds(setOf(floor.name), fit, stock::facesOn)
        assertNull(open.bottom(face, bore, t))
        val counts = listOf(10, 1000).map { count ->
            val body = among(stock, count)
            var seen = 0
            val rims = BoreEnds(emptySet(), fit) { edge ->
                seen++
                body.facesOn(edge)
            }
            val tool = assertNotNull(rims.bottom(face, bore, t))
            assertNear(3.0 - t, tool.bounds.min.z)
            assertNear(6.0, tool.bounds.max.z)
            assertNear(PI * (4.5 * 4.5 - 4.0 * 4.0) * (3.0 + t), checkedProperties(tool).volume)
            seen
        }
        assertEquals(listOf(2, 2), counts)
    }

    @Test
    fun aBlindBoreCarriesItsFullWallToTheFloor() {
        val boreRadius = 1.5
        val depth = 5.0
        val height = 8.0
        val floor = height - depth
        val profile = listOf(
            Vec2(0.0, 0.0),
            Vec2(6.0, 0.0),
            Vec2(6.0, height),
            Vec2(boreRadius, height),
            Vec2(boreRadius, floor),
            Vec2(0.0, floor),
        )
        val part = Solids.revolve(Profile.polygon(profile), side, axis, TWO_PI, "blind").orThrow()
        val face = part.faces.single { (it.surface as? Cylinder)?.radius == boreRadius }
        val ends = BoreEnds(emptySet(), fit, part::facesOn)
        val tool = assertNotNull(ends.bottom(face, face.surface as Cylinder, t))
        val outer = boreRadius + t
        val ring = PI * (outer * outer - boreRadius * boreRadius)
        assertNear(floor - t, tool.bounds.min.z)
        assertNear(height, tool.bounds.max.z)
        assertNear(ring * (depth + t), checkedProperties(tool).volume)
    }

    @Test
    fun aFlareStartsOnTheOffsetShaftInsteadOfClosingIt() {
        val profile = listOf(
            Vec2(1.0, 0.0),
            Vec2(3.0, 0.0),
            Vec2(3.0, 1.0),
            Vec2(5.0, 3.0),
            Vec2(5.0, 5.0),
            Vec2(1.0, 5.0),
        )
        val part = Solids.revolve(Profile.polygon(profile), side, axis, TWO_PI, "shaft").orThrow()
        val face = part.faces.single { it.surface is Cone }
        val cone = face.surface as Cone
        val tube = part.faces.single { (it.surface as? Cylinder)?.radius == 3.0 }
        val limits = listOf(1.0, 3.0).map { (it - cone.frame.origin.z) * cone.frame.z.z }.sorted()
        fun radius(h: Double) = cone.radius + h * cone.slope
        val (a, b) = limits
        val wall = listOf(
            Vec2(radius(a) - t * sqrt(2.0), a),
            Vec2(radius(a), a),
            Vec2(radius(b), b),
            Vec2(radius(b) - t * sqrt(2.0), b),
        )
        val opened = BoreEnds(setOf(tube.name), fit, part::facesOn)
        assertNull(opened.shoulder(face, cone, t, wall))
        val exposed = TaperedRims(setOf(tube.name), fit, part::facesOn)
        assertEquals(wall, exposed.joined(face, a..b, wall, t))
        val counts = listOf(10, 1000).map { count ->
            val body = among(part, count)
            var seen = 0
            val rims = BoreEnds(emptySet(), fit) { edge ->
                seen++
                body.facesOn(edge)
            }
            val cut = assertNotNull(rims.shoulder(face, cone, t, wall))
            var visits = 0
            val tapers = TaperedRims(emptySet(), fit) { edge ->
                visits++
                body.facesOn(edge)
            }
            assertEquals(cut, tapers.joined(face, a..b, wall, t))
            val crossing = cut.last()
            assertNear(3.0 - t, cut.minOf { it.x })
            assertNear(3.0 - t, crossing.x)
            assertNear(1.0 + t * (sqrt(2.0) - 1.0), cone.frame.origin.z + crossing.y * cone.frame.z.z)
            assertNear(t, (radius(crossing.y) - crossing.x) / sqrt(2.0))
            seen to visits
        }
        assertEquals(listOf(1 to 3, 1 to 3), counts)
    }

    @Test
    fun aCountersinkMeetsTheWiderBoreAtTheDisplacedCircle() {
        val profile = listOf(
            Vec2(1.0, 0.0),
            Vec2(6.0, 0.0),
            Vec2(6.0, 5.0),
            Vec2(3.0, 5.0),
            Vec2(3.0, 3.0),
            Vec2(1.0, 1.0),
        )
        val part = Solids.revolve(Profile.polygon(profile), side, axis, TWO_PI, "seat").orThrow()
        val face = part.faces.single { it.surface is Cone }
        val cone = face.surface as Cone
        val wide = part.faces.single { (it.surface as? Cylinder)?.radius == 3.0 }
        val limits = listOf(1.0, 3.0).map { (it - cone.frame.origin.z) * cone.frame.z.z }.sorted()
        fun radius(h: Double) = cone.radius + h * cone.slope
        val (a, b) = limits
        val wall = listOf(
            Vec2(radius(a), a),
            Vec2(radius(a) + t * sqrt(2.0), a),
            Vec2(radius(b) + t * sqrt(2.0), b),
            Vec2(radius(b), b),
        )
        val opened = BoreEnds(setOf(wide.name), fit, part::facesOn)
        assertNull(opened.taper(face, cone, t, wall))
        val counts = listOf(10, 1000).map { count ->
            val body = among(part, count)
            var seen = 0
            val rims = BoreEnds(emptySet(), fit) { edge ->
                seen++
                body.facesOn(edge)
            }
            val cut = assertNotNull(rims.taper(face, cone, t, wall))
            val crossing = cut[2]
            assertNear(3.0 + t, crossing.x)
            assertNear(3.0 - t * (sqrt(2.0) - 1.0), cone.frame.origin.z + crossing.y * cone.frame.z.z)
            assertNear(t, (crossing.x - radius(crossing.y)) / sqrt(2.0))
            seen
        }
        assertEquals(listOf(1, 1), counts)
    }
}
