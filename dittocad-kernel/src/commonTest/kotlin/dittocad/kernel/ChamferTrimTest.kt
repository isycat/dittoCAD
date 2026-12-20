package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.ChamferTrim
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.Splits
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class ChamferTrimTest {
    private val tolerance = Tolerance.DEFAULT

    private fun clipped(): Body = Splits.byPlane(
        box(10.0, 10.0, 10.0),
        Vec3(0.0, 0.0, 0.25),
        Vec3(1.0, 1.0, 1.0),
        "corner",
    ).orThrow().front.single()

    private fun ridge(body: Body) = body.edges.minBy { it.midpoint.distanceTo(Vec3(0.0, 0.0, 5.0)) }

    @Test
    fun theEndCrossesTheNextFaceWhenTheWholeCornerGoes() {
        val body = clipped()
        val edge = ridge(body)
        val trimmed = assertNotNull(ChamferTrim(body, edge, 1.0, tolerance).made("trim"))
        val made = Blends.chamfer(body, listOf(edge), 1.0, "trim").orThrow()
        for (result in listOf(trimmed, made)) {
            assertNear(995.0, checkedProperties(result).volume)
            assertNull(result.faceCalled(FaceName("corner.cut")))
            assertEquals(7, result.faces.size)
        }
    }

    @Test
    fun aConicalRimIsCutBetweenItsTwoRadialEnds() {
        val origin = Vec2(0.0, 0.0)
        val profile = Profile.polygon(listOf(origin, Vec2(5.0, 0.0), Vec2(2.0, 4.0), Vec2(0.0, 4.0)))
        val area = 0.8 / 2
        val radius = (2.0 + 1.0 + 2.6) / 3
        for (turn in listOf(PI / 2, 3 * PI / 2)) {
            val body = Solids.revolve(profile, Frame.WORLD, Axis2(origin, Vec2(0.0, 1.0)), turn, "sector").orThrow()
            val rim = body.edges.single { (it.curve as? Circle)?.radius == 2.0 }
            val trimmed = assertNotNull(ChamferTrim(body, rim, 1.0, tolerance).made("trim"))
            assertNear(turn * area * radius, body.properties.volume - checkedProperties(trimmed).volume)
            assertEquals(2, trimmed.faces.count { it.surface is Cone })
        }
    }

    @Test
    fun theEndExtendsTheFlankButLeavesTheRestOfTheRimAlone() {
        val origin = Vec2(0.0, 0.0)
        val axis = Axis2(origin, Vec2(0.0, 1.0))
        fun sector(width: Double, start: Vec3, angle: Double, name: String): Body {
            val profile = Profile.polygon(listOf(origin, Vec2(width, 0.0), Vec2(2.0, 4.0), Vec2(0.0, 4.0)))
            return Solids.revolve(profile, Frame(Vec3.ZERO, start, Vec3.Z), axis, angle, name).orThrow()
        }
        val turn = PI / 2
        val body = Booleans.union(sector(5.0, Vec3.X, turn, "one"), sector(6.0, Vec3.Y, 3 * turn, "two")).orThrow()
        val rims = body.edges.filter { (it.curve as? Circle)?.radius == 2.0 }
        assertEquals(2, rims.size)
        val picked = rims.minBy { it.end - it.start }
        val next = rims.single { it !== picked }
        val made = assertNotNull(ChamferTrim(body, picked, 1.0, tolerance).made("trim"))
        assertNear(turn * 0.4 * (2.0 + 1.0 + 2.6) / 3, body.properties.volume - checkedProperties(made).volume)
        assertEquals(2, made.facesOn(next).size)
    }

    @Test
    fun aStraightChamferStopsWhereThePostTouchesTheSide() {
        val radius = 4.0
        val half = 5.0
        val block = box(2 * half, 2 * radius, half, Vec3(-half, -radius, -half))
        val body = Booleans.union(block, cylinder(radius, half)).orThrow()
        fun edgeAt(x: Double) = body.edges.single { it.midpoint.distanceTo(Vec3(x, radius, 0.0)) <= tolerance.linear }
        val picked = edgeAt(half / 2)
        val next = edgeAt(-half / 2)
        val size = 0.5
        val made = assertNotNull(ChamferTrim(body, picked, size, tolerance).made("trim"))
        val offset = radius - size
        val width = sqrt(radius * radius - offset * offset)
        val segment = (radius * radius * acos(offset / radius) - offset * width) / 2
        val insidePost = width * width * width / 3 - offset * segment
        assertNear(half * size * size / 2 - insidePost, body.properties.volume - checkedProperties(made).volume)
        assertEquals(2, made.facesOn(next).size)
    }

    @Test
    fun theChamferFillsAnInsideCorner() {
        val outline = listOf(Vec2(0.0, 0.0), Vec2(5.0, 0.0), Vec2(5.0, 2.0), Vec2(2.0, 2.0), Vec2(2.0, 5.0), Vec2(0.0, 5.0))
        val body = Solids.extrude(Profile.polygon(outline), Frame.WORLD, 4.0, "angle").orThrow()
        val edge = body.edges.minBy { it.midpoint.distanceTo(Vec3(2.0, 2.0, 2.0)) }
        val made = assertNotNull(ChamferTrim(body, edge, 1.0, tolerance).made("trim"))
        assertNear(66.0, checkedProperties(made).volume)
    }

    @Test
    fun theTrimVisitsOnlyTheFourCornersItTakes() {
        val block = clipped()
        val edge = ridge(block)
        for (count in listOf(10, 1000)) {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val model = Body(block.faces + far)
            var seen = 0
            val trim = ChamferTrim(model, edge, 1.0, tolerance) {
                seen++
                model.edgesEnding(it)
            }
            val made = assertNotNull(trim.made("trim"))
            assertEquals(4, seen)
            assertSame(far.last(), made.faceCalled(far.last().name))
            assertEquals(7 + far.size, made.faces.size)
        }
    }
}
