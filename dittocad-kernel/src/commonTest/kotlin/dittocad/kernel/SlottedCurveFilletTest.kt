package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.DroppedException
import dittocad.kernel.diagnostics.whileStillWanted
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Curved-edge fillets ending against planar slot walls, concave B-spline fillets, and Boolean cancellation checks.
 */
class SlottedCurveFilletTest {
    @Test
    fun aCurvedEdgeFilletEndingAgainstTiltedSlotWallsStaysFlushAndMovable() {
        val shank = Solids.cylinder(2.0, 6.0, "shank", Frame(Vec3(0.0, 0.0, -3.0), Vec3.X, Vec3.Y)).orThrow()
        val arch = Solids.cylinder(3.0, 8.0, "arch", Frame(Vec3(0.0, -4.0, -0.5), Vec3.Z, Vec3.X)).orThrow()
        val head = Booleans.intersect(shank, arch).orThrow()
        val slot = box(0.8, 6.0, 4.0, Vec3(-0.4, -3.0, 0.4), "slot")
        val slotted = Booleans.subtract(head, slot).orThrow()
        val cyls = slotted.faces.filter { it.surface is Cylinder }
        val shankFace = cyls.single { (it.surface as Cylinder).radius < 2.5 }
        val archFaces = cyls.filter { (it.surface as Cylinder).radius > 2.5 }
        val edges = archFaces.flatMap { Blends.edgesBetween(slotted, shankFace.name, it.name) }
        assertTrue(edges.size >= 2, "slot splits the domed rim into separate open curved edges")
        val filleted = Blends.filletMade(slotted, edges, 0.3, "f").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(filleted), "slotted curved-edge fillet is valid")
        assertTrue(checkedProperties(filleted).volume < checkedProperties(slotted).volume, "convex fillet removes material")
        assertEquals(emptyList(), newCreases(slotted, filleted), "flush slot-wall clipping leaves no shallow creases")
        val moved = Shells.moveFace(filleted, shankFace.name, 0.2).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(moved), "dragging the cylinder after a slotted curved fillet stays valid")
        assertTrue(checkedProperties(moved).volume > checkedProperties(filleted).volume, "outward cylinder drag adds material")
    }

    @Test
    fun aConcaveFilletBetweenCurvedBSplineFacesStaysTuckedInside() {
        val baseArc = BSplineCurve(
            2,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(Vec3(12.0, 0.0, 0.0), Vec3(6.0, 1.2, 0.0), Vec3(0.0, 0.0, 0.0)),
        )
        val baseProfile = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.LineTo(Vec2(0.0, -3.0)),
                    Segment.LineTo(Vec2(12.0, -3.0)),
                    Segment.LineTo(Vec2(12.0, 0.0)),
                    Segment.CurveTo(Vec2(0.0, 0.0), baseArc),
                ),
            ),
        )
        val base = Solids.extrude(baseProfile, Frame(Vec3(0.0, 10.0, 0.0), Vec3.X, Vec3.Z), 10.0, "base").orThrow()
        val wallArc = BSplineCurve(
            2,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(Vec3(0.0, 5.0, 0.0), Vec3(6.0, 3.8, 0.0), Vec3(12.0, 5.0, 0.0)),
        )
        val wallProfile = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 10.0),
                listOf(
                    Segment.LineTo(Vec2(0.0, 5.0)),
                    Segment.CurveTo(Vec2(12.0, 5.0), wallArc),
                    Segment.LineTo(Vec2(12.0, 10.0)),
                    Segment.LineTo(Vec2(0.0, 10.0)),
                ),
            ),
        )
        val wall = Solids.extrude(wallProfile, Frame(Vec3(0.0, 0.0, -3.0), Vec3.X, Vec3.Y), 8.0, "wall").orThrow()
        val joined = Booleans.union(base, wall).orThrow()
        val edge = joined.edges.single { e ->
            val pair = joined.facesOn(e)
            pair.size == 2 && pair.all { it.surface is BSplineSurface }
        }
        val filleted = Blends.filletMade(joined, listOf(edge), 0.5, "f").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(filleted), "concave B-spline fillet is valid")
        assertTrue(checkedProperties(filleted).volume > checkedProperties(joined).volume, "concave fillet adds material")
        assertTrue(
            filleted.faces.none { it.name.value.startsWith("f.first") || it.name.value.startsWith("f.second") },
            "tucked back faces stay strictly inside the solid",
        )
    }

    @Test
    fun booleanClassificationStopsPromptlyWhenCancelled() {
        val target = box(20.0, 20.0, 20.0, Vec3.ZERO, "target")
        val tool = box(8.0, 8.0, 24.0, Vec3(6.0, 6.0, -2.0), "tool")
        assertFailsWith<DroppedException> {
            whileStillWanted({ false }) {
                Booleans.subtract(target, tool).orThrow()
            }
        }
        val cyl = Solids.cylinder(3.0, 24.0, "hole", Frame(Vec3(10.0, 10.0, -2.0), Vec3.X, Vec3.Y)).orThrow()
        var checks = 0
        assertFailsWith<DroppedException> {
            whileStillWanted({ ++checks <= 2 }) {
                Booleans.subtract(target, cyl).orThrow()
            }
        }
        assertEquals(3, checks, "arrangement stops on the first check past the cancellation point")
    }

    private fun newCreases(before: Body, after: Body): List<Double> {
        val old = before.edges.toHashSet()
        return after.edges.filter { it !in old }.mapNotNull { edge ->
            val pair = after.facesOn(edge).takeIf { it.size == 2 } ?: return@mapNotNull null
            val deg = acos((pair[0].normalAt(edge.midpoint) dot pair[1].normalAt(edge.midpoint)).coerceIn(-1.0, 1.0)) * 180.0 / PI
            deg.takeIf { abs(deg - 90.0) > 80.0 && deg > 0.5 && deg < 179.5 }
        }
    }
}
