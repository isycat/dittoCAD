package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.Splits
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A fillet resize whose requested radius collapses a fixed non-coaxial curved support face fails before chain removal
 * and skips in-place and wedge fallbacks, with work independent of unrelated shells in the document.
 */
class BallFitResizeWorkTest {
    private fun slantedPostFillet(): Pair<Body, FaceName> {
        val axis = Vec3(0.3, 0.0, 1.0).normalized()
        val cylinder = Solids.cylinder(2.0, 14.0, "post", Frame.fromZ(Vec3.ZERO, axis)).orThrow()
        val cut = Splits.byPlane(cylinder, Vec3(0.0, 0.0, 8.0), Vec3.Z, "cut").orThrow().rear.single()
        val cap = checkNotNull(cut.faceCalled(FaceName("cut.cut")))
        val wall = cut.facesBeside(cap).single { it.surface is Cylinder }
        val edge = Blends.edgesBetween(cut, wall.name, cap.name).single()
        val filleted = Blends.filletMade(cut, listOf(edge), 0.4, "f").orThrow()
        val round = filleted.faces.single { it.name.value.startsWith("f[") }
        return filleted to round.name
    }

    private fun withUnrelatedBoxes(body: Body, count: Int): Body {
        val extras = (0 until count).flatMap { index ->
            val at = Frame(Vec3(40.0 + (index % 25) * 6.0, (index / 25) * 6.0, 0.0), Vec3.X, Vec3.Y)
            Solids.box(Vec3(2.0, 2.0, 2.0), "u$index", at).orThrow().faces
        }
        return Body(body.faces + extras)
    }

    @Test
    fun refusedBallDoesNotFitResizeSkipsRemovalAndFallbacksAtScale() {
        val (base, roundName) = slantedPostFillet()
        val counts = listOf(10, 1000).map { extra ->
            val body = withUnrelatedBoxes(base, extra)
            val remBefore = RoundWork.removals
            val inPlaceBefore = RoundWork.inPlaceTries
            val fallbacksBefore = RoundWork.resizeFallbacks
            val wedgesBefore = RoundWork.wedgePutTries
            val outcome = Rounds.resize(body, setOf(roundName), 2.5)
            val failed = assertIs<Outcome.Failed>(outcome)
            assertEquals(FailureKind.INVALID_INPUT, failed.failure.kind)
            assertEquals("a blend's ball does not fit inside a curved face it rolls on", failed.failure.message)
            listOf(
                RoundWork.removals - remBefore,
                RoundWork.inPlaceTries - inPlaceBefore,
                RoundWork.resizeFallbacks - fallbacksBefore,
                RoundWork.wedgePutTries - wedgesBefore,
            )
        }
        assertEquals(listOf(0L, 0L, 0L, 0L), counts[0], "ball-fit precheck skips removal, in-place, and wedge fallbacks")
        assertEquals(counts[0], counts[1], "work does not grow between 10 and 1,000 unrelated boxes")
    }

    @Test
    fun coaxialBallPastAxisResizeStillSucceeds() {
        val outline = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(2.0, 0.0), Vec2(2.0, 6.0), Vec2(1.0, 10.0), Vec2(0.0, 10.0)))
        val shaft = Solids.revolve(outline, Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "shaft").orThrow()
        val edge = Blends.edgesBetween(shaft, FaceName("shaft.side1"), FaceName("shaft.side2")).single()
        val filleted = Blends.filletMade(shaft, listOf(edge), 0.5, "f").orThrow()
        val round = filleted.faces.single { it.name.value.startsWith("f[") }
        val resized = Rounds.resize(filleted, setOf(round.name), 3.0)
        assertTrue(resized is Outcome.Done, "coaxial cylinder-cone resize larger than cylinder radius still succeeds via BallPastAxis")
    }
}
