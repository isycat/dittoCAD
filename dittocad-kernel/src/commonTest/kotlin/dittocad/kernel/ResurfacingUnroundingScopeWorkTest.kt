package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.RunFaces
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Unrounding a fillet on a single-shell [RunFaces] solid scopes [dittocad.kernel.construct.Resurfacing] to only the
 * rejoined vertices, incident edges, and moved faces, so removing a fillet does constant resurfacing work from 10 to
 * 1,000 unrelated side faces.
 */
class ResurfacingUnroundingScopeWorkTest {
    private fun singleShellWithFillet(arcSides: Int): Triple<Body, Face, Double> {
        val points = ArrayList<Vec2>(arcSides + 2)
        points += Vec2(0.0, 0.0)
        for (i in 0..arcSides) {
            val angle = (PI / 2.0) * i / arcSides
            points += Vec2(RADIUS * cos(angle), RADIUS * sin(angle))
        }
        val prism = Solids.extrude(Profile.polygon(points), Frame.WORLD, HEIGHT, "prism").orThrow()
        val originalVolume = MassProperties.of(prism).volume
        val cornerEdge = prism.edges.first { e ->
            abs(e.midpoint.x) < 1e-6 && abs(e.midpoint.y) < 1e-6
        }
        val filleted = assertIs<Outcome.Done<Body>>(Blends.fillet(prism, listOf(cornerEdge), FILLET_RADIUS, "fillet")).value
        assertTrue(filleted.faces is RunFaces, "filleted solid must use RunFaces")
        val roundFace = filleted.faces.first { it.name.value.startsWith("fillet") }
        return Triple(filleted, roundFace, originalVolume)
    }

    @Test
    fun singleShellUnroundingResurfacingWorkStaysConstantFromTenToThousandFaces() {
        fun measured(arcSides: Int): List<Long> {
            val (filleted, roundFace, originalVolume) = singleShellWithFillet(arcSides)
            val s0 = MoveWork.surfacesRead
            val c0 = MoveWork.cornersRead
            val e0 = MoveWork.edgesRead
            val unrounded = assertIs<Outcome.Done<Body>>(Rounds.remove(filleted, setOf(roundFace.name))).value
            val reads = listOf(
                MoveWork.surfacesRead - s0,
                MoveWork.cornersRead - c0,
                MoveWork.edgesRead - e0,
            )
            assertTrue(abs(MassProperties.of(unrounded).volume - originalVolume) <= 1e-4, "restored volume must match")
            return reads
        }

        val small = measured(SMALL_SIDES)
        val large = measured(LARGE_SIDES)
        assertEquals(0L, small[0], "unrounding must not walk every surface of the solid")
        assertEquals(small, large, "resurfacing surfaces/corners/edges read must not grow from 10 to 1,000 unrelated faces")
    }

    private companion object {
        const val RADIUS = 20.0
        const val HEIGHT = 10.0
        const val FILLET_RADIUS = 1.0
        const val SMALL_SIDES = 10
        const val LARGE_SIDES = 1_000
    }
}
