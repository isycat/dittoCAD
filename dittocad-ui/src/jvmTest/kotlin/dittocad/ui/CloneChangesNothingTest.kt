package dittocad.ui

import androidx.compose.ui.test.onAllNodesWithContentDescription
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.Evaluation
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Owner, 2026-11-18, the smoke model: block grouped into an element, Clone for each interaction on the through hole,
 * and the fillets on the hole's edges failed, which this action must never cause. Cloning changes no geometry and
 * breaks nothing that came after.
 */
class CloneChangesNothingTest {
    private val session = Session(SampleModel.document(), SampleModel.TITLE)
    private val hole = FeatureId("F3")

    private fun wall(body: String) = session.scene.faces.first { it.body == body && it.face.name.value.startsWith("F3.") }.face.name.value

    /** Every face of every volume, by its volume and its name: an edge is named by the two faces it lies between. */
    private fun faceIds() = session.scene.faces.map { it.body to it.face.name.value }.toSet()

    /** Every volume, by where it stands and how much it holds: what cloning may not change. */
    private fun volumes(evaluation: Evaluation) = evaluation.solids.values.map { body ->
        MassProperties.of(body).volume to body.bounds
    }.sortedBy { it.first }

    private fun filleting(vararg faces: String) {
        session.change(
            session.part.adding(
                "Fillet",
                BlendFeature(emptyList(), "1 mm", BlendShape.FILLET, faces = faces.map(::FaceReference)),
            ).first,
        )
        assertEquals(emptyList(), session.evaluation.problems, "the fillets hold before")
    }

    /** Clone for each interaction on [feature]: offered, and once made, every volume, face, edge and link as it was. */
    private fun clonesWithoutChange(feature: FeatureId) {
        val before = volumes(session.evaluation)
        val faces = faceIds()
        val links = session.document.snapLinks
        session.view.select(Selection.Feature(feature))
        assertTrue(session.clonable(), "a feature acting on two volumes is offered")
        session.cloneForEach()
        assertEquals(emptyList(), session.evaluation.problems, "nothing fails")
        assertEquals(faces, faceIds(), "every face and edge named as it was, so what refers to one finds it")
        assertEquals(links, session.document.snapLinks, "every link as it was")
        val clones = session.part.features.filter { it.link?.source == feature }
        assertEquals(1, clones.size, "one linked copy")
        val at = session.part.features.indexOfFirst { it.id == clones.single().id }
        assertEquals(feature, session.part.features[at - 1].id, "straight after it")
        val after = volumes(session.evaluation)
        assertEquals(before.size, after.size)
        before.zip(after).forEach { (was, now) ->
            assertTrue(abs(was.first - now.first) <= 1e-6 * was.first, "the same volume: $was, $now")
            assertTrue(
                (was.second.min - now.second.min).length <= 1e-6 && (was.second.max - now.second.max).length <= 1e-6,
                "where it stood: $was, $now",
            )
        }
    }

    @Test
    fun cloningAHoleThroughAVolumeInAnElementChangesNoGeometryAndBreaksNoFillet() {
        filleting(wall("F1"))
        session.makeElementOf(FeatureId("F2"))
        assertEquals(emptyList(), session.evaluation.problems, "and once block is in an element")
        clonesWithoutChange(hole)
    }

    /** A hole through two volumes at one level is cloned too. */
    @Test
    fun aHoleThroughTwoVolumesAtOneLevelIsClonedToo() {
        filleting(wall("F1"))
        clonesWithoutChange(hole)
    }

    /** Clone for each works on a fillet as on a cut. */
    @Test
    fun aFilletOnTwoVolumesIsClonedOnePerVolume() {
        filleting(wall("F1"), wall("F2/block"))
        clonesWithoutChange(session.part.features.last().id)
        val (source, copy) = session.part.features.filter { it.definition is BlendFeature }
        assertEquals(1, (source.definition as BlendFeature).on.size)
        assertEquals(1, (copy.definition as BlendFeature).on.size)
        assertTrue((source.definition as BlendFeature).on != (copy.definition as BlendFeature).on, "one volume each")
    }

    /** Clones are linked instances and are shown as such. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun aCloneIsMarkedAsAnInstanceOfItsSource() = uiTest {
        filleting(wall("F1"))
        session.view.select(Selection.Feature(hole))
        session.cloneForEach()
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        assertTrue(onAllNodesWithContentDescription(instanceCaption(session.part.feature(hole).name)).fetchSemanticsNodes().isNotEmpty())
    }
}
