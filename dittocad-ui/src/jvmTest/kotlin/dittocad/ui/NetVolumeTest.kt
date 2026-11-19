package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Cutting
import dittocad.model.document.Datum
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.Side
import dittocad.model.evaluation.pieceId
import dittocad.viewport.Annotation
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Volumes selected say on the model how much space they take up together, each place once, or what cuts take away;
 * measured once for each result, never again as the same volumes are selected again (owner, 2026-11-16).
 */
class NetVolumeTest {
    private fun block(x: String = "0 mm", height: String = "10 mm", operation: Operation = Operation.NewBody) =
        ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "10 mm"), height, origin = listOf(x, "0 mm", "0 mm"), operation = operation)

    private fun session(vararg features: Pair<String, dittocad.model.document.FeatureDefinition>) =
        Session(features.fold(Part()) { part, (name, definition) -> part.adding(name, definition).first }, "volumes")

    private fun assertNear(expected: Double, actual: Double?, what: String) =
        assertTrue(actual != null && abs(expected - actual) <= 1e-6 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    @Test
    fun aVolumeIsMeasuredAsideAndADragMeasuresItsLatestStepAlone() {
        // The window's thread measures nothing: what is handed aside waits here until it is let run.
        val waiting = ArrayList<() -> Unit>()
        val aside = object : Evaluations {
            override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) = done(ended(work))

            override fun <T : Any> runAside(work: () -> T, done: (T) -> Unit) {
                waiting += { done(work()) }
            }
        }
        fun letRun() = waiting.toList().also { waiting.clear() }.forEach { it() }
        val session = Session(Part().adding("block", block()).first, "volumes", evaluations = aside)
        session.view.select(Selection.Feature(FeatureId("F1")))
        assertNull(session.netVolume(), "nothing said while it is first measured")
        assertEquals(0, session.volumes.measured, "nothing measured on the window's thread")
        letRun()
        assertNear(2000.0, session.netVolume()?.cubicMillimetres, "20 x 10 x 10")
        // Each step of a drag shows what was measured last until its own volume is measured; only the last is.
        (11..15).forEach { height ->
            session.change(session.part.updating(FeatureId("F1")) { it.copy(definition = block(height = "$height mm")) })
            assertNear(2000.0, session.netVolume()?.cubicMillimetres, "the last measured, while $height mm is measured")
        }
        letRun()
        assertEquals(2, session.volumes.measured, "the first and the drag's last step: those it went past are skipped")
        assertNear(3000.0, session.netVolume()?.cubicMillimetres, "15 mm tall")
        // Another selection shows nothing of this one's while its own is measured.
        session.view.select(Selection.Empty)
        assertNull(session.netVolume())
    }

    @Test
    fun aVolumeSelectedSaysItsVolumeOverItsMiddleAndSelectingItAgainMeasuresNothing() {
        val session = session("block" to block())
        session.view.select(Selection.Feature(FeatureId("F1")))
        assertNear(2000.0, session.netVolume()?.cubicMillimetres, "20 x 10 x 10")
        val note = assertNotNull(annotationsOf(session).filterIsInstance<Annotation.Note>().singleOrNull { it.text.startsWith("Volume") })
        assertEquals(dittocad.kernel.math.Vec3(10.0, 5.0, 5.0), note.at, "over the middle of what is selected")
        val measured = session.volumes.measured
        assertEquals(1, measured)
        // Selected again, as a volume and as the feature, and drawn again: nothing is measured anew.
        session.view.select(Selection.Empty)
        assertNull(session.netVolume())
        session.view.select(Selection.Body(BodyId("F1")))
        repeat(3) { annotationsOf(session) }
        session.view.select(Selection.Feature(FeatureId("F1")))
        annotationsOf(session)
        assertEquals(measured, session.volumes.measured, "reselecting measures nothing")
        // Made taller, it is a new result, measured once.
        session.change(session.part.updating(FeatureId("F1")) { it.copy(definition = block(height = "20 mm")) })
        assertNear(4000.0, session.netVolume()?.cubicMillimetres, "made taller")
        annotationsOf(session)
        assertEquals(measured + 1, session.volumes.measured, "the changed volume alone")
    }

    @Test
    fun overlappingVolumesCountTheSpaceTheyShareOnceAndPiecesThatTouchNeedNoAdding() {
        val overlapping = session("one" to block(), "two" to block(x = "10 mm"))
        overlapping.view.select(Selection.Rows(listOf(Selection.Feature(FeatureId("F1")), Selection.Feature(FeatureId("F2")))))
        val both = assertNotNull(overlapping.netVolume())
        assertNear(3000.0, both.cubicMillimetres, "two 2000 mm³ blocks sharing 1000 mm³")
        assertEquals(false, both.atMost)
        // A block split by a cutting plane: its two pieces touch on the plane, each measured alone.
        val across = ConstructionFeature(Datum.Plane(SketchPlane.YZ, listOf("5 mm", "0 mm", "0 mm")), Cutting())
        val split = session("block" to block(), "across" to across)
        val pieces = Side.entries.map { pieceId(FeatureId("F2"), BodyId("F1"), it, 1) }
        split.view.select(Selection.Bodies(pieces))
        assertNear(2000.0, split.netVolume()?.cubicMillimetres, "both pieces")
        assertEquals(2, split.volumes.measured, "each piece once, and no adding together")
    }

    @Test
    fun cutsAloneSayWhatTheyTakeAwayNegative() {
        val pocket = ExtrudeFeature(
            ProfileDefinition.Rectangle("5 mm", "5 mm"),
            "4 mm",
            origin = listOf("5 mm", "2 mm", "6 mm"),
            operation = Operation.Cut(),
        )
        val session = session("block" to block(), "pocket" to pocket)
        session.view.select(Selection.Feature(FeatureId("F2")))
        val cut = assertNotNull(session.netVolume())
        assertNear(-100.0, cut.cubicMillimetres, "5 x 5 x 4 taken away")
        assertTrue(cut.text().startsWith("Cuts −"), cut.text())
        // With the volume it cuts, the volume's own space, the cut taken away already.
        session.view.select(Selection.Rows(listOf(Selection.Feature(FeatureId("F1")), Selection.Feature(FeatureId("F2")))))
        assertNear(1900.0, session.netVolume()?.cubicMillimetres, "the block less its pocket")
    }

    @Test
    fun aCutThatMeetsNothingTakesNothing() {
        val away = ExtrudeFeature(
            ProfileDefinition.Rectangle("5 mm", "5 mm"),
            "4 mm",
            origin = listOf("100 mm", "2 mm", "6 mm"),
            operation = Operation.Cut(),
        )
        val session = session("block" to block(), "away" to away)
        session.view.select(Selection.Feature(FeatureId("F2")))
        val cut = assertNotNull(session.netVolume())
        assertNear(0.0, cut.cubicMillimetres, "a cutter that meets nothing")
        assertEquals("Cuts nothing", cut.text())
    }

    @Test
    fun aPlaneSelectedHasNoVolume() {
        val session = session("block" to block(), "plane" to ConstructionFeature(Datum.Plane()))
        session.view.select(Selection.Feature(FeatureId("F2")))
        assertNull(session.netVolume())
    }
}
