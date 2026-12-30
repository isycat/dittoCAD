package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ResizedInPlace
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.withRoundTries
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.OffsetFoldWork
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.fitsOffset
import dittocad.kernel.geometry.foldsOffset
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Counted work and parity tests for fast analytic refusals when a blend's ball cannot fit inside a curved face
 * (`Offsets.checkOffsetFits`, `RollingBall`, `ResizedInPlace`, `RoundAnew`, `RoundTries`), `BallPastAxis` control, and
 * O(1) cached `BSplineSurface.foldsOffset` turn-extreme queries.
 */
class FastRefusalWorkTest {
    /**
     * A block with a blind cylindrical pocket whose floor is tilted by 15 degrees so the concave rim is an Ellipse:
     * neither `Rim` nor `BallPastAxis` applies, routing both direct fillets and resizes through `RollingBall` / `RolledRound`.
     */
    private fun slantedPocketBlock(): Pair<Body, Pair<FaceName, FaceName>> {
        val block = Solids.box(Vec3(20.0, 20.0, 14.0), "b", Frame.WORLD).orThrow()
        val bore = Solids.cylinder(2.0, 12.0, "hole", Frame(Vec3(10.0, 10.0, 3.0), Vec3.X, Vec3.Y)).orThrow()
        val tilted = Frame.fromZ(Vec3(10.0, 10.0, 5.0), Vec3(sin(PI / 12.0), 0.0, cos(PI / 12.0)))
        val cutFrame = Frame(tilted.origin - tilted.x * 10.0 - tilted.y * 10.0, tilted.x, tilted.y)
        val cutBottom = Solids.box(Vec3(20.0, 20.0, 10.0), "tilt", cutFrame).orThrow()
        val slantBore = Booleans.intersect(bore, cutBottom, Tolerance.DEFAULT).orThrow()
        val pocketed = Booleans.subtract(block, slantBore, Tolerance.DEFAULT).orThrow()
        val wall = pocketed.faces.single { it.surface is Cylinder }.name
        val floor = pocketed.faces.single { face ->
            val plane = face.surface as? Plane ?: return@single false
            abs(plane.frame.z.z) in 0.1..0.99
        }.name
        return pocketed to (wall to floor)
    }

    /** The slanted pocket block with a small concave Pipe fillet already rolled along the elliptical bottom rim. */
    private fun filletedSlantedPocket(): Pair<Body, FaceName> {
        val (pocketed, pair) = slantedPocketBlock()
        val rim = Blends.edgesBetween(pocketed, pair.first, pair.second)
        val filleted = Blends.fillet(pocketed, rim, 0.3, "f", Tolerance.DEFAULT).orThrow()
        val roundFace = filleted.faces.single { it.surface is Pipe }.name
        return filleted to roundFace
    }

    /** A revolved cylinder (r=2) topped by a 45-degree cone: a 2.5 convex fillet reaches past the axis via `BallPastAxis`. */
    private fun chamferedPost(): Body = Solids.revolve(
        Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(2.0, 0.0), Vec2(2.0, 6.0), Vec2(0.5, 7.5), Vec2(0.0, 7.5))),
        Frame.WORLD,
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        2 * PI,
        "post",
    ).orThrow()

    private fun withUnrelated(body: Body, count: Int): Body {
        val boxes = (0 until count).map { i ->
            Solids.box(Vec3(1.0, 1.0, 1.0), "u$i", Frame(Vec3(100.0 + i * 3.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        }
        return Body(body.faces + boxes.flatMap { it.faces })
    }

    @Test
    fun oversizedBallInsideCurvedWallFailsWithoutTracingOrResurfacingAndPreservesPastAxis() {
        // Direct fillet with radius > pocket radius fails in RollingBall init with zero tracing and zero Booleans.
        val (pocketed, pair) = slantedPocketBlock()
        val rim = Blends.edgesBetween(pocketed, pair.first, pair.second)
        val traceBeforeFillet = TracingWork.cells
        val boolsBeforeFillet = BooleanWork.runs
        val direct = assertIs<Outcome.Failed>(Blends.fillet(pocketed, rim, 2.5, "big", Tolerance.DEFAULT))
        assertEquals(FailureKind.INVALID_INPUT, direct.failure.kind)
        assertTrue("ball does not fit inside a curved face" in direct.failure.message, direct.failure.message)
        assertEquals(0L, TracingWork.cells - traceBeforeFillet, "impossible ball must not trace offset intersections")
        assertEquals(0L, BooleanWork.runs - boolsBeforeFillet, "impossible ball must not run Booleans")

        // ResizedInPlace across all (crossed, runsOut) modes rejects static curved wall miss with 0 Resurfacing tries.
        val (filleted, roundFace) = filletedSlantedPocket()
        val inPlaceBefore = RoundWork.inPlaceTries
        withRoundTries {
            for (crossed in listOf(false, true)) {
                for (runsOut in listOf(false, true)) {
                    val out = assertIs<Outcome.Failed>(
                        ResizedInPlace.of(filleted, setOf(roundFace), 2.5, Tolerance.DEFAULT, crossed = crossed, runsOut = runsOut),
                    )
                    assertEquals(FailureKind.INVALID_INPUT, out.failure.kind)
                    assertTrue("ball does not fit inside a curved face" in out.failure.message, out.failure.message)
                }
            }
        }
        assertEquals(0L, RoundWork.inPlaceTries - inPlaceBefore, "in-place modes must fail before resurfacing and reuse static miss")

        // Full Rounds.resize fails cleanly with zero in-place resurfacing and zero tracing cells.
        val traceBeforeResize = TracingWork.cells
        val resized = assertIs<Outcome.Failed>(Rounds.resize(filleted, setOf(roundFace), 2.5, Tolerance.DEFAULT))
        assertEquals(FailureKind.INVALID_INPUT, resized.failure.kind)
        assertTrue("ball does not fit inside a curved face" in resized.failure.message, resized.failure.message)
        assertEquals(0L, RoundWork.inPlaceTries - inPlaceBefore)
        assertEquals(0L, TracingWork.cells - traceBeforeResize)

        // Control (KB-38): a convex round larger than an outer cylinder's radius still succeeds via BallPastAxis.
        val post = chamferedPost()
        val cyl = post.faces.single { it.surface is Cylinder }.name
        val cone = post.faces.single { it.surface is Cone }.name
        val ridge = Blends.edgesBetween(post, cyl, cone)
        val bigCap = assertIs<Outcome.Done<Body>>(Blends.fillet(post, ridge, 2.5, "cap", Tolerance.DEFAULT)).value
        assertEquals(emptyList(), BodyCheck.findings(bigCap))

        val smallCap = Blends.fillet(post, ridge, 0.3, "cap", Tolerance.DEFAULT).orThrow()
        val capFace = smallCap.faces.single { it.surface is Torus }.name
        val grownCap = assertIs<Outcome.Done<Body>>(Rounds.resize(smallCap, setOf(capFace), 2.5, Tolerance.DEFAULT)).value
        assertEquals(emptyList(), BodyCheck.findings(grownCap))
    }

    @Test
    fun oversizedBallRefusalScalesIndependentlyOfUnrelatedSolids() {
        fun measured(unrelated: Int): List<Long> {
            val (filleted, roundFace) = filletedSlantedPocket()
            val body = withUnrelated(filleted, unrelated)
            val inPlaceBefore = RoundWork.inPlaceTries
            val traceBefore = TracingWork.cells
            val boolsBefore = BooleanWork.runs
            val out = assertIs<Outcome.Failed>(Rounds.resize(body, setOf(roundFace), 2.5, Tolerance.DEFAULT))
            assertEquals(FailureKind.INVALID_INPUT, out.failure.kind)
            assertTrue("ball does not fit inside a curved face" in out.failure.message, out.failure.message)
            return listOf(
                RoundWork.inPlaceTries - inPlaceBefore,
                TracingWork.cells - traceBefore,
                BooleanWork.runs - boolsBefore,
            )
        }

        val small = measured(10)
        val large = measured(1_000)
        assertEquals(0L, small[0], "in-place resize must not resurface on static curved-wall miss")
        assertEquals(0L, small[1], "oversized curved-wall refusal must not trace offset intersections")
        assertEquals(small, large, "oversized curved-wall refusal work must not grow with unrelated solids")
    }

    @Test
    fun offsetFoldsCachesPrincipalTurnsAcrossThicknessesAndAnalyticFitsOffsetIsExact() {
        val cyl = Cylinder(Frame.WORLD, 2.0)
        assertTrue(cyl.fitsOffset(-1.5))
        assertFalse(cyl.fitsOffset(-2.0))
        assertFalse(cyl.fitsOffset(-2.5))
        assertTrue(cyl.fitsOffset(2.5))

        forgetLately()
        val knots = listOf(0.0, 0.0, 0.0, 0.0, 0.5, 1.0, 1.0, 1.0, 1.0)
        val n = knots.size - 4
        val surface = BSplineSurface(
            3,
            3,
            knots,
            knots,
            List(n) { i -> List(n) { j -> Vec3(i * 2.0, j * 2.0, sin(i * 0.8) * cos(j * 0.7)) } },
        )

        val scansBefore = OffsetFoldWork.scans
        assertFalse(surface.foldsOffset(0.0))
        assertFalse(surface.foldsOffset(0.01), "tiny offset should not fold")
        assertTrue(surface.foldsOffset(100.0), "huge positive offset should fold")
        assertTrue(surface.foldsOffset(-100.0), "huge negative offset should fold")
        for (k in 1..50) {
            surface.foldsOffset(0.45 + k * 0.002)
            surface.foldsOffset(-(0.45 + k * 0.002))
        }
        assertEquals(1L, OffsetFoldWork.scans - scansBefore, "100+ thicknesses on one B-spline surface must scan the grid once")

        val atHalf = surface.foldsOffset(-0.5)
        forgetLately()
        assertEquals(atHalf, surface.foldsOffset(-0.5), "recomputed result after forgetLately matches cached result")
        assertEquals(2L, OffsetFoldWork.scans - scansBefore)
    }
}
