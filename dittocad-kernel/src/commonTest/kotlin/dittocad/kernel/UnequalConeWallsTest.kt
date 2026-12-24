package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.TaperedRims
import dittocad.kernel.construct.coneWalls
import dittocad.kernel.construct.longerSector
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class UnequalConeWallsTest {
    private val fit = Tolerance.DEFAULT
    private val thickness = 0.5

    private fun sector(bottom: Double, radial: Vec3, name: String): Body {
        val section = listOf(Vec2(4.0, bottom), Vec2(10.0 - bottom / 2.0, bottom), Vec2(7.5, 5.0), Vec2(4.0, 5.0))
        val frame = Frame(Vec3.ZERO, radial, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(Profile.polygon(section), frame, axis, PI - PI / 8.0, name).orThrow()
    }

    @Test
    fun opposedTapersKeepTheirCommonCircleAtTheSameHeight() {
        val points = listOf(Vec2(4.0, 0.0), Vec2(10.0, 0.0), Vec2(7.5, 5.0), Vec2(10.0, 10.0), Vec2(4.0, 10.0))
        val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val waist = Solids.revolve(Profile.polygon(points), frame, axis, PI, "waist").orThrow()
        val tapers = waist.faces.filter { it.surface is Cone }
        val low = tapers.minBy { it.bounds.center.z }
        val high = tapers.maxBy { it.bounds.center.z }
        val short = sector(3.0, -Vec3.X, "short").faces.single { it.surface is Cone }
        val rims = TaperedRims(emptySet(), fit, waist::facesOn)
        assertTrue(rims.fixedJunction(low, thickness))
        assertTrue(rims.fixedJunction(high, thickness))
        val opened = TaperedRims(setOf(high.name), fit, waist::facesOn)
        assertFalse(opened.fixedJunction(low, thickness))
        val wall = rims.coneWalls(listOf(low, short), low, thickness, fit) { fail("unequal ends") }
        assertNull(wall)
    }

    @Test
    fun onlyTheLongSectorCarriesWallBelowTheStep() {
        val short = sector(3.0, Vec3.X, "short")
        val long = sector(0.0, -Vec3.X, "long")
        val faces = listOf(short, long).map { part -> part.faces.single { it.surface is Cone } }
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 * it), "far$it").faces }
            val body = Body(short.faces + long.faces + far)
            var seen = 0
            val pieces = object : AbstractList<Face>() {
                override val size = faces.size

                override fun get(index: Int): Face {
                    seen++
                    return assertNotNull(body.faceCalled(faces[index].name))
                }
            }
            assertEquals(faces.last(), longerSector(pieces, fit))
            assertEquals(faces.last(), longerSector(pieces.asReversed(), fit))
            assertNull(longerSector(listOf(faces.first(), faces.first()), fit))
            val rims = TaperedRims(emptySet(), fit, body::facesOn)
            val tools = faces.map { face ->
                val (owners, tool) = assertNotNull(rims.coneWalls(pieces, face, thickness, fit) { fail("unequal ends") })
                assertEquals(listOf(face), owners)
                tool
            }
            fun inside(face: Face, point: Vec3) = point - face.normalAt(point) * (thickness / 2.0)
            val (top, base) = tools
            assertEquals(Containment.INSIDE, top.locate(inside(faces.first(), Vec3(0.0, 8.0, 4.0)), fit))
            assertEquals(Containment.OUTSIDE, top.locate(inside(faces.first(), Vec3(0.0, 9.5, 1.0)), fit))
            assertEquals(Containment.INSIDE, base.locate(inside(faces.last(), Vec3(0.0, -9.5, 1.0)), fit))
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
