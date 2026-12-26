package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.area
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.RuledWork
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LoftChamferTest {
    private fun loft(): Body {
        val foot = LoftSection.Planar(Profile.rectangle(20.0, 20.0, Vec2(-10.0, -10.0)), Frame.WORLD)
        val top = LoftSection.Planar(Profile.circle(5.0), Frame(Vec3.Z * 20.0, Vec3.X, Vec3.Y))
        return Solids.loft(listOf(foot, top), "loft").orThrow()
    }

    private fun bevelled(body: Body): Body {
        val edges = body.facesCalled(FaceName("loft.end")).single().edges
        assertEquals(4, edges.size)
        return Blends.chamfer(body, edges, 2.0, "bevel").orThrow()
    }

    @Test
    fun theCutFollowsEachArcAcrossTheSeamOfTheCircle() {
        val part = loft()
        val made = bevelled(part)
        assertEquals(emptyList(), BodyCheck.findings(made))
        assertEquals(4, made.faces.count { it.surface is Ruled })
        val cap = made.facesCalled(FaceName("loft.end")).single()
        val radius = 5.0 - 2.0
        assertNear(PI * radius * radius, cap.area())
        assertEquals(4, cap.edges.size)
        cap.edges.forEach { edge ->
            assertNear(radius, (edge.midpoint - Vec3.Z * 20.0).length)
        }
        assertTrue(made.properties.volume < part.properties.volume)
    }

    @Test
    fun distantBoxesAddNoFootSolves() {
        val counts = listOf(10, 1000).map { count ->
            val part = loft()
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (30.0 + 2.0 * it), "far$it").faces }
            val body = Body(part.faces + boxes)
            forgetLately()
            val before = RuledWork.feet
            val made = bevelled(body)
            val feet = RuledWork.feet - before
            assertEquals(body.faces.size + 4, made.faces.size)
            assertEquals(boxes.last(), made.faceCalled(boxes.last().name))
            feet
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
