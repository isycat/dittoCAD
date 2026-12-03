package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.evaluation.cornerAt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * CON-04 (Model: links): an edit breaks only the link parts it must. A post located at a corner along all three axes,
 * its height then typed, lets go of its height alone: it stays at the corner across, at the height typed.
 */
class LinkPartsReleasedTest {
    private val withPlate = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm"))
    private val withPost = withPlate.first.adding("post", ExtrudeFeature(ProfileDefinition.Rectangle("5 mm", "5 mm"), "10 mm"))
    private val post = withPost.second
    private val session = Session(withPost.first.updating(post) { it.copy(location = listOf("-30 mm", "0 mm", "0 mm")) }, "plate")
    private val corner =
        assertNotNull(cornerAt(session.active, BodyId(withPlate.second.value), Vec3(40.0, 30.0, 20.0), session.evaluation.solids))
    private val link = SnapLink(SnappedHandle(session.active, HandleOwner.Feature(post), HandleNames.LOCATION), corner)

    @Test
    fun typingItsHeightLetsGoOfItsHeightAlone() {
        session.changeDocument(session.document.copy(snapLinks = listOf(link)))
        val located = session.part.feature(post).location
        assertEquals(listOf(40.0, 30.0, 20.0), located.map { numberOf(it) }, "at the corner")
        session.change(session.part.updating(post) { it.copy(location = located.take(2) + "50 mm") })
        val kept = session.document.snapLinks.single()
        assertEquals(HandleNames.LOCATION.take(2), kept.handle.names, "across still held, its height let go")
        assertEquals(listOf(link), session.view.letGo, "the heads-up says what was let go, to keep it")
        assertEquals(listOf("40", "30", "50"), session.part.feature(post).location.map { numberOf(it)?.toInt().toString() })
    }

    private fun numberOf(written: String): Double? = written.removeSuffix(" mm").trim().toDoubleOrNull()
}
