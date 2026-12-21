package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Resurfacing
import dittocad.kernel.construct.Unrounding
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Closing a corner ball alone leaves the three fillet cylinders round it meeting in a three-way mitre: the closed
 * ball's degree-6 corner peels down through degree 5 and 4 to plain corners, each plane and its two tangent cylinders
 * meeting at the crossing of their lines of tangency, and concave corners staying on the side each cylinder occupies.
 */
class CornerSphereHealTest {
    @Test
    fun convexCornerSphereClosesToThreeCylinderMitre() {
        val block = box(20.0, 20.0, 20.0, name = "block")
        val corner = Vec3(20.0, 20.0, 20.0)
        val edges = block.edges.filter {
            it.startVertex.position.distanceTo(corner) < 1e-6 || it.endVertex.position.distanceTo(corner) < 1e-6
        }
        assertEquals(3, edges.size, "three edges meeting at the block's corner")
        val rounded = Blends.fillet(block, edges, 3.0, "round").orThrow()
        val ball = rounded.faces.single { it.surface is Sphere }

        val searched = MoveWork.splitMeetings
        val healed = Resurfacing(rounded, Unrounding(setOf(ball.name), emptySet()), Tolerance.DEFAULT).result()
        // The degree-6 corner is asked 34 times, a corner with each other face in turn; each corner of three is searched once.
        assertEquals(15, MoveWork.splitMeetings - searched, "corner meetings searched")

        assertEquals(emptyList(), BodyCheck.findingsSince(healed, listOf(rounded), Tolerance.DEFAULT).map { it.message })
        assertTrue(healed.faces.none { it.surface is Sphere }, "corner sphere removed")
        assertEquals(3, healed.faces.count { it.surface is Cylinder }, "all three fillet cylinders kept")
        assertEquals(rounded.faces.size - 1, healed.faces.size)

        // Exact analytic reference: the block cut by each of the three orthogonal corner fillet wedges independently.
        val mitre = convexMitreReference(block, 3.0)
        assertNear(mitre.properties.volume, checkedProperties(healed).volume, 1e-6, "convex three-cylinder mitre volume")
        assertTrue(healed.properties.volume > rounded.properties.volume, "convex mitre adds material over the corner ball")
    }

    @Test
    fun concaveCornerSphereClosesToThreeCylinderMitre() {
        val stepped = Booleans.subtract(
            box(20.0, 20.0, 20.0, name = "block"),
            box(10.0, 10.0, 10.0, Vec3(10.0, 10.0, 10.0), "step"),
        ).orThrow()
        val corner = Vec3(10.0, 10.0, 10.0)
        val edges = stepped.edges.filter {
            it.startVertex.position.distanceTo(corner) < 1e-6 || it.endVertex.position.distanceTo(corner) < 1e-6
        }
        assertEquals(3, edges.size, "three concave edges meeting at the inner corner")
        val rounded = Blends.fillet(stepped, edges, 3.0, "round").orThrow()
        val ball = rounded.faces.single { it.surface is Sphere }

        val healed = Resurfacing(rounded, Unrounding(setOf(ball.name), emptySet()), Tolerance.DEFAULT).result()

        assertEquals(emptyList(), BodyCheck.findingsSince(healed, listOf(rounded), Tolerance.DEFAULT).map { it.message })
        assertTrue(healed.faces.none { it.surface is Sphere }, "concave corner sphere removed")
        assertEquals(3, healed.faces.count { it.surface is Cylinder }, "all three concave fillet cylinders kept")
        assertEquals(rounded.faces.size - 1, healed.faces.size)

        // Exact analytic reference: the stepped block united with the three orthogonal concave fillet wedges.
        val mitre = concaveMitreReference(stepped, 3.0)
        assertNear(mitre.properties.volume, checkedProperties(healed).volume, 1e-6, "concave three-cylinder mitre volume")
        assertTrue(healed.properties.volume < rounded.properties.volume, "concave mitre removes material relative to the corner ball")
    }

    private fun convexMitreReference(block: Body, radius: Double): Body {
        val cutX = Booleans.subtract(
            box(20.0, radius, radius, Vec3(0.0, 20.0 - radius, 20.0 - radius), "wx"),
            cylinder(radius, 22.0, Frame(Vec3(-1.0, 20.0 - radius, 20.0 - radius), Vec3.Y, Vec3.Z), "cx"),
        ).orThrow()
        val cutY = Booleans.subtract(
            box(radius, 20.0, radius, Vec3(20.0 - radius, 0.0, 20.0 - radius), "wy"),
            cylinder(radius, 22.0, Frame(Vec3(20.0 - radius, -1.0, 20.0 - radius), Vec3.Z, Vec3.X), "cy"),
        ).orThrow()
        val cutZ = Booleans.subtract(
            box(radius, radius, 20.0, Vec3(20.0 - radius, 20.0 - radius, 0.0), "wz"),
            cylinder(radius, 22.0, Frame(Vec3(20.0 - radius, 20.0 - radius, -1.0), Vec3.X, Vec3.Y), "cz"),
        ).orThrow()
        return listOf(cutX, cutY, cutZ).fold(block) { acc, wedge -> Booleans.subtract(acc, wedge).orThrow() }
    }

    private fun concaveMitreReference(stepped: Body, radius: Double): Body {
        val addX = Booleans.subtract(
            box(10.0, radius, radius, Vec3(10.0, 10.0, 10.0), "wx"),
            cylinder(radius, 12.0, Frame(Vec3(9.0, 10.0 + radius, 10.0 + radius), Vec3.Y, Vec3.Z), "cx"),
        ).orThrow()
        val addY = Booleans.subtract(
            box(radius, 10.0, radius, Vec3(10.0, 10.0, 10.0), "wy"),
            cylinder(radius, 12.0, Frame(Vec3(10.0 + radius, 9.0, 10.0 + radius), Vec3.Z, Vec3.X), "cy"),
        ).orThrow()
        val addZ = Booleans.subtract(
            box(radius, radius, 10.0, Vec3(10.0, 10.0, 10.0), "wz"),
            cylinder(radius, 12.0, Frame(Vec3(10.0 + radius, 10.0 + radius, 9.0), Vec3.X, Vec3.Y), "cz"),
        ).orThrow()
        return listOf(addX, addY, addZ).fold(stepped) { acc, wedge -> Booleans.union(acc, wedge).orThrow() }
    }
}
