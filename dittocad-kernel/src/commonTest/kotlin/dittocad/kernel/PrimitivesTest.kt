package dittocad.kernel

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.provenInside
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class PrimitivesTest {
    @Test
    fun aBoxHasExactMassProperties() {
        assertSolid(box(40.0, 30.0, 20.0), 24000.0, 5200.0, faces = 6, centroid = Vec3(20.0, 15.0, 10.0))
    }

    @Test
    fun aCylinderHasExactMassProperties() {
        val r = 15.0
        val h = 50.0
        assertSolid(
            cylinder(r, h),
            PI * r * r * h,
            2 * PI * r * r + 2 * PI * r * h,
            faces = 3,
            centroid = Vec3(0.0, 0.0, 25.0),
        )
    }

    @Test
    fun aTiltedCylinderAwayFromTheOriginKeepsItsVolume() {
        val frame = Frame.fromZ(Vec3(1000.0, -700.0, 300.0), Vec3(1.0, 2.0, 3.0))
        val body = cylinder(10.0, 30.0, frame)
        assertSolid(body, PI * 100.0 * 30.0, 2 * PI * 100.0 + 2 * PI * 10.0 * 30.0, faces = 3)
    }

    @Test
    fun anObroundWithAHoleHasExactVolume() {
        val r = 6.0
        val length = 40.0
        val outer = ProfileLoop.Path(
            Vec2(0.0, -r),
            listOf(
                Segment.LineTo(Vec2(length, -r)),
                Segment.ArcTo(Vec2(length, r), Vec2(length, 0.0), counterclockwise = true),
                Segment.LineTo(Vec2(0.0, r)),
                Segment.ArcTo(Vec2(0.0, -r), Vec2(0.0, 0.0), counterclockwise = true),
            ),
        )
        val hole = ProfileLoop.Round(Vec2(length / 2, 0.0), 3.0)
        val body = Solids.extrude(Profile(outer, listOf(hole)), Frame.WORLD, 10.0, "slot").orThrow()
        val section = 2 * r * length + PI * r * r - PI * 9.0
        val perimeter = 2 * length + 2 * PI * r + 2 * PI * 3.0
        assertSolid(body, section * 10.0, 2 * section + perimeter * 10.0, faces = 7)
    }

    @Test
    fun aConcaveArcProfileFacesTheRightWay() {
        val profile = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.LineTo(Vec2(20.0, 0.0)),
                    Segment.LineTo(Vec2(20.0, 20.0)),
                    Segment.ArcTo(Vec2(0.0, 20.0), Vec2(10.0, 20.0), counterclockwise = false),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                ),
            ),
        )
        val body = Solids.extrude(profile, Frame.WORLD, 5.0, "bite").orThrow()
        val section = 400.0 - PI * 100.0 / 2
        assertSolid(body, section * 5.0, 2 * section + (60.0 + PI * 10.0) * 5.0)
    }

    @Test
    fun pointsAreLocatedInsideOnAndOutside() {
        val body = cylinder(10.0, 20.0)
        assertEquals(Containment.INSIDE, body.locate(Vec3(1.0, 2.0, 3.0), dittocad.kernel.geometry.Tolerance.DEFAULT))
        assertEquals(
            Containment.BOUNDARY,
            body.locate(Vec3(10.0, 0.0, 5.0), dittocad.kernel.geometry.Tolerance.DEFAULT),
        )
        assertEquals(Containment.OUTSIDE, body.locate(Vec3(9.0, 9.0, 5.0), dittocad.kernel.geometry.Tolerance.DEFAULT))
    }

    @Test
    fun onlyAPointInsideIsProvenInside() {
        val body = cylinder(10.0, 20.0)
        val tolerance = dittocad.kernel.geometry.Tolerance.DEFAULT
        assertEquals(
            listOf(true, false, false),
            listOf(Vec3(1.0, 2.0, 3.0), Vec3(10.0, 0.0, 5.0), Vec3(9.0, 9.0, 5.0)).map { body.provenInside(it, tolerance) },
        )
    }

    @Test
    fun aZeroDistanceExtrusionExplainsItself() {
        val outcome = Solids.extrude(Profile.rectangle(10.0, 10.0), Frame.WORLD, 0.0, "flat")
        assertIs<Outcome.Failed>(outcome)
        assertEquals(FailureKind.INVALID_INPUT, outcome.failure.kind)
    }
}
