package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.CylinderStops
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CylinderStopsTest {
    private val fit = Tolerance.DEFAULT
    private val wall = 0.5
    private val radius = 2.0
    private val supportRadius = 10.0

    private fun branch(): Body {
        val stock = cylinder(supportRadius, 20.0)
        val start = Vec2(0.0, 0.0)
        val path = listOf(
            Segment.LineTo(Vec2(radius, 0.0)),
            Segment.ArcTo(Vec2(0.0, radius), start, true),
            Segment.LineTo(start),
        )
        val frame = Frame(Vec3(0.0, 3.0, 5.0), Vec3.Y, Vec3.Z)
        val piece = Solids.extrude(Profile(ProfileLoop.Path(start, path)), frame, 14.0, "branch").orThrow()
        return Booleans.union(stock, piece).orThrow()
    }

    @Test
    fun theEndOfTheWallFollowsTheOtherCylinder() {
        val part = branch()
        val face = part.faces.single { (it.surface as? Cylinder)?.radius == radius }
        val tube = face.surface as Cylinder
        val support = part.facesBeside(face).single { it.surface is Cylinder }
        assertNull(CylinderStops(setOf(support.name), fit, part::facesOn).on(face, wall, wall))
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
            val body = Body(part.faces + others)
            var seen = 0
            val stops = CylinderStops(emptySet(), fit) {
                seen++
                body.facesOn(it)
            }
            val stop = assertNotNull(stops.on(face, wall, wall))
            val tool = assertNotNull(
                stop.wall { from, to ->
                    val base = tube.frame.copy(origin = tube.frame.origin + tube.frame.z * from)
                    cylinder(radius, to - from, base, "test")
                },
            )
            assertTrue(checkedProperties(tool).volume > 0.0)
            val limit = tool.faces.single { !it.forward && it.surface is Cylinder }
            assertNear(supportRadius - wall, (limit.surface as Cylinder).radius)
            assertNear(14.0, tool.bounds.max.x)
            seen
        }
        assertEquals(listOf(1, 1), counts)
    }
}
