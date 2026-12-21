package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.CarriedCut
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Partial-sector concave bore expansion into a parallel-walled slot, and moving a flat slot floor up along a revolved
 * closed B-spline dome whose seam ends on the floor.
 */
class SectorBoreAndSeamMoveTest {
    @Test
    fun aConcaveBoreOpeningIntoAParallelSlotExpandsCleanly() {
        val part = slottedBoreHousing(BORE_RADIUS)
        val expected = slottedBoreHousing(BORE_RADIUS + EXPAND_BY)
        val boreFace = part.faces.single { face ->
            val cyl = face.surface as? Cylinder
            cyl != null && !face.forward && abs(cyl.radius - BORE_RADIUS) < 1e-6
        }
        val moved = Shells.moveFace(part, boreFace.name, -EXPAND_BY).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(moved), "expanded slotted bore is valid")
        assertFalse(CarriedCut.hasNewShallowAngle(part, moved), "no shallow crease created")
        assertTrue(
            moved.faces.none { "~csec" in it.name.value && it.surface is Plane },
            "no artificial planar cap from the revolved sector tool survives",
        )
        val movedBore = moved.faces.single { face ->
            val cyl = face.surface as? Cylinder
            cyl != null && !face.forward && abs(cyl.radius - (BORE_RADIUS + EXPAND_BY)) < 1e-6
        }
        assertNear(BORE_RADIUS + EXPAND_BY, (movedBore.surface as Cylinder).radius, 1e-6, "expanded bore radius")
        assertNear(checkedProperties(expected).volume, checkedProperties(moved).volume, 1e-3, "expanded volume matches direct bore")
    }

    @Test
    fun aSlotFloorMeetingARevolvedSplineDomeMovesAlongTheSeamWithoutFins() {
        val analytic = slottedDome(asSpline = false)
        val spline = slottedDome(asSpline = true)
        val floorAnalytic = analytic.faces.single { face ->
            face.surface is Plane && abs(face.bounds.center.z - SLOT_FLOOR_Z) < 1e-6
        }
        val floorSpline = spline.faces.single { face ->
            face.surface is Plane && abs(face.bounds.center.z - SLOT_FLOOR_Z) < 1e-6
        }
        val expected = Shells.moveFace(analytic, floorAnalytic.name, FLOOR_LIFT).orThrow()
        val moved = Shells.moveFace(spline, floorSpline.name, FLOOR_LIFT).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(moved), "moved slot floor on spline dome is valid")
        assertFalse(CarriedCut.hasNewShallowAngle(spline, moved), "no shallow crease created")
        assertNear(checkedProperties(expected).volume, checkedProperties(moved).volume, 1e-4, "volume matches analytic sphere dome")
        assertTrue(moved.bounds.max.x <= DOME_RADIUS + 1e-5, "no protruding fin outside the dome")
        val movedFloor = moved.faces.single { face ->
            face.surface is Plane && abs(face.bounds.center.z - (SLOT_FLOOR_Z + FLOOR_LIFT)) < 1e-6
        }
        val expectedRadius = sqrt(DOME_RADIUS * DOME_RADIUS - (SLOT_FLOOR_Z + FLOOR_LIFT) * (SLOT_FLOOR_Z + FLOOR_LIFT))
        val curvedEdges = movedFloor.edges.filter { it.curve is Circle }
        assertTrue(curvedEdges.isNotEmpty(), "moved floor keeps exact coaxial circle intersections with the spline dome")
        curvedEdges.forEach { edge ->
            assertNear(expectedRadius, (edge.curve as Circle).radius, 1e-5, "coaxial circle radius at lifted floor")
        }
    }

    @Test
    fun aFilletOnAShiftedSlotFloorMeetingASplineDomeSucceedsAlongItsSeam() {
        val analytic = slottedDome(asSpline = false)
        val spline = slottedDome(asSpline = true)
        val lift = Vec3(0.0, 0.0, FLOOR_LIFT)
        val shiftedAnalytic = Shells.shiftFace(
            analytic,
            analytic.faces.single { it.surface is Plane && abs(it.bounds.center.z - SLOT_FLOOR_Z) < 1e-6 }.name,
            lift,
        ).orThrow()
        val shiftedSpline = Shells.shiftFace(
            spline,
            spline.faces.single { it.surface is Plane && abs(it.bounds.center.z - SLOT_FLOOR_Z) < 1e-6 }.name,
            lift,
        ).orThrow()
        val liftedZ = SLOT_FLOOR_Z + FLOOR_LIFT
        val floorAnalytic = shiftedAnalytic.faces.single { it.surface is Plane && abs(it.bounds.center.z - liftedZ) < 1e-6 }
        val domeAnalytic = shiftedAnalytic.faces.single { it.surface is Sphere }
        val floorSpline = shiftedSpline.faces.single { it.surface is Plane && abs(it.bounds.center.z - liftedZ) < 1e-6 }
        val domeSpline = shiftedSpline.faces.single { it.surface is BSplineSurface }
        val analyticEdges = shiftedAnalytic.edges.filter { edge ->
            val fs = shiftedAnalytic.facesOn(edge)
            floorAnalytic in fs && domeAnalytic in fs
        }
        val splineEdges = shiftedSpline.edges.filter { edge ->
            val fs = shiftedSpline.facesOn(edge)
            floorSpline in fs && domeSpline in fs
        }
        val expected = Blends.fillet(shiftedAnalytic, analyticEdges, EXPAND_BY, "rim").orThrow()
        val filleted = Blends.fillet(shiftedSpline, splineEdges, EXPAND_BY, "rim").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(filleted), "filleted spline dome slot floor is valid")
        assertFalse(CarriedCut.hasNewShallowAngle(shiftedSpline, filleted), "no shallow crease created")
        assertNear(checkedProperties(expected).volume, checkedProperties(filleted).volume, 1e-3, "volume matches analytic sphere fillet")
    }

    private fun slottedBoreHousing(boreRadius: Double): Body {
        val housing = box(40.0, 40.0, 20.0, Vec3(-20.0, -20.0, 0.0), "housing")
        val bore = Solids.cylinder(boreRadius, 24.0, "bore", Frame(Vec3(0.0, 0.0, -2.0), Vec3.X, Vec3.Y)).orThrow()
        val slot = box(4.0, 24.0, 24.0, Vec3(-2.0, 0.0, -2.0), "slot")
        val cross = Solids.cylinder(3.0, 24.0, "cross", Frame(Vec3(0.0, 0.0, 10.0), Vec3.Y, Vec3.Z)).orThrow()
        val bored = Booleans.subtract(housing, bore).orThrow()
        val slotted = Booleans.subtract(bored, slot).orThrow()
        return Booleans.subtract(slotted, cross).orThrow()
    }

    private fun slottedDome(asSpline: Boolean): Body {
        val topAngle = PI / 3.0
        val topR = DOME_RADIUS * cos(topAngle)
        val topZ = DOME_RADIUS * sin(topAngle)
        val profile = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.LineTo(Vec2(DOME_RADIUS, 0.0)),
                    Segment.ArcTo(Vec2(topR, topZ), Vec2(0.0, 0.0), true),
                    Segment.LineTo(Vec2(0.0, topZ)),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                ),
            ),
        )
        val dome = Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2.0 * PI, "dome")
            .orThrow()
        val slot = box(14.0, 1.2, 4.0, Vec3(-7.0, -0.6, SLOT_FLOOR_Z), "slot")
        val slotted = Booleans.subtract(dome, slot).orThrow()
        if (!asSpline) return slotted
        val surface = rationalSphereBand(DOME_RADIUS, topAngle)
        return Body(
            slotted.faces.map { face ->
                if (face.surface !is Sphere) {
                    face
                } else {
                    val sample = face.edges.first().midpoint
                    val forward = (surface.normal(surface.parameters(sample)) dot face.normalAt(sample)) > 0.0
                    Face(surface, forward, face.loops, face.name)
                }
            },
        )
    }

    /** Exact rational degree-2x2 B-spline patch of a sphere of [radius] over latitude `0..topAngle`, with its seam at `u = 0`. */
    private fun rationalSphereBand(radius: Double, topAngle: Double): BSplineSurface {
        val wOct = sqrt(0.5)
        val uRing = listOf(
            Triple(1.0, 0.0, 1.0),
            Triple(1.0, 1.0, wOct),
            Triple(0.0, 1.0, 1.0),
            Triple(-1.0, 1.0, wOct),
            Triple(-1.0, 0.0, 1.0),
            Triple(-1.0, -1.0, wOct),
            Triple(0.0, -1.0, 1.0),
            Triple(1.0, -1.0, wOct),
            Triple(1.0, 0.0, 1.0),
        )
        val half = topAngle * 0.5
        val vArc = listOf(
            Triple(radius, 0.0, 1.0),
            Triple(radius, radius * tan(half), cos(half)),
            Triple(radius * cos(topAngle), radius * sin(topAngle), 1.0),
        )
        val uKnots = listOf(0.0, 0.0, 0.0, 0.25, 0.25, 0.5, 0.5, 0.75, 0.75, 1.0, 1.0, 1.0)
        val vKnots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val net = uRing.map { (ux, uy, _) ->
            vArc.map { (vr, vz, _) -> Vec3(vr * ux, vr * uy, vz) }
        }
        val weights = uRing.map { (_, _, wu) ->
            vArc.map { (_, _, wv) -> wu * wv }
        }
        return BSplineSurface(2, 2, uKnots, vKnots, net, weights)
    }

    private companion object {
        const val BORE_RADIUS = 10.0
        const val EXPAND_BY = 0.5
        const val DOME_RADIUS = 5.0
        const val SLOT_FLOOR_Z = 2.5
        const val FLOOR_LIFT = 0.5
    }
}
