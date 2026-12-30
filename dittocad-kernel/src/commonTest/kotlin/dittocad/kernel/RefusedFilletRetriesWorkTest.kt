package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.ContinuedEndsWork
import dittocad.kernel.blend.CutInsteadWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.Splits
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * When a fillet's ball does not fit inside a curved support face, [CutInstead], [ContinuedEnds], and [hollowFilled]
 * skip doomed cut, end-continuation, and hollow-closing work, independent of unrelated shells in the document.
 */
class RefusedFilletRetriesWorkTest {
    private fun blindHalfBore(): Pair<Body, Edge> {
        val base = Solids.box(Vec3(20.0, 20.0, 10.0), "base").orThrow()
        val axis = Vec3(0.0, 0.3, 1.0).normalized()
        val bore = Solids.cylinder(2.0, 16.0, "hole", Frame.fromZ(Vec3(0.0, 10.0, 0.0), axis)).orThrow()
        val trimmed = Splits.byPlane(bore, Vec3(0.0, 10.0, 4.0), Vec3.Z, "floor").orThrow().front.single()
        val cut = Booleans.subtract(base, trimmed).orThrow()
        val wall = cut.faces.single { it.surface is Cylinder }
        val floor = cut.facesBeside(wall).single { it.surface is Plane && it.bounds.maxZ < 5.0 }
        val arc = Blends.edgesBetween(cut, wall.name, floor.name).single()
        return cut to arc
    }

    private fun withUnrelatedBoxes(body: Body, count: Int): Body {
        val extras = (0 until count).flatMap { index ->
            val at = Frame(Vec3(40.0 + (index % 25) * 6.0, (index / 25) * 6.0, 0.0), Vec3.X, Vec3.Y)
            Solids.box(Vec3(2.0, 2.0, 2.0), "u$index", at).orThrow().faces
        }
        return Body(body.faces + extras)
    }

    @Test
    fun ballDoesNotFitFilletSkipsCutHollowAndEndRetriesAtScale() {
        val (base, arc) = blindHalfBore()
        val counts = listOf(10, 1000).map { extra ->
            val body = withUnrelatedBoxes(base, extra)
            val cutBefore = CutInsteadWork.tries
            val hollowBefore = BlendWork.hollows
            val retryBefore = ContinuedEndsWork.retries
            val outcome = Blends.filletMade(body, listOf(arc), 2.5, "f")
            val failed = assertIs<Outcome.Failed>(outcome)
            assertEquals(FailureKind.INVALID_INPUT, failed.failure.kind)
            assertEquals("a blend's ball does not fit inside a curved face it rolls on", failed.failure.message)
            listOf(
                CutInsteadWork.tries - cutBefore,
                BlendWork.hollows - hollowBefore,
                ContinuedEndsWork.retries - retryBefore,
            )
        }
        assertEquals(listOf(0L, 0L, 0L), counts[0], "ball-does-not-fit refusal skips CutInstead, hollowAt, and retryAtEnds")
        assertEquals(counts[0], counts[1], "work does not grow between 10 and 1,000 unrelated boxes")
    }
}
