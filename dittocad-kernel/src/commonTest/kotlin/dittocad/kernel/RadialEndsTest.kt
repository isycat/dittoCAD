package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.stepFace
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RadialEndsTest {
    private fun drum(): Body {
        val blank = Solids.cylinder(5.0, 6.0, "drum").orThrow()
        return Blends.fillet(blank, blank.edges, 1.0, "rim").orThrow()
    }

    @Test
    fun aWholeCylinderStepsBetweenTwoAnnuli() {
        val body = drum()
        val name = body.faces.single { it.surface is Cylinder }.name
        for (distance in listOf(-0.5, 0.5)) {
            val result = Shells.stepFace(body, name, distance).orThrow()
            val radius = 5.0 + distance
            assertTrue(BodyCheck.findings(result).isEmpty())
            assertEquals(body.faces.size + 2, result.faces.size)
            assertEquals(radius, (assertNotNull(result.faceCalled(name)).surface as Cylinder).radius)
            assertEquals(4.0 * PI * (radius * radius - 25.0), result.properties.volume - body.properties.volume, Tolerance.DEFAULT.linear)
        }
    }

    private fun notched(): Body = listOf(1.0, -6.0).fold(drum()) { body, y ->
        val frame = Frame(Vec3(4.0, y, -1.0), Vec3.X, Vec3.Y)
        val tool = Solids.box(Vec3(3.0, 5.0, 8.0), "tool$y", frame).orThrow()
        Booleans.subtract(body, tool).orThrow()
    }

    @Test
    fun aRailLandingInsideAnEdgeLeavesTwoPiecesOfEachWall() {
        val body = notched()
        val seed = body.faces.single { it.surface is Cylinder && it.bounds.minX > 4.0 }
        val radius = sqrt(17.0)
        val result = Shells.stepFace(body, seed.name, radius - 5.0).orThrow()
        assertTrue(BodyCheck.findings(result).isEmpty())
        assertEquals(body.faces.size + 4, result.faces.size)
        val original = sqrt(24.0) + 25.0 * asin(1.0 / 5.0)
        val final = 4.0 + 17.0 * asin(1.0 / radius)
        assertEquals((final - original) * 4.0, result.properties.volume - body.properties.volume, Tolerance.DEFAULT.linear)
        val cap = assertNotNull(result.faceCalled(seed.name))
        assertEquals(4, cap.edges.size)
        assertTrue(cap.edges.all { result.facesOn(it).size == 2 })
    }

    @Test
    fun sharpEndsStayOnTheirPlanesAndDistantBoxesAddNoChecks() {
        val blank = Solids.box(Vec3(6.0, 6.0, 6.0), "block").orThrow()
        val body = Blends.fillet(blank, listOf(blank.edges.first()), 1.0, "round").orThrow()
        val name = body.faces.single { it.surface is Cylinder }.name
        val counts = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { index ->
                val frame = Frame(Vec3.Z * (10.0 * index), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$index", frame).orThrow().faces
            }
            val combined = Body(body.faces + boxes)
            assertTrue(BodyCheck.findings(combined).isEmpty())
            val before = CheckWork.faces
            val result = Shells.stepFace(combined, name, 0.5).orThrow()
            val work = CheckWork.faces - before
            assertTrue(work > 0)
            assertEquals(combined.faces.size + 2, result.faces.size)
            assertEquals(6.0 * PI * 1.25 / 4.0, result.properties.volume - combined.properties.volume, Tolerance.DEFAULT.linear)
            work
        }
        assertEquals(counts.first(), counts.last())
    }
}
