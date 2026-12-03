package dittocad.model

import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.facePointAt
import dittocad.model.evaluation.middleOf
import dittocad.model.evaluation.notHolding
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A link part that cannot hold says so in the link itself (Model: links): what it is tied to is not there now, named,
 * and it holds again when that comes back.
 */
class LinkHoldingTest {
    private val plate = FeatureId("F1")
    private val plane = FeatureId("F2")

    private val part = Part()
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "20 mm")).first
        .adding("plane", ConstructionFeature(Datum.Plane(SketchPlane.XY))).first

    /** The plane held facing the plate's top. */
    private fun facingTop(): SnapLink {
        val evaluation = Evaluator().evaluate(part)
        val top = evaluation.solids.getValue(BodyId(plate.value)).faces.single {
            it.surface is Plane &&
                (it.normalAt(middleOf(it)) dot Vec3.Z) > 0.5
        }
        val anchor = assertNotNull(facePointAt(part.id, BodyId(plate.value), top, middleOf(top), evaluation.solids))
        return SnapLink(SnappedHandle(part.id, HandleOwner.Feature(plane), listOf(HandleNames.FACING)), anchor)
    }

    @Test
    fun aPartTiedToAFaceThatIsThereHolds() {
        val link = facingTop()
        assertNull(link.notHolding(Evaluator().evaluate(Document.of(part).copy(snapLinks = listOf(link)), part.id).solids))
    }

    @Test
    fun aPartTiedToAFaceThatIsGoneSaysSoNamingItAndHoldsAgainWhenItIsBack() {
        val link = facingTop()
        val gone = part.updating(plate) { it.copy(suppressed = true) }
        val problem = assertNotNull(link.notHolding(Evaluator().evaluate(Document.of(gone).copy(snapLinks = listOf(link)), part.id).solids))
        assertTrue("not there" in problem.message, problem.message)
        assertEquals(listOf("${plate.value}.top"), problem.faces.map { it.value }, "the face it is tied to, named")
        assertNull(
            link.notHolding(Evaluator().evaluate(Document.of(part).copy(snapLinks = listOf(link)), part.id).solids),
            "back, it holds",
        )
    }
}
