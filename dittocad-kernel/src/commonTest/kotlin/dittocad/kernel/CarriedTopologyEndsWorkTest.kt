package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.ClosedEnds
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.withTouchedRailsParted
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesSince
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Counted scale checks for [withTouchedRailsParted] and [ClosedEnds]:
 * - [withTouchedRailsParted] uses [Body.edgesEnding] and local face updates so carried bodies are never walked when
 *   checking or parting touched rails beside 10 vs 1,000 unrelated boxes.
 * - [ClosedEnds] uses [Body.facesOn] and [carriedBody] so lifting a tapered cap scales independently of 10 vs 1,000
 *   unrelated boxes.
 */
class CarriedTopologyEndsWorkTest {
    private val fit = Tolerance.DEFAULT

    private fun withFarBoxes(base: Body, count: Int): Body {
        val far = (1..count).flatMap { i ->
            box(FAR_SIZE, FAR_SIZE, FAR_SIZE, Vec3(FAR_OFFSET + i * FAR_STEP, 0.0, 0.0), "far$i").faces
        }
        return Body(base.faces + far)
    }

    private fun warm(body: Body) {
        body.bounds
        body.shelledHeld.value
        body.faceLevelsHeld.value
        body.edgeLevelsHeld.value
        body.facesOfHeld.value
        body.usesOfHeld.value
        body.facesAtHeld.value
        body.calledHeld.value
        body.answeringHeld.value
        body.ranksHeld.value
    }

    @Test
    fun withTouchedRailsPartedScalesIndependentlyOfUnrelatedBoxes() {
        val results = listOf(SMALL_COUNT, LARGE_COUNT).map { n ->
            val stock = withFarBoxes(box(BOX_SIZE, BOX_SIZE, BOX_SIZE, name = "b"), n)
            warm(stock)
            val topEdge = stock.edges.first {
                it.curve is Line &&
                    it.midpoint.z in (BOX_SIZE - 0.1)..(BOX_SIZE + 0.1) &&
                    it.midpoint.x in (BOX_SIZE - 0.1)..(BOX_SIZE + 0.1)
            }
            val filleted = Blends.fillet(stock, listOf(topEdge), FILLET_RADIUS, "f", fit).orThrow()
            val roundName = filleted.facesSince(stock).single { it.name.value.startsWith("f[") }.name
            val readsBefore = FaceReads.faces
            val parted = filleted.withTouchedRailsParted(setOf(roundName))
            val reads = FaceReads.faces - readsBefore
            reads to (parted.faces.size - filleted.faces.size)
        }
        assertEquals(results[0], results[1], "withTouchedRailsParted work grew with unrelated boxes: ${results[0]} vs ${results[1]}")
    }

    @Test
    fun closedEndsScalesIndependentlyOfUnrelatedBoxes() {
        val frustum = Solids.loft(
            listOf(
                LoftSection.Planar(
                    Profile.rectangle(BOX_SIZE, BOX_SIZE, Vec2(-BOX_SIZE / 2.0, -BOX_SIZE / 2.0)),
                    Frame(Vec3.ZERO, Vec3.X, Vec3.Y),
                ),
                LoftSection.Planar(
                    Profile.rectangle(TOP_SIZE, TOP_SIZE, Vec2(-TOP_SIZE / 2.0, -TOP_SIZE / 2.0)),
                    Frame(Vec3(0.0, 0.0, BOX_SIZE), Vec3.X, Vec3.Y),
                ),
            ),
            "frustum",
            tolerance = fit,
        ).orThrow()
        val topName = frustum.faces.single { it.normalAt(it.edges.first().midpoint).z > 0.9 }.name
        val results = listOf(SMALL_COUNT, LARGE_COUNT).map { n ->
            val stock = withFarBoxes(frustum, n)
            warm(stock)
            val top = assertNotNull(stock.faceCalled(topName))
            val carried = carriedBody(stock, mapOf(top to listOf(top)), emptyList())
            val hair = top.edges.first()
            val readsBefore = FaceReads.faces
            val closed = assertNotNull(ClosedEnds(carried, top.name, listOf(hair), fit).result(LIFT_MOST))
            val reads = FaceReads.faces - readsBefore
            reads to closed.farther
        }
        val (smallReads, smallFarther) = results[0]
        val (largeReads, largeFarther) = results[1]
        assertEquals(LIFT_MOST, smallFarther, 1e-9)
        assertEquals(smallFarther, largeFarther, 1e-9)
        assertEquals(smallReads, largeReads, "ClosedEnds face reads grew with unrelated boxes: $smallReads vs $largeReads")
    }

    private companion object {
        const val BOX_SIZE = 20.0
        const val TOP_SIZE = 18.0
        const val FILLET_RADIUS = 2.0
        const val LIFT_MOST = 1.0
        const val FAR_SIZE = 2.0
        const val FAR_OFFSET = 500.0
        const val FAR_STEP = 10.0
        const val SMALL_COUNT = 10
        const val LARGE_COUNT = 1_000
    }
}
