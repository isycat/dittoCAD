package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.LoftEnd
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LoftsTest {
    private val tol = Tolerance.DEFAULT

    private fun frameAt(z: Double, turnDeg: Double = 0.0, tiltXDeg: Double = 0.0, offsetX: Double = 0.0): Frame {
        val origin = Vec3(offsetX, 0.0, z)
        val turn = turnDeg * PI / 180.0
        val tilt = tiltXDeg * PI / 180.0
        val x0 = Vec3(cos(turn), sin(turn), 0.0)
        val y0 = Vec3(-sin(turn), cos(turn), 0.0)
        fun rotX(v: Vec3) = Vec3(v.x, v.y * cos(tilt) - v.z * sin(tilt), v.y * sin(tilt) + v.z * cos(tilt))
        return Frame(origin, rotX(x0), rotX(y0))
    }

    private fun square(side: Double = 20.0): Profile = Profile.rectangle(side, side, Vec2(-side / 2.0, -side / 2.0))

    private fun ellipseProfile(rx: Double, ry: Double): Profile {
        val e = Ellipse(Frame.WORLD, rx, ry)
        val sp = e.asSpline(0.0, TWO_PI, tol.linear)
        return Profile(ProfileLoop.Path(Vec2(rx, 0.0), listOf(Segment.CurveTo(Vec2(rx, 0.0), sp))))
    }

    private fun slotProfile(length: Double, width: Double): Profile {
        val a = (length - width) / 2.0
        val r = width / 2.0
        return Profile(
            ProfileLoop.Path(
                Vec2(-a, -r),
                listOf(
                    Segment.LineTo(Vec2(a, -r)),
                    Segment.ArcTo(Vec2(a, r), Vec2(a, 0.0), counterclockwise = true),
                    Segment.LineTo(Vec2(-a, r)),
                    Segment.ArcTo(Vec2(-a, -r), Vec2(-a, 0.0), counterclockwise = true),
                ),
            ),
        )
    }

    private fun lProfile(): Profile = Profile.polygon(
        listOf(Vec2(-10.0, -10.0), Vec2(10.0, -10.0), Vec2(10.0, -4.0), Vec2(-4.0, -4.0), Vec2(-4.0, 10.0), Vec2(-10.0, 10.0)),
    )

    private fun starProfile(): Profile = Profile.polygon(
        List(10) { k ->
            val r = if (k % 2 == 0) 12.0 else 5.0
            val a = PI / 2.0 + PI * k / 5.0
            Vec2(r * cos(a), r * sin(a))
        },
    )

    private fun assertSound(body: Body, expectedVolume: Double, relTol: Double = 1e-3) {
        val findings = BodyCheck.findings(body, tol)
        assertEquals(emptyList(), findings, "expected clean body, got: $findings")
        val vol = MassProperties.of(body).volume
        val rel = abs(vol - expectedVolume) / expectedVolume
        assertTrue(rel <= relTol, "volume $vol differs from expected $expectedVolume by ${rel * 100}%")
    }

    @Test
    fun analyticCylinderAndFrustumLofts() {
        val cyl = Solids.loft(
            listOf(
                LoftSection.Planar(Profile.circle(10.0), frameAt(0.0)),
                LoftSection.Planar(Profile.circle(10.0), frameAt(30.0, turnDeg = 45.0)),
            ),
            "cyl",
        ).orThrow()
        assertSound(cyl, PI * 100.0 * 30.0, 1e-5)
        assertEquals(1, cyl.faces.count { it.surface is Cylinder })
        assertEquals(2, cyl.faces.count { it.surface is Plane })

        val frustum = Solids.loft(
            listOf(
                LoftSection.Planar(Profile.circle(10.0), frameAt(0.0)),
                LoftSection.Planar(Profile.circle(20.0), frameAt(30.0)),
                LoftSection.Planar(Profile.circle(5.0), frameAt(60.0)),
            ),
            "frustum",
            ruled = true,
        ).orThrow()
        assertSound(frustum, 38484.510006, 1e-5)
        assertEquals(2, frustum.faces.count { it.surface is Cone })
    }

    @Test
    fun analyticPlanarFrustumAndPyramidLofts() {
        val rect = Profile.rectangle(30.0, 10.0, Vec2(-15.0, -5.0))
        val boxFrustum = Solids.loft(
            listOf(
                LoftSection.Planar(square(), frameAt(0.0)),
                LoftSection.Planar(rect, frameAt(30.0)),
            ),
            "frustum_rect",
        ).orThrow()
        assertEquals(6, boxFrustum.faces.count { it.surface is Plane })
        assertSound(boxFrustum, 11000.0, 1e-5)

        val coneApex = Solids.loft(
            listOf(
                LoftSection.Planar(Profile.circle(10.0), frameAt(0.0)),
                LoftSection.Point(Vec3(0.0, 0.0, 30.0)),
            ),
            "cone_apex",
        ).orThrow()
        assertEquals(1, coneApex.faces.count { it.surface is Cone })
        assertSound(coneApex, PI * 100.0 * 30.0 / 3.0, 1e-5)

        val pyramid = Solids.loft(
            listOf(
                LoftSection.Planar(square(), frameAt(0.0)),
                LoftSection.Point(Vec3(0.0, 0.0, 30.0)),
            ),
            "pyramid",
        ).orThrow()
        assertEquals(5, pyramid.faces.count { it.surface is Plane })
        assertSound(pyramid, 4000.0, 1e-5)

        val ellipseApex = Solids.loft(
            listOf(
                LoftSection.Planar(ellipseProfile(15.0, 6.0), frameAt(0.0)),
                LoftSection.Point(Vec3(0.0, 0.0, 30.0)),
            ),
            "ellipse_apex",
        ).orThrow()
        assertSound(ellipseApex, PI * 15.0 * 6.0 * 30.0 / 3.0, 1e-4)

        val slotApex = Solids.loft(
            listOf(
                LoftSection.Planar(slotProfile(30.0, 10.0), frameAt(0.0)),
                LoftSection.Point(Vec3(0.0, 0.0, 30.0)),
            ),
            "slot_apex",
        ).orThrow()
        assertSound(slotApex, 2785.398164, 1e-4)
    }

    @Test
    fun squareToCircleAndTiltedSeamAlignment() {
        val sqToCirc = Solids.loft(
            listOf(
                LoftSection.Planar(Profile.circle(10.0), frameAt(0.0)),
                LoftSection.Planar(square(), frameAt(30.0)),
            ),
            "sq_circ",
        ).orThrow()
        assertSound(sqToCirc, 10742.857918, 5e-3)

        val tilted = Solids.loft(
            listOf(
                LoftSection.Planar(Profile.circle(10.0), frameAt(0.0)),
                LoftSection.Planar(Profile.circle(10.0), frameAt(30.0, tiltXDeg = 30.0)),
            ),
            "tilted",
        ).orThrow()
        assertSound(tilted, 8793.437571, 1e-4)

        val twistedSquare = Solids.loft(
            listOf(
                LoftSection.Planar(square(), frameAt(0.0)),
                LoftSection.Planar(square(), frameAt(30.0, turnDeg = 45.0)),
            ),
            "twisted_sq",
        ).orThrow()
        assertSound(twistedSquare, 10828.427125, 1e-4)
    }

    @Test
    fun threeSectionSmoothCurvedAndEndTangencyLofts() {
        val smooth3 = Solids.loft(
            listOf(
                LoftSection.Planar(square(), frameAt(0.0)),
                LoftSection.Planar(Profile.circle(10.0), frameAt(30.0)),
                LoftSection.Planar(square(), frameAt(60.0)),
            ),
            "smooth3",
        ).orThrow()
        assertSound(smooth3, 20615.1209, 5e-3)

        val circles3 = Solids.loft(
            listOf(
                LoftSection.Planar(Profile.circle(10.0), frameAt(0.0)),
                LoftSection.Planar(Profile.circle(20.0), frameAt(30.0)),
                LoftSection.Planar(Profile.circle(5.0), frameAt(60.0)),
            ),
            "circles3",
        ).orThrow()
        assertSound(circles3, 50233.96, 2e-2)

        val tangentEnds = Solids.loft(
            listOf(
                LoftSection.Planar(square(), frameAt(0.0)),
                LoftSection.Planar(Profile.circle(10.0), frameAt(30.0)),
            ),
            "normal_ends",
            startEnd = LoftEnd.Normal(1.0),
            finishEnd = LoftEnd.Normal(1.0),
        ).orThrow()
        assertSound(tangentEnds, 10735.8869, 1e-2)
    }

    @Test
    fun multiLoopThroughHoleAndConcaveMixedLofts() {
        val annulus = Profile(ProfileLoop.Round(Vec2(0.0, 0.0), 10.0), listOf(ProfileLoop.Round(Vec2(0.0, 0.0), 5.0, false)))
        val sqHole = Profile(square().outer, listOf(ProfileLoop.Round(Vec2(0.0, 0.0), 4.0, false)))

        val tube = Solids.loft(
            listOf(
                LoftSection.Planar(annulus, frameAt(0.0)),
                LoftSection.Planar(annulus, frameAt(30.0)),
            ),
            "tube",
        ).orThrow()
        assertSound(tube, PI * (100.0 - 25.0) * 30.0, 1e-5)

        val mixedHole = Solids.loft(
            listOf(
                LoftSection.Planar(annulus, frameAt(0.0)),
                LoftSection.Planar(sqHole, frameAt(30.0)),
            ),
            "mixed_hole",
        ).orThrow()
        assertSound(mixedHole, 8826.4864, 5e-3)

        val concave = Solids.loft(
            listOf(
                LoftSection.Planar(lProfile(), frameAt(0.0)),
                LoftSection.Planar(starProfile(), frameAt(30.0)),
            ),
            "l_to_star",
        ).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(concave, tol))
        assertTrue(MassProperties.of(concave).volume > 1000.0)
    }

    @Test
    fun rotatedRationalEllipseAndExtremeThreeSectionBulgeLofts() {
        val flippedEllipse = Solids.loft(
            listOf(
                LoftSection.Planar(ellipseProfile(15.0, 6.0), frameAt(0.0)),
                LoftSection.Planar(ellipseProfile(15.0, 6.0), frameAt(30.0, turnDeg = 180.0)),
            ),
            "rot_ellipse",
        ).orThrow()
        assertSound(flippedEllipse, PI * 15.0 * 6.0 * 30.0, 1e-4)

        val ellipseToL = Solids.loft(
            listOf(
                LoftSection.Planar(ellipseProfile(15.0, 6.0), frameAt(0.0)),
                LoftSection.Planar(lProfile(), frameAt(30.0, turnDeg = 45.0)),
            ),
            "ellipse_l",
        ).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(ellipseToL, tol))
        assertTrue(MassProperties.of(ellipseToL).volume > 5000.0)

        val stepFlange = Solids.loft(
            listOf(
                LoftSection.Planar(Profile.circle(2.0), frameAt(0.0)),
                LoftSection.Planar(Profile.circle(2.0), frameAt(10.0)),
                LoftSection.Planar(Profile.circle(20.0), frameAt(20.0)),
            ),
            "step_flange",
        ).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(stepFlange, tol))
        assertTrue(MassProperties.of(stepFlange).volume > 1000.0)

        val mixed3 = Solids.loft(
            listOf(
                LoftSection.Planar(Profile.circle(10.0), frameAt(0.0)),
                LoftSection.Planar(square(), frameAt(30.0)),
                LoftSection.Planar(ellipseProfile(15.0, 6.0), frameAt(60.0)),
            ),
            "mixed3",
        ).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(mixed3, tol))
        assertTrue(MassProperties.of(mixed3).volume > 10000.0)
    }

    @Test
    fun invalidInputsAreRefused() {
        val oneSection = Solids.loft(listOf(LoftSection.Planar(square(), frameAt(0.0))), "bad1")
        assertIs<Outcome.Failed>(oneSection)
        assertEquals(FailureKind.INVALID_INPUT, oneSection.failure.kind)

        val twoPoints = Solids.loft(listOf(LoftSection.Point(Vec3.ZERO), LoftSection.Point(Vec3(0.0, 0.0, 10.0))), "bad2")
        assertIs<Outcome.Failed>(twoPoints)
        assertEquals(FailureKind.INVALID_INPUT, twoPoints.failure.kind)

        val middlePoint = Solids.loft(
            listOf(
                LoftSection.Planar(square(), frameAt(0.0)),
                LoftSection.Point(Vec3(0.0, 0.0, 15.0)),
                LoftSection.Planar(square(), frameAt(30.0)),
            ),
            "bad3",
        )
        assertIs<Outcome.Failed>(middlePoint)
        assertEquals(FailureKind.INVALID_INPUT, middlePoint.failure.kind)

        val badMag = Solids.loft(
            listOf(
                LoftSection.Planar(square(), frameAt(0.0)),
                LoftSection.Planar(square(), frameAt(30.0)),
            ),
            "bad4",
            startEnd = LoftEnd.Normal(-1.0),
        )
        assertIs<Outcome.Failed>(badMag)
        assertEquals(FailureKind.INVALID_INPUT, badMag.failure.kind)

        val nonFinite = Solids.loft(
            listOf(
                LoftSection.Planar(square(), frameAt(0.0)),
                LoftSection.Point(Vec3(Double.NaN, 0.0, 10.0)),
            ),
            "bad5",
        )
        assertIs<Outcome.Failed>(nonFinite)
        assertEquals(FailureKind.INVALID_INPUT, nonFinite.failure.kind)
    }

    private fun creasesIn(body: Body): List<Double> = body.edges.mapNotNull { edge ->
        val faces = body.facesOf[edge].orEmpty()
        if (faces.size != 2) return@mapNotNull null
        val p = edge.midpoint
        val deg = acos((faces[0].normalAt(p) dot faces[1].normalAt(p)).coerceIn(-1.0, 1.0)) * 180.0 / PI
        deg.takeIf { it in 0.5..10.0 }
    }

    @Test
    fun rotatedSlotWithChangingAspectAvoidsSpeedRatioCreases() {
        val lofted = Solids.loft(
            listOf(
                LoftSection.Planar(slotProfile(30.0, 10.0), frameAt(0.0)),
                LoftSection.Planar(slotProfile(20.0, 14.0), frameAt(25.0, turnDeg = 35.0)),
            ),
            "slot_twist",
        ).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(lofted, tol))
        assertTrue(MassProperties.of(lofted).volume > 3000.0)
        assertEquals(emptyList(), creasesIn(lofted), "expected smooth loft without speed-ratio creases")
    }

    @Test
    fun swappedAdjacentPieceLengthsAvoidPinchedLateralCreases() {
        fun notchedHex(shortFirst: Boolean): Profile {
            val bevel = 0.2
            val pts = if (shortFirst) {
                listOf(Vec2(-5.0, -5.0), Vec2(-5.0 + bevel, -4.8), Vec2(5.0, -5.0), Vec2(5.0, 5.0), Vec2(5.0 - bevel, 4.8), Vec2(-5.0, 5.0))
            } else {
                listOf(Vec2(-5.0, -5.0), Vec2(5.0 - bevel, -4.8), Vec2(5.0, -5.0), Vec2(5.0, 5.0), Vec2(-5.0 + bevel, 4.8), Vec2(-5.0, 5.0))
            }
            return Profile.polygon(pts)
        }
        val lofted = Solids.loft(
            listOf(
                LoftSection.Planar(notchedHex(shortFirst = false), frameAt(0.0)),
                LoftSection.Planar(notchedHex(shortFirst = true), frameAt(15.0)),
            ),
            "swapped_bevel",
        ).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(lofted, tol))
        assertTrue(MassProperties.of(lofted).volume > 1000.0)
        assertEquals(emptyList(), creasesIn(lofted), "expected no pinched lateral rail creases")
    }

    @Test
    fun threeSectionBarrelLoftAvoidsOutwardCapFlare() {
        val lofted = Solids.loft(
            listOf(
                LoftSection.Planar(Profile.circle(4.0), frameAt(0.0)),
                LoftSection.Planar(Profile.circle(20.0), frameAt(3.0)),
                LoftSection.Planar(Profile.circle(4.0), frameAt(6.0)),
            ),
            "sharp_barrel",
        ).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(lofted, tol))
        assertTrue(MassProperties.of(lofted).volume > 1000.0)
        assertEquals(emptyList(), creasesIn(lofted), "expected monotone skinning to prevent grazing cap flare")
    }

    @Test
    fun threeSectionMixedSplineAndArcLoftKeepsBoundaryEdgesOnSkinnedSurfaces() {
        val hexCurveLoop = ProfileLoop.Path(
            Vec2(10.0, 0.0),
            (0 until 6).map { k ->
                val a0 = k * PI / 3.0
                val a1 = (k + 1) * PI / 3.0
                val p0 = Vec3(10.0 * cos(a0), 7.0 * sin(a0), 0.0)
                val p3 = Vec3(10.0 * cos(a1), 7.0 * sin(a1), 0.0)
                val t0 = Vec3(-10.0 * sin(a0), 7.0 * cos(a0), 0.0) * (PI / 9.0)
                val t1 = Vec3(-10.0 * sin(a1), 7.0 * cos(a1), 0.0) * (PI / 9.0)
                val curve = BSplineCurve(
                    3,
                    listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
                    listOf(p0, p0 + t0, p3 - t1, p3),
                )
                Segment.CurveTo(Vec2(p3.x, p3.y), curve)
            },
        )
        val lofted = Solids.loft(
            listOf(
                LoftSection.Planar(Profile(hexCurveLoop), frameAt(0.0)),
                LoftSection.Planar(slotProfile(18.0, 10.0), frameAt(8.0)),
                LoftSection.Planar(Profile.circle(6.0), frameAt(16.0)),
            ),
            "mixed_spline_arc",
        ).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(lofted, tol))
        assertTrue(MassProperties.of(lofted).volume > 1000.0)
    }

    /** A side between an arc and a rectangle's edge is a patch of two pieces: its straight edges cross from one to the other. */
    @Test
    fun aSideOfTwoPiecesMeasuresAsItsPiecesDo() {
        val sections =
            listOf(
                LoftSection.Planar(Profile.circle(6.0), frameAt(0.0)),
                LoftSection.Planar(Profile.rectangle(20.0, 14.0, Vec2(-10.0, 0.0)), frameAt(20.0)),
            )
        val body = Solids.loft(sections, "l").orThrow()
        val sides = body.faces.filter { it.surface is BSplineSurface }
        assertTrue(sides.any { (it.surface as BSplineSurface).breaksU.size > 2 }, "no side of two pieces")
        for (side in sides) {
            val patch = side.surface as BSplineSurface
            val (stepsU, stepsV) = listOf(patch.breaksU, patch.breaksV).map { breaks -> breaks.zipWithNext().flatMap(::middles) }
            val summed = stepsU.sumOf { (u, du) ->
                stepsV.sumOf { (v, dv) ->
                    val (su, sv) = patch.derivatives(Vec2(u, v))
                    (patch.point(Vec2(u, v)) dot (su cross sv)) * du * dv / 3.0
                }
            }
            assertNear(abs(summed), abs(side.measure.volume), relative = 1e-5, what = side.name.value)
        }
    }

    /** The middles of small steps from one parameter to another, and the step. */
    private fun middles(ends: Pair<Double, Double>): List<Pair<Double, Double>> {
        val step = (ends.second - ends.first) / 200
        return List(200) { ends.first + (it + 0.5) * step to step }
    }
}
