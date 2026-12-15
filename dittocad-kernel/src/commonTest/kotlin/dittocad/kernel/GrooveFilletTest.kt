package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GrooveFilletTest {
    private fun grooved(radius: Double): Body {
        val profile = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(4.8, 0.0), Vec2(5.0, 0.2), Vec2(5.0, 2.0), Vec2(0.0, 2.0)))
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val blank = Solids.revolve(profile, Frame.WORLD, axis, TWO_PI, "blank").orThrow()
        val frame = Frame(Vec3(0.0, -1.0, 5.0), Vec3.X, -Vec3.Z)
        val tool = Solids.cylinder(radius, 4.0, "groove", frame).orThrow()
        return Booleans.subtract(blank, tool).orThrow()
    }

    private fun Body.rim(radius: Double) = edges.first { edge ->
        val sides = facesOn(edge)
        sides.any { it.surface is Cone } && sides.any { (it.surface as? Cylinder)?.radius == radius }
    }

    @Test
    fun aRoundWiderThanTheGrooveCutsTheChamfer() {
        for (radius in listOf(0.08, 0.12)) {
            val part = grooved(radius)
            val result = Blends.fillet(part, listOf(part.rim(radius)), 0.5, "round").orThrow()
            assertTrue(BodyCheck.findings(result).isEmpty())
            assertEquals(part.faces.size + 1, result.faces.size)
            assertTrue(MassProperties.of(result).volume < MassProperties.of(part).volume)
            assertEquals(0.5, result.faces.mapNotNull { it.surface as? Pipe }.single().radius)
            assertTrue(result.edges.all { result.facesOn(it).size == 2 })
        }
    }

    @Test
    fun distantBoxesAddNoFaceChecks() {
        val part = grooved(0.08)
        val edge = part.rim(0.08)
        val expected = Blends.fillet(part, listOf(edge), 0.5, "round").orThrow()
        val counts = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { index ->
                val frame = Frame(Vec3.Z * (10.0 * index), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$index", frame).orThrow().faces
            }
            val body = Body(part.faces + boxes)
            val before = CheckWork.faces
            val result = Blends.fillet(body, listOf(edge), 0.5, "round").orThrow()
            val checked = CheckWork.faces - before
            assertTrue(checked > 0)
            assertEquals(expected.faces.size + boxes.size, result.faces.size)
            assertEquals(boxes.last(), result.faceCalled(boxes.last().name))
            checked
        }
        assertEquals(counts.first(), counts.last())
    }
}
