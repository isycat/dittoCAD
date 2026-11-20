package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.Upgrades
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Blends of faces and whole volumes: every edge round each face, every edge of each volume (report 287). */
class BlendFacesTest {
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first
    private val top = FaceReference("F1.top")
    private val topEdges = (0..3).map { EdgeReference(FaceReference("F1.side$it"), top) }

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
        evaluation.bodies.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun volume(part: Part) = MassProperties.of(evaluate(part).bodies.getValue(BodyId("F1"))).volume

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-6 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    private fun Part.blending(definition: BlendFeature) = adding("round", definition).first

    @Test
    fun aFaceBlendsEveryEdgeRoundItAsPickingEachEdgeWould() {
        for (shape in BlendShape.entries) {
            val byFace = block.blending(BlendFeature(emptyList(), "2 mm", shape, faces = listOf(top)))
            val byEdges = block.blending(BlendFeature(topEdges, "2 mm", shape))
            assertNear(volume(byEdges), volume(byFace), "a ${shape.word} of the top face is one of its four edges")
            assertTrue(volume(byFace) < 40.0 * 40.0 * 20.0, "a ${shape.word} takes some of the block")
        }
    }

    @Test
    fun aFacesEdgesFollowItWhenItChanges() {
        // A notch cut into the top's side before the blend gives the top face more edges; the face blends them all, the
        // four edges picked before it do not.
        val notched = block.adding(
            "notch",
            ExtrudeFeature(
                ProfileDefinition.Rectangle("10 mm", "10 mm"),
                "-5 mm",
                origin = listOf("15 mm", "35 mm", "20 mm"),
                operation = Operation.Cut(),
            ),
        ).first
        val byFace = notched.blending(BlendFeature(emptyList(), "1 mm", faces = listOf(top)))
        val byEdges = notched.blending(BlendFeature(topEdges, "1 mm"))
        val round = evaluate(byFace).bodies.getValue(BodyId("F1")).faces.filter { it.name.value.startsWith("F3[") }
        assertTrue(volume(byFace) < volume(byEdges), "the notch's edges round the top are blended too")
        assertTrue(round.size > topEdges.size, "a round face for each edge round the top, the notch's among them: ${round.size}")
    }

    @Test
    fun aVolumeBlendsEveryEdgeItHas() {
        val all = (0..3).flatMap { side ->
            listOf(
                EdgeReference(FaceReference("F1.side$side"), top),
                EdgeReference(FaceReference("F1.bottom"), FaceReference("F1.side$side")),
                EdgeReference(FaceReference("F1.side$side"), FaceReference("F1.side${(side + 1) % 4}")),
            )
        }
        val byVolume = block.blending(BlendFeature(emptyList(), "2 mm", bodies = listOf(BodyId("F1"))))
        val byEdges = block.blending(BlendFeature(all, "2 mm"))
        assertNear(volume(byEdges), volume(byVolume), "a volume's blend is one of its twelve edges")
    }

    @Test
    fun aBlendOfFacesAndVolumesReadsBackAsWrittenAndAnOlderOneWithoutThem() {
        val part = block.blending(BlendFeature(topEdges.take(1), "2 mm", faces = listOf(top), bodies = listOf(BodyId("F1"))))
        assertEquals(part, DocumentFormat.decode(DocumentFormat.encode(Document.of(part))).parts.single())
        val older = block.blending(BlendFeature(topEdges, "2 mm"))
        val text = DocumentFormat.encode(Document.of(older))
        assertTrue("\"faces\"" !in text && "\"bodies\"" !in text, "a blend of edges alone is written as before")
        assertEquals(older, DocumentFormat.decode(text).parts.single())
    }

    @Test
    fun facesThatAreNotThereAreAProblem() {
        val missing = block.blending(BlendFeature(emptyList(), "2 mm", faces = listOf(FaceReference("F9.top"))))
        val outcome = Evaluator().evaluate(missing).outcomes.values.last()
        assertTrue(outcome is FeatureOutcome.Failed, "a blend of no face there fails: $outcome")
    }

    /**
     * A blend saved with the tangent switch files kept until format 134 (report 396), picked on one straight edge of a
     * top rounded at one corner: it went on round the corner's arc to the next straight edge. Opened now, it names those
     * three edges, blends what it blended, and is written with no switch (owner, 2026-11-20).
     */
    @Test
    fun aBlendSavedWithTheTangentSwitchOpensNamingTheEdgesItTook() {
        val rounded = block.adding(
            "corner",
            BlendFeature(listOf(EdgeReference(FaceReference("F1.side0"), FaceReference("F1.side1"))), "5 mm"),
        ).first
        val arcFace = evaluate(rounded).bodies.getValue(BodyId("F1")).faces.single { it.name.value.startsWith("F2") }.name.value
        val first = EdgeReference(FaceReference("F1.side0"), top)
        val three = listOf(first, EdgeReference(FaceReference("F1.side1"), top), EdgeReference(FaceReference(arcFace), top))
        // As a file of format 133 wrote it, with the switch on.
        val old = rounded.blending(BlendFeature(listOf(first), "1 mm", tangentFromOldFile = true))
        val text = DocumentFormat.encode(Document.of(old))
        assertTrue("\"chain\"" in text, "as the old file had it")
        val written = Regex("\"version\":\\s*${Document.VERSION}").replace(text, "\"version\": 133")
        val opened = DocumentFormat.decode(written)
        assertEquals(133, opened.upgradeFrom, "an old file with the switch is written anew once evaluated")
        val read = opened.parts.single()
        val upgraded = Upgrades.of(read, evaluate(read), 133)
        val blend = upgraded.features.last().definition as BlendFeature
        assertEquals(
            three.map {
                setOf(it.first, it.second)
            }.toSet(),
            blend.edges.map { setOf(it.first, it.second) }.toSet(),
            "each edge named",
        )
        assertNear(volume(rounded.blending(BlendFeature(three, "1 mm"))), volume(read), "the old file blends the three")
        assertNear(volume(read), volume(upgraded), "and blends them still")
        assertTrue("\"chain\"" !in DocumentFormat.encode(Document.of(upgraded)), "no switch is written")
    }
}
