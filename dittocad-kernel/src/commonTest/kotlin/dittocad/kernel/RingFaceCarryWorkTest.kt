package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.ClearedEdges
import dittocad.kernel.construct.Fills
import dittocad.kernel.construct.StepsPassed
import dittocad.kernel.construct.heldToBody
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.RunFaces
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.renamed
import dittocad.kernel.topology.transformed
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RingFaceCarryWorkTest {
    private fun carriedWithUnrelated(primary: Body, unrelated: Int): Body {
        val template = box(4.0, 4.0, 4.0)
        val extra = (0 until unrelated).flatMap { i ->
            template.transformed(Transform.translation(Vec3(100.0 + 10.0 * i, 0.0, 0.0)))
                .renamed { FaceName("extra$i.${it.value}") }
                .faces
        }
        return carriedBody(Body(primary.faces + extra), emptyMap(), emptyList())
    }

    @Test
    fun fillsResultPreservesRunFacesAndReadsIdenticalFacesAcrossTenAndThousandSolids() {
        val block = box(20.0, 20.0, 10.0)
        val hole = cylinder(3.0, 14.0, Frame(Vec3(10.0, 10.0, -2.0), Vec3.X, Vec3.Y), "bore")
        val drilled = Booleans.subtract(block, hole, Tolerance.DEFAULT).orThrow()
        val boreFaces = drilled.faces.filter { it.surface is Cylinder }.toSet()
        assertTrue(boreFaces.isNotEmpty(), "drilled plate has cylindrical bore faces")

        fun measure(unrelated: Int): Long {
            val body = carriedWithUnrelated(drilled, unrelated)
            val reads0 = FaceReads.faces
            val filled = assertNotNull(Fills(body, boreFaces, Tolerance.DEFAULT).result())
            val reads = FaceReads.faces - reads0
            assertTrue(filled.faces is RunFaces, "Fills.result preserves RunFaces")
            assertEquals(body.faces.size - boreFaces.size, filled.faces.size, "bore faces removed")
            return reads
        }

        val small = measure(10)
        val large = measure(1_000)
        assertEquals(small, large, "Fills.result reads identical faces for 10 vs 1,000 unrelated solids ($small vs $large)")

        val singleFilled = assertNotNull(Fills(drilled, boreFaces, Tolerance.DEFAULT).result())
        assertTrue(
            abs(MassProperties.of(singleFilled).volume - MassProperties.of(block).volume) < 1e-4,
            "filling bore restores exact block volume",
        )
    }

    @Test
    fun heldToBodyAndStepsPassedReadIdenticalFacesAcrossTenAndThousandSolids() {
        val baseBlock = box(10.0, 10.0, 10.0)
        val top = baseBlock.faces.single { it.surface is Plane && it.bounds.minZ > 9.9 }

        fun measureHeld(unrelated: Int): Long {
            val body = carriedWithUnrelated(baseBlock, unrelated)
            val moved = carriedBody(body, mapOf(top to listOf(top)), emptyList())
            val reads0 = FaceReads.faces
            val held = assertNotNull(heldToBody(moved, body, top.name, Vec3(0.0, 0.0, -1.0), Tolerance.DEFAULT))
            val reads = FaceReads.faces - reads0
            assertTrue(held === moved, "unchanged carried face returns without Boolean")
            return reads
        }

        assertEquals(
            measureHeld(10),
            measureHeld(1_000),
            "heldToBody reads identical faces across 10 and 1,000 unrelated solids",
        )

        fun measureSteps(unrelated: Int): Long {
            val body = carriedWithUnrelated(baseBlock, unrelated)
            val reads0 = FaceReads.faces
            val out = StepsPassed(body, emptyList(), "none").result()
            val reads = FaceReads.faces - reads0
            assertTrue(out.faces is RunFaces, "StepsPassed.result preserves RunFaces")
            return reads
        }

        assertEquals(
            measureSteps(10),
            measureSteps(1_000),
            "StepsPassed.result reads identical faces across 10 and 1,000 unrelated solids",
        )

        fun measureCleared(unrelated: Int): Long {
            val body = carriedWithUnrelated(baseBlock, unrelated)
            val facesOf = body.facesOf
            val facesAt = body.facesAt
            val reads0 = FaceReads.faces
            val finder = ClearedEdges.Finder(
                body = body,
                facesOf = facesOf,
                facesAt = facesAt,
                stays = { it !== top },
                moved = { it.surface },
                tolerance = Tolerance.DEFAULT,
            )
            finder.run(listOf(top))
            return FaceReads.faces - reads0
        }

        assertEquals(
            measureCleared(10),
            measureCleared(1_000),
            "ClearedEdges.Finder reads identical faces across 10 and 1,000 unrelated solids",
        )
    }
}
