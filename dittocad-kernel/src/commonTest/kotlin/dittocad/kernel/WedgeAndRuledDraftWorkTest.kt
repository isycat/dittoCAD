package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.DraftBoolean
import dittocad.kernel.construct.DraftBooleanWork
import dittocad.kernel.construct.DraftMove
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WedgeAndRuledDraftWorkTest {
    private val fit = Tolerance.DEFAULT

    @Test
    fun ruledDraftSamplesEachEdgePointOnceAcrossScale() {
        val counts = listOf(10, 1000).map { count ->
            val tilt = 20.0 * PI / 180.0
            val tiltedFrame = Frame.fromZ(Vec3.ZERO, Vec3(sin(tilt), 0.0, cos(tilt)))
            val cyl = Solids.extrude(Profile.circle(5.0), tiltedFrame, 12.0, "lean").orThrow()
            val wall = cyl.faces.single { it.surface is Cylinder }
            val move = DraftMove(setOf(wall.name), ANGLE, Frame.WORLD, fit)
            val ruled = move.surfaceOf(wall) as BSplineSurface
            val forward = move.forwardOf(wall)
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (30.0 + it * 2.0), "far$it").faces }
            val stock = Body(cyl.faces + others)
            val before = DraftBooleanWork.ruledSampleEvals
            DraftBoolean.ends(stock, wall, ruled, forward, fit)
            val evals = DraftBooleanWork.ruledSampleEvals - before
            // 4 steps -> 5 sample points per edge, evaluated once (not repeated for direction, distances, and patch UVs).
            assertEquals(wall.edges.size * 5L, evals)
            evals
        }
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun curvedToPlaneDraftProducesSoundBodyAcrossScale() {
        val volumes = listOf(10, 1000).map { count ->
            val frame = Frame.fromZ(Vec3(0.0, 0.0, 5.0), Vec3.X, Vec3.Y)
            val cyl = Solids.extrude(Profile.circle(4.0), frame, 10.0, "horiz").orThrow()
            val wall = cyl.faces.single { it.surface is Cylinder }
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (30.0 + it * 2.0), "far$it").faces }
            val stock = Body(cyl.faces + others)
            val neutral = Frame(Vec3(0.0, 0.0, 5.0), Vec3.X, Vec3.Y)
            val drafted = assertNotNull(DraftBoolean.draftedOrNull(stock, wall.name, ANGLE, neutral, fit))
            assertEquals(emptyList(), BodyCheck.findingsSince(drafted, listOf(stock), fit))
            MassProperties.taken(stock, drafted, wall.bounds)
        }
        assertTrue(volumes.first() != 0.0)
        assertNear(volumes.first(), volumes.last(), 1e-4)
    }

    private companion object {
        const val ANGLE = 5.0 * PI / 180.0
    }
}
