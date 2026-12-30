package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.DraftCarriedWork
import dittocad.kernel.construct.DraftSteps
import dittocad.kernel.construct.DraftStepsWork
import dittocad.kernel.construct.calledAsBefore
import dittocad.kernel.construct.roundsBeside
import dittocad.kernel.construct.roundsCarried
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.carriedBody
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class DraftMoveAndStepsWorkTest {
    private val fit = Tolerance.DEFAULT

    private class Reads(private val faces: List<Face>) : AbstractList<Face>() {
        var count = 0
            private set
        override val size: Int get() = faces.size

        override fun get(index: Int): Face {
            count++
            return faces[index]
        }
    }

    @Test
    fun roundsBesideAndCarriedEvaluateZeroGradientsOnPlainBoxesAcrossScale() {
        val counts = listOf(10, 1000).map { count ->
            val block = box(10.0, 10.0, 10.0)
            val wall = block.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).x > 0.5 }
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (30.0 + it * 2.0), "far$it").faces }
            val body = Body(block.faces + others)
            val before = DraftCarriedWork.gradientsEvaluated
            assertEquals(emptySet(), body.roundsBeside(wall.name, Vec3.Z, fit))
            assertEquals(emptySet(), body.roundsCarried(setOf(wall.name), Vec3.Z, fit))
            DraftCarriedWork.gradientsEvaluated - before
        }
        assertEquals(listOf(0L, 0L), counts)
    }

    @Test
    fun roundsBesideAndCarriedStillFindSmoothAxialRoundsAndSkipNonDraftedSides() {
        val block = box(10.0, 10.0, 10.0)
        val vertical = block.edges.single {
            it.startVertex.position.x > 9.0 && it.endVertex.position.x > 9.0 &&
                it.startVertex.position.y > 9.0 && it.endVertex.position.y > 9.0
        }
        val filleted = Blends.fillet(block, listOf(vertical), 1.5, "fillet", fit).orThrow()
        val xWall = filleted.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).x > 0.5 }
        val yWall = filleted.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).y > 0.5 }
        val beside = filleted.roundsBeside(xWall.name, Vec3.Z, fit)
        assertEquals(1, beside.size)
        val beforeSingle = DraftCarriedWork.gradientsEvaluated
        assertEquals(emptySet(), filleted.roundsCarried(setOf(xWall.name), Vec3.Z, fit))
        assertEquals(0L, DraftCarriedWork.gradientsEvaluated - beforeSingle)
        assertEquals(beside, filleted.roundsCarried(setOf(xWall.name, yWall.name), Vec3.Z, fit))
    }

    @Test
    fun draftStepsCachesCreaseCountAndCalledAsBeforeSkipsUnchangedFaces() {
        val reads = listOf(10, 1000).map { count ->
            val block = box(10.0, 10.0, 10.0)
            val wall = block.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).x > 0.5 }
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (30.0 + it * 2.0), "far$it").faces }
            val backing = Reads(block.faces + others)
            val body = Body(backing)
            val made = carriedBody(body, emptyMap(), emptyList())
            val steps = DraftSteps(body, fit)
            val scansBefore = DraftStepsWork.creaseScans
            steps.followed(made) { made }
            steps.instead(made, wall.name, 0.0, Frame.WORLD)
            assertEquals(1L, DraftStepsWork.creaseScans - scansBefore)
            val before = backing.count
            assertSame(made, made.calledAsBefore(body, wall, wall.surface, fit))
            backing.count - before
        }
        assertEquals(listOf(0, 0), reads)
    }

    private companion object {
        const val ANGLE = 3.0 * PI / 180.0
    }
}
