package dittocad.ui

import dittocad.kernel.geometry.Cylinder
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveAxis
import dittocad.model.document.RevolveFeature
import dittocad.model.document.RotationAxis
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.FeatureOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * docs/ux-standards.md §1: a revolve takes a round face's axis picked in the view, where it lies in the sketch's plane,
 * follows it as edits move the face, and says so; it is saved and read back.
 */
class RevolveRoundAxisTest {
    private val session: Session
    private val shaft = FeatureId("F1")
    private val profile = FeatureId("F2")

    init {
        // A shaft along Y through the origin, its axis in the XY plane, and a rectangle beside it, 20 to 30 along X.
        var drawn = SketchDefinition()
        val corners = listOf(20.0 to 0.0, 30.0 to 0.0, 30.0 to 30.0, 20.0 to 30.0).map { (x, y) ->
            drawn.addingPoint(x, y).also { drawn = it.first }.second
        }
        corners.indices.forEach { i -> drawn = drawn.addingCurve { SketchCurve.Line(it, corners[i], corners[(i + 1) % 4]) }.first }
        val part = Part().adding("shaft", ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "-40 mm", SketchPlane.XZ)).first
            .adding("profile", SketchFeature(drawn)).first
        session = Session(part, "turned")
    }

    private val view = session.view

    private fun revolve(): FeatureId = session.add("revolve", RevolveFeature(ProfileDefinition.Sketched(profile)))

    // Where the axes of the round faces of what [revolve] made cross the XZ plane, along X.
    private fun axesAt(revolve: FeatureId): List<Double> {
        val made = assertIs<FeatureOutcome.Done>(session.evaluation.outcomes[revolve]).created.single()
        return session.evaluation.bodies.getValue(made).faces.mapNotNull { (it.surface as? Cylinder)?.frame?.origin?.x }
    }

    private fun pickShaft(revolve: FeatureId) {
        val round = view.shown.faces.first { it.body == shaft.value && it.face.surface is Cylinder }
        view.pickingFace = revolve
        session.facePicked(revolve, round)
    }

    @Test
    fun theShaftsAxisIsPickedAndTheRingTurnsAboutIt() {
        val revolve = revolve()
        pickShaft(revolve)
        assertIs<RotationAxis.OfFace>(assertIs<RevolveAxis.About>((session.part.feature(revolve).definition as RevolveFeature).axis).about)
        assertEquals(AXIS_FROM_ROUND, view.announced?.name)
        assertEquals(emptyList(), session.evaluation.problems)
        val axes = axesAt(revolve)
        assertEquals(2, axes.size, "a ring: its outside and its bore")
        axes.forEach { assertEquals(0.0, it, 1e-6, "round the shaft's axis") }
        assertEquals(session.document, DocumentFormat.decode(DocumentFormat.encode(session.document)))
    }

    @Test
    fun itFollowsTheShaftAsAnEditMovesIt() {
        val revolve = revolve()
        pickShaft(revolve)
        session.update(shaft) { feature ->
            feature.copy(
                definition = (feature.definition as ExtrudeFeature).copy(origin = listOf("5 mm", "0 mm", "0 mm")) as FeatureDefinition,
            )
        }
        axesAt(revolve).forEach { assertEquals(5.0, it, 1e-6, "round the shaft moved 5 along X") }
    }
}
