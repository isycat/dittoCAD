package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.filletsAmong
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A draft asked of a fillet's own face: made where the kernel takes it, and otherwise refused as that, never left unchanged. */
class DraftedFilletsTest {
    private val box = box(40.0, 30.0, 20.0)
    private val uprights = (0..3).flatMap { Blends.edgesBetween(box, FaceName("box.side$it"), FaceName("box.side${(it + 1) % 4}")) }

    private fun rounds(body: Body) = body.faces.filter { it.name.value.startsWith("f") }.map { it.name }.toSet()

    @Test
    fun aFilletsOwnFaceADraftDoesNotTakeIsRefusedAsThatNamingTheFace() {
        val body = Blends.fillet(box, uprights, 3.0, "f").orThrow()
        val refused = Shells.draft(body, rounds(body), PI / 60, Frame.WORLD) as Outcome.Failed
        assertEquals("drafting a fillet's own face is not built yet", refused.failure.said.toString())
        assertEquals("draft the faces the fillet joins, which it follows", refused.failure.fix.toString())
        assertTrue(refused.failure.faces.single() in rounds(body), "it names the fillet's face: ${refused.failure.faces}")
    }

    @Test
    fun aFilletsOwnFaceAboutThePullIsDraftedToACone() {
        val body = Blends.fillet(box, uprights.take(1), 3.0, "f").orThrow()
        val drafted = Shells.draft(body, rounds(body), PI / 60, Frame.WORLD).orThrow()
        assertTrue(drafted.faces.any { it.surface is Cone }, "the round about the pull tapers")
        assertTrue(checkedProperties(drafted).volume < checkedProperties(body).volume, "and the body narrows")
    }

    @Test
    fun aRoundJoiningTwoFacesAlongItsLengthIsAFilletsOwnFaceAndAWallBetweenRoundsIsNot() {
        val body = Blends.fillet(box, uprights, 3.0, "f").orThrow()
        assertEquals(rounds(body), body.filletsAmong(body.faces.map { it.name }.toSet(), Tolerance.DEFAULT).toSet())
    }
}
