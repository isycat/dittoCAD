package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.BlendFeature
import dittocad.model.document.Feature
import dittocad.model.exchange.StepDocuments
import dittocad.viewport.FaceKey
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Wabeco's "Plateau rond": a round of a file's solid is its Fillet row's from the moment the file opens, though its face
 * is named after the solid. The row selected lights the round on the model, and the round picked on the model is the
 * row's: the list and the view agree both ways.
 */
class FileFilletSelectionTest {
    private val plate: Body = run {
        val block = Solids.box(Vec3(LONG, WIDE, HIGH), "plate", Frame.WORLD).orThrow()
        val edge = block.edges.single { edge ->
            edge.curve is Line && abs(edge.midpoint.y) < 1e-9 && abs(edge.midpoint.z - HIGH) < 1e-9
        }
        Blends.fillet(block, listOf(edge), ROUND, "round").orThrow()
    }
    private val session: Session = Session(
        StepDocuments.read(
            StepExport.write("plate", listOf(StepSolid("plate", plate)), "2026-12-01T00:00:00"),
            "plate.step",
        ).document,
        "plate",
    )
    private val fillet: Feature = session.part.features.single { it.definition is BlendFeature }
    private val round: FaceKey = session.scene.faces.single { it.face.surface is Cylinder }

    @Test
    fun theFilletRowSelectedLightsItsRoundOnTheModel() {
        session.view.select(Selection.Feature(fillet.id))
        assertEquals(listOf(round), highlightedFaces(session, session.view.selection), "the row's round is lit")
    }

    @Test
    fun theRoundPickedOnTheModelIsTheFilletRows() {
        session.view.select(round)
        assertEquals(fillet.id, session.featureShownFor(session.view.selection), "the inspector shows the Fillet row")
        assertTrue(session.holdsPick(Selection.Feature(fillet.id)), "the Fillet row says it holds what is picked")
    }

    @Test
    fun theFilletRowCountsTheFacesItMade() {
        assertEquals(listOf(round), facesMadeBy(session, fillet.id), "its inspector counts the round it made, not 0")
    }

    private companion object {
        const val LONG = 40.0
        const val WIDE = 30.0
        const val HIGH = 10.0
        const val ROUND = 2.0
    }
}
