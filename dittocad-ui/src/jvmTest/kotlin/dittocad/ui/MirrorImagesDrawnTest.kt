package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.MovedCopies
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.MirrorFeature
import dittocad.model.document.PartId
import dittocad.model.document.PatternWay
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.LaidOut
import dittocad.model.evaluation.patterningParts
import dittocad.model.evaluation.solidRead
import dittocad.viewport.InPart
import dittocad.viewport.MeshPlacing
import dittocad.viewport.inPart
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Mirror images, a part linked as its source's mirror image and a body a mirror made, are drawn from their source's one
 * solid under a reflecting motion: opening, drawing and picking them lay out no volume and copy no body, and a pick
 * answers where the image is drawn and writes back where its solid stands.
 */
@OptIn(InPart::class, MeshPlacing::class)
class MirrorImagesDrawnTest {
    private val block = PartId("P2")

    private val document = run {
        val made = Document().updatingPart(PartId("P1")) {
            val (part, source) = it.adding("base", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "5 mm"))
            part.adding("image", MirrorFeature(source)).first
        }.addingPart("Block").let { (document, id) ->
            document.updatingPart(id) { it.adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first }
        }
        val turned = Transform.translation(Vec3(2.0, 3.0, ABOVE)) after Transform.rotation(Vec3.Z, TURN)
        val mirror = PatternWay.Mirror(listOf(1.0, 0.0, 0.0), "20 mm")
        Joining.placing(made, mapOf(block to turned)).patterningParts(listOf(block), "Mirror", mirror)
    }

    private fun counts() = LaidOut.count to MovedCopies.bodies

    @Test
    fun mirrorImagesAreDrawnAndPickedFromTheirSourcesSolidWithNoneLaidOut() {
        val before = counts()
        val session = Session(document, "mirrors").also { it.view.enterPart(null) }
        val drawn = session.view.drawing.scene.bodies.filter { !colliding(it.id) }
        assertEquals(BODIES, drawn.size, "the base, its mirror image, the block and the block's mirror image drawn")
        val images = drawn.filter { body -> body.placement?.reflects == true }
        assertEquals(2, images.size, "two drawn reflected: $drawn")
        assertEquals(before, counts(), "volumes laid out, bodies copied, opening and drawing")
        val image = images.single { session.view.drawing.partOf(it.id) != PartId("P1") }
        val source = drawn.single { session.view.drawing.partOf(it.id) == block }
        assertTrue(image.body.solidRead() === source.body.solidRead(), "the image drawn from the block's one solid")

        val shown = session.view.shown
        runBlocking { Pickables(shown).warm() }
        images.forEach { body ->
            shown.facesOf(body.id).forEach { face ->
                val middle = session.drawnMiddle(face)
                assertTrue(face.signedDistance(middle) in -NEAR..NEAR, "${face.name} drawn through its key")
                val standing = checkNotNull(body.placement).inverse().point(middle)
                assertTrue(face.face.surface.signedDistance(standing) in -NEAR..NEAR, "${face.name} where its solid stands")
                assertNotNull(face.inPart(middle))
            }
        }
        assertEquals(before, counts(), "volumes laid out, bodies copied, picking")
    }

    private companion object {
        const val BODIES = 4
        const val TURN = 0.5

        // Clear of the base: collisions between parts, which lay placed volumes out, are not what this looks at.
        const val ABOVE = 20.0
        const val NEAR = 1e-9
    }
}
