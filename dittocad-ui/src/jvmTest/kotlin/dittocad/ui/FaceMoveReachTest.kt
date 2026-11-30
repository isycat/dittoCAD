package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.DraftFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ShellFeature
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A face drag goes as far as moving the face can go where the move applies (owner reports 311, 312): what is applied
 * after the move, a fillet, a chamfer, a draft, a shell, follows it and never limits it, and nothing caps a pull at the
 * volume's size. Each kind is listed, so a new one cannot go without.
 */
class FaceMoveReachTest {
    private val top = "F1/b.box0.top"

    /** A 40 by 30 by 20 code volume, its height a parameter of the part so its top extends, [later] applied to it. */
    private fun block(later: FeatureDefinition?): Session {
        val (part, _) = Part().withParameter("rise", "20 mm").adding("b", CodeFeature("volume(\"b\", box(40.mm, 30.mm, rise))\n"))
        return Session(later?.let { part.adding("later", it).first } ?: part, "block")
    }

    private val topEdge = EdgeReference(FaceReference("F1/b.box0.side0"), FaceReference(top))

    /** Every kind of feature that acts on a volume after a face of it moves. */
    private val kinds: Map<String, FeatureDefinition?> = mapOf(
        "nothing" to null,
        "a fillet round the face's edge" to BlendFeature(listOf(topEdge), "6 mm", BlendShape.FILLET),
        "a chamfer of the face's edge" to BlendFeature(listOf(topEdge), "6 mm", BlendShape.CHAMFER),
        "a draft of the walls round it" to
            DraftFeature(listOf(FaceReference("F1/b.box0.side0"), FaceReference("F1/b.box0.side2"))),
        "a shell" to ShellFeature("2 mm", bodies = listOf(BodyId("F1/b"))),
    )

    private fun Session.topHandle(): Pair<FeatureId?, Handle> {
        view.select(scene.faces.first { it.face.name.value == top })
        val (key, handles) = assertNotNull(handlesShown(this), "the top has a handle")
        return key to handles.single()
    }

    @Test
    fun aFaceGoesAsFarAsItsMoveCanWhateverIsAppliedAfterIt() {
        val wrong = kinds.flatMap { (kind, later) ->
            val (_, handle) = block(later).topHandle()
            val reach = assertNotNull(handle.reach, kind)
            listOfNotNull(
                "$kind: out stops at ${reach.endInclusive}".takeIf { reach.endInclusive != Double.POSITIVE_INFINITY },
                "$kind: in stops at ${reach.start}, not short of the height".takeIf { reach.start > -19.99 },
            ) + listOf(150.0, -12.0).mapNotNull { to ->
                val fresh = block(later)
                val (k, h) = fresh.topHandle()
                fresh.dragTo(k, assertNotNull(h.drag(to)))
                "$kind: to $to ${fresh.evaluation.problems}".takeIf { fresh.evaluation.problems.isNotEmpty() }
            }
        }
        assertEquals(emptyList(), wrong)
    }

    /**
     * The top pulled out, then pushed in past where it began, a chamfer of its edge following it: the block's own top
     * moved, its place held by the block, never an extension or a cut of its own (Model: a face moved is not an element).
     */
    @Test
    fun aTopPulledThenPushedInPastWhereItBeganMovesTheBlocksOwnTopThoughAChamferFollowsIt() {
        val session = block(BlendFeature(listOf(topEdge), "6 mm", BlendShape.CHAMFER))
        val (key, first) = session.topHandle()
        session.dragTo(key, assertNotNull(first.drag(5.0)))
        val (again, moved) = session.topHandle()
        assertTrue(assertNotNull(moved.reach).start < -19.0, "in past nothing: ${moved.reach}")
        session.dragTo(again, assertNotNull(moved.drag(-3.0)))
        assertEquals(emptyList(), session.part.features.filter { it.definition is FaceMoveFeature }, "no element added")
        assertEquals(1, session.part.feature(FeatureId("F1")).faceLocations.size, "the block holds its top's place")
        val high = session.scene.faces.first { it.face.name.value == top }.face.edges.maxOf { it.startVertex.position.z }
        assertEquals(17.0, high, 1e-6, "pushed 3 mm in")
        assertEquals(emptyList(), session.evaluation.problems)
    }
}
