package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.BoreEnds
import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.TaperedRims
import dittocad.kernel.geometry.Circle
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
import dittocad.kernel.topology.Face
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
    fun aStepAcrossTheMouthLeavesTheRingAtTheBlindEnd() {
        val stock = box(6.0, 6.0, 6.0)
        val ledge = box(3.0, 6.0, 2.0, Vec3(0.0, 0.0, 6.0), "ledge")
        val frame = Frame(Vec3(3.0, 3.0, 2.0), Vec3.X, Vec3.Y)
        val drill = Solids.extrude(Profile.circle(1.0), frame, 7.0, "drill").orThrow()
        val part = Booleans.subtract(Booleans.union(stock, ledge).orThrow(), drill).orThrow()
        val face = part.faces.single { it.surface is Cylinder }
        val cylinder = face.surface as Cylinder
        val low = 2.0 - cylinder.frame.origin.z
        val span = low..(low + 6.0)
        val ends = BoreEnds(emptySet(), fit, part::facesOn)
        val wall = assertNotNull(ends.recessed(face, cylinder, span, t))
        assertNear(1.5, wall.bounds.minZ)
        assertNear(PI * (1.5 * 1.5 - 1.0) * 6.5, checkedProperties(wall).volume)
        assertEquals(Containment.OUTSIDE, wall.locate(Vec3(3.0, 3.0, 1.75), fit))
    }

    @Test
    fun aHalfBoreMeetsBothFloorsWithoutClosingItsOpenSide() {
        val stock = box(6.0, 6.0, 6.0)
        val frame = Frame(Vec3(0.0, 3.0, 2.0), -Vec3.X, -Vec3.Y)
        val drill = Solids.extrude(Profile.circle(2.0), frame, 2.0, "drill").orThrow()
        val part = Booleans.subtract(stock, drill).orThrow()
        val face = part.faces.single { it.surface is Cylinder }
        val cylinder = face.surface as Cylinder
        val counts = listOf(10, 1000).map { count ->
            val group = among(part, count)
            var seen = 0
            val ends = BoreEnds(emptySet(), fit) { edge -> group.facesOn(edge).also { seen++ } }
            val wall = assertNotNull(ends.recessed(face, cylinder, 0.0..2.0, t))
            val floors = face.edges.filter { it.curve is Circle }.map { edge -> group.facesOn(edge).single { it !== face } }
            assertEquals(2, floors.size)
            floors.forEach { floor ->
                val opened = BoreEnds(setOf(floor.name), fit) { edge -> group.facesOn(edge).also { seen++ } }
                val sector = assertNotNull(opened.recessed(face, cylinder, 0.0..2.0, t))
                assertNear(checkedProperties(wall).volume, checkedProperties(sector).volume)
                assertEquals(Containment.OUTSIDE, sector.locate(Vec3(1.0, 3.0, 3.0), fit))
                assertEquals(Containment.INSIDE, sector.locate(Vec3(2.25, 3.0, 3.0), fit))
            }
            assertNear(1.5, wall.bounds.minZ)
            assertNear(4.5, wall.bounds.maxZ)
            assertNear(PI * (2.5 * 2.5 - 2.0 * 2.0) * 1.5, checkedProperties(wall).volume)
            assertEquals(Containment.INSIDE, wall.locate(Vec3(2.25, 3.0, 1.75), fit))
            assertEquals(Containment.OUTSIDE, wall.locate(Vec3(-2.25, 3.0, 3.0), fit))
            seen
        }
        assertEquals(listOf(6, 6), counts)
    }

    @Test
    fun twoDrillPointsMeetTheirShaftAtTheOffsetCircles() {
        val slope = 1.5
        val tip = 0.1
        val shaft = 1.25
        val bore = 0.65
        val seat = 1.25
        val points = listOf(
            Vec2(0.0, 0.0),
            Vec2(tip, 0.0),
            Vec2(shaft, (shaft - tip) / slope),
            Vec2(shaft, 2.75),
            Vec2(1.0, 3.0),
            Vec2(bore, 3.0),
            Vec2(bore, seat + bore / 2),
            Vec2(0.0, seat),
        )
        val part = Solids.revolve(Profile.polygon(points), side, axis, TWO_PI, "drilled").orThrow()
        val tapers = part.faces.filter { it.surface is Cone }
        val outer = tapers.single { it.forward && it.bounds.min.z < 1.0 }
        val inner = tapers.single { !it.forward }
        val r = shaft - t
        val a = (t * sqrt(1.0 + slope * slope) - tip) / slope
        val b = seat - t * sqrt(5.0) / 2
        val expected = PI * r * r * (b - a + 2.0 * r * (0.5 - 1.0 / slope) / 3)
        val openLid = part.faces.single { it.surface is Plane && it.edges.size == 1 }
        val omitted = BoreEnds(setOf(openLid.name), fit, part::facesOn)
        assertNull(omitted.point(outer, outer.surface as Cone, t))
        val counts = listOf(10, 1000).map { count ->
            val group = among(part, count)
            var seen = 0
            val ends = BoreEnds(emptySet(), fit) { edge -> group.facesOn(edge).also { seen++ } }
            fun tool(face: Face): Body {
                val cone = face.surface as Cone
                val profile = assertNotNull(ends.point(face, cone, t))
                val frame = Frame(cone.frame.origin, cone.frame.x, cone.frame.z)
                return Solids.revolve(profile, frame, axis, TWO_PI, "tool").orThrow()
            }
            val nose = tool(outer)
            val drill = tool(inner)
            assertNear(a + r / slope, nose.bounds.max.z)
            assertNear(b, drill.bounds.min.z)
            seen
        }
        assertEquals(listOf(3, 3), counts)
        val hollow = assertNotNull(DeMorganShell.hollow(part, t, emptySet(), "shell", fit))
        assertNear(expected, part.properties.volume - checkedProperties(hollow).volume)
        assertEquals(2, hollow.shells.size)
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
    fun separatedArcsKeepTheShaftUntilItsShiftedCone() {
        val points = listOf(Vec2(1.0, 0.0), Vec2(3.0, 0.0), Vec2(3.0, 1.0), Vec2(5.0, 3.0), Vec2(1.0, 3.0))
        fun wedge(x: Vec3, name: String) =
            Solids.revolve(Profile.polygon(points), Frame(Vec3.ZERO, x, Vec3.Z), axis, PI / 2, name).orThrow()
        val stock = Body(wedge(Vec3.X, "near").faces + wedge(-Vec3.X, "far").faces)
        val faces = stock.faces.filter { it.surface is Cone }
        val cone = faces.first().surface as Cone
        val shaft = stock.faces.first { (it.surface as? Cylinder)?.radius == 3.0 }
        val section = listOf(1.0, 3.0).map { (it - cone.frame.origin.z) * cone.frame.z.z }.sorted()
        fun rim(h: Double): List<Vec2> {
            val r = cone.radius + h * cone.slope
            return listOf(Vec2(r - t * sqrt(2.0), h), Vec2(r, h))
        }
        val profile = rim(section.first()) + rim(section.last()).asReversed()
        val omitted = BoreEnds(setOf(shaft.name), fit, stock::facesOn)
        assertNull(omitted.shoulders(faces, cone, t, profile))
        val counts = listOf(10, 1000).map { count ->
            val group = among(stock, count)
            var seen = 0
            val ends = BoreEnds(emptySet(), fit) { edge -> group.facesOn(edge).also { seen++ } }
            val join = assertNotNull(ends.shoulders(faces, cone, t, profile)).last()
            assertNear(3.0 - t, join.x)
            assertNear(1.0 + t * (sqrt(2.0) - 1.0), cone.frame.origin.z + join.y * cone.frame.z.z)
            seen
        }
        assertEquals(listOf(2, 2), counts)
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
        val outer = exposed.joined(face, a..b, wall, t)
        assertEquals(wall.size, outer.size)
        assertEquals(wall.first(), outer.first())
        val lip = outer.last()
        assertNear(5.0 - t, lip.x)
        assertNear(3.0 + t * (sqrt(2.0) - 1.0), cone.frame.origin.z + lip.y * cone.frame.z.z)
        assertNear(t, (radius(lip.y) - lip.x) / sqrt(2.0))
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
            val joined = tapers.joined(face, a..b, wall, t)
            assertEquals(cut.size, joined.size)
            assertEquals(cut.first(), joined.first())
            assertEquals(cut.last(), joined.last())
            assertEquals(lip, joined[joined.lastIndex - 1])
            val crossing = cut.last()
            assertNear(3.0 - t, cut.minOf { it.x })
            assertNear(3.0 - t, crossing.x)
            assertNear(1.0 + t * (sqrt(2.0) - 1.0), cone.frame.origin.z + crossing.y * cone.frame.z.z)
            assertNear(t, (radius(crossing.y) - crossing.x) / sqrt(2.0))
            seen to visits
        }
        assertEquals(listOf(1 to 2, 1 to 2), counts)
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
