package dittocad.ui

import dittocad.kernel.geometry.Cylinder
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceTurnFeature
import dittocad.model.document.TurnAxis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** A face turn, as every axis input, takes a round face's axis picked in the view (docs/ux-standards.md §1, report 521). */
class FaceTurnRoundAxisTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)

    @Test
    fun aFaceTurnTakesTheAxisOfARoundFacePicked() {
        val turn = sample.add("turn", FaceTurnFeature(FaceReference("F1.side0"), TurnAxis.Principal(), "0 deg"))
        val round = sample.view.shown.faces.first { it.face.surface is Cylinder }
        sample.view.pickingFace = turn
        sample.facePicked(turn, round)
        val about = assertIs<FaceTurnFeature>(sample.part.feature(turn).definition).about
        assertEquals(TurnAxis.OfFace(FaceReference(round.face.name.value)), about)
        assertEquals(AXIS_FROM_ROUND, sample.view.announced?.name, "and says so")
    }
}
