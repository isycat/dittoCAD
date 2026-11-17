package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.model.document.Across
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.TurnAxis
import dittocad.model.document.VolumePlacement
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.copiesOf
import dittocad.model.evaluation.copyOf
import dittocad.model.evaluation.unlinkingCopy
import dittocad.model.evaluation.whyNotUnlinkableCopy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A pattern's copy unlinked into a feature of its own stands where it stood and follows the pattern no more. */
class PatternCopyUnlinkTest {
    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { assertEquals(emptyList(), it.problems) }

    private fun assertSame(before: Evaluation, was: BodyId, after: Evaluation, now: BodyId) {
        val (old, new) = before.bodies.getValue(was) to after.bodies.getValue(now)
        assertTrue(old.bounds.min.distanceTo(new.bounds.min) <= 1e-6 && old.bounds.max.distanceTo(new.bounds.max) <= 1e-6, "$was as $now")
        val (oldMass, newMass) = MassProperties.of(old) to MassProperties.of(new)
        assertTrue(oldMass.centroid.distanceTo(newMass.centroid) <= 1e-6, "$was's centroid as $now's")
        assertTrue(kotlin.math.abs(oldMass.volume - newMass.volume) <= 1e-6, "$was's volume as $now's")
    }

    /** A 10 mm cube with its corner at (20, 0, 0). */
    private fun cube(): Pair<Part, FeatureId> = Part().adding(
        "cube",
        ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("20 mm", "0 mm", "0 mm")),
    )

    private fun everyCopyStaysWhereItStood(part: Part, pattern: FeatureId) {
        val before = evaluate(part)
        val places = part.copiesOf(pattern, before)
        assertTrue(places.isNotEmpty())
        places.forEach { place ->
            val (unlinked, copy) = assertNotNull(part.unlinkingCopy(pattern, place, before), "copy $place")
            val after = evaluate(unlinked)
            assertSame(before, BodyId.of(pattern, "$place"), after, BodyId.of(copy))
            assertTrue(BodyId.of(pattern, "$place") !in after.bodies, "the pattern no longer makes copy $place")
            assertEquals(places - place, unlinked.copiesOf(pattern, after))
        }
    }

    @Test
    fun everyCopyOfAGridStandsWhereItStood() {
        val (part, cube) = cube()
        val (patterned, pattern) =
            part.adding("grid", PatternFeature(cube, Placement.Along(Axis.X, "20 mm"), "3", across = Across(Axis.Y, "15 mm", "2")))
        everyCopyStaysWhereItStood(patterned, pattern)
    }

    @Test
    fun everyCopyRoundAWholeTurnOrLessStandsWhereItStood() {
        val (part, cube) = cube()
        val (whole, ring) = part.adding("ring", PatternFeature(cube, Placement.Around(Axis.Z), "6"))
        everyCopyStaysWhereItStood(whole, ring)
        val (quarter, arc) = part.adding("arc", PatternFeature(cube, Placement.Around(Axis.Z, angle = "90 deg"), "3"))
        everyCopyStaysWhereItStood(quarter, arc)
        val (over, flip) = part.adding(
            "over",
            PatternFeature(
                cube,
                Placement.Around(Axis.Y, listOf("20 mm", "0 mm", "0 mm"), "180 deg"),
                "2",
                across = Across(Axis.X, "40 mm", "2"),
            ),
        )
        everyCopyStaysWhereItStood(over, flip)
    }

    @Test
    fun theUnlinkedCopyFollowsThePatternNoMoreAndWhatNamedItNamesTheNewFeature() {
        val (part, cube) = cube()
        val (patterned, pattern) = part.adding("row", PatternFeature(cube, Placement.Along(Axis.X, "20 mm"), "3"))
        val (repeated, again) = patterned.adding(
            "again",
            PatternFeature(cube, Placement.Along(Axis.Z, "20 mm"), "2", body = BodyId.of(pattern, "3")),
        )
        val (unlinked, copy) = assertNotNull(repeated.unlinkingCopy(pattern, 3, evaluate(repeated)))
        assertEquals(
            BodyId.of(copy),
            (unlinked.feature(again).definition as PatternFeature).body,
            "the volume it repeated is the new feature's",
        )
        assertEquals(pattern to 2, unlinked.copyOf(BodyId.of(pattern, "2")))
        assertNull(unlinked.copyOf(BodyId.of(copy)))
        val wider = unlinked.updating(pattern) {
            it.copy(definition = (it.definition as PatternFeature).copy(placement = Placement.Along(Axis.X, "30 mm")))
        }
        val evaluation = evaluate(wider)
        assertTrue(Vec3(60.0, 0.0, 0.0).distanceTo(evaluation.bodies.getValue(BodyId.of(copy)).bounds.min) <= 1e-6, "it stays at 60 mm")
        assertTrue(Vec3(50.0, 0.0, 0.0).distanceTo(evaluation.bodies.getValue(BodyId.of(pattern, "2")).bounds.min) <= 1e-6, "the rest move")
        val saved = Document.of(unlinked)
        assertEquals(saved, DocumentFormat.decode(DocumentFormat.encode(saved)), "the unlinked places are saved")
    }

    @Test
    fun aCopyThatCannotStandAloneSaysWhy() {
        val (part, cube) = cube()
        val (around, ring) = part.adding("ring", PatternFeature(cube, Placement.Around(Axis.X), "3", Operation.Cut()))
        assertTrue("turned" in assertNotNull(around.whyNotUnlinkableCopy(ring, 2)), "a cut copy turned has no numbers to say it")
        val (row, pattern) = part.adding("row", PatternFeature(cube, Placement.Along(), "3"))
        assertNull(row.whyNotUnlinkableCopy(pattern, 3))
        assertNotNull(row.whyNotUnlinkableCopy(pattern, 1), "the source's own place is no copy")
        assertNull(row.unlinkingCopy(pattern, 1, evaluate(row)))
    }

    /** Copies a pattern cuts from a plate are no volumes of their own; each unlinked cuts where it cut. */
    @Test
    fun aCutCopyUnlinkedCutsWhereItCut() {
        val (plate, _) = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("100 mm", "20 mm"), "5 mm"))
        val (holed, hole) = plate.adding(
            "hole",
            ExtrudeFeature(
                ProfileDefinition.Rectangle("4 mm", "4 mm"),
                "10 mm",
                origin = listOf("8 mm", "8 mm", "-2 mm"),
                operation = Operation.Cut(),
            ),
        )
        val (part, pattern) = holed.adding("holes", PatternFeature(hole, Placement.Along(Axis.X, "20 mm"), "4", Operation.Cut()))
        val before = evaluate(part)
        val volume = { evaluation: Evaluation -> MassProperties.of(evaluation.bodies.getValue(BodyId("F1"))).volume }
        assertEquals(listOf(2, 3, 4), part.copiesOf(pattern, before))
        val (unlinked, copy) = assertNotNull(part.unlinkingCopy(pattern, 3, before))
        val after = evaluate(unlinked)
        assertTrue(kotlin.math.abs(volume(before) - volume(after)) <= 1e-6, "the plate as it was: ${volume(after)} for ${volume(before)}")
        assertTrue(unlinked.feature(copy).definition.operation is Operation.Cut, "the copy cuts")
        assertEquals(listOf(2, 4), unlinked.copiesOf(pattern, after))
        val fewer = unlinked.updating(pattern) { it.copy(definition = (it.definition as PatternFeature).copy(count = "2")) }
        assertTrue(volume(evaluate(fewer)) > volume(after), "the pattern makes fewer; the unlinked copy still cuts")
    }

    /** A feature carried already is carried again by a pattern along a line, each copy unlinked where it stood. */
    @Test
    fun aCopyOfAPlacedFeatureStandsWhereItStood() {
        val (part, cube) = cube()
        val placed = part.updating(cube) { it.copy(placement = VolumePlacement(by = listOf("0 mm", "5 mm", "0 mm"), angle = "30 deg")) }
        val (patterned, pattern) = placed.adding("row", PatternFeature(cube, Placement.Along(Axis.X, "20 mm"), "3"))
        everyCopyStaysWhereItStood(patterned, pattern)
    }

    /** Copies along a slanted line on the model, in rows too, each unlinked where it stood, as the move that put it there. */
    @Test
    fun everyCopyAlongALineOnTheModelStandsWhereItStood() {
        val (part, cube) = cube()
        val slant = kotlin.math.sqrt(0.5)
        val (lined, line) = part.adding("line", ConstructionFeature(Datum.FixedLine(listOf(0.0, 0.0, 0.0), listOf(slant, slant, 0.0))))
        val along = Placement.Along(spacing = "22 mm", along = TurnAxis.Construction(line))
        val (patterned, pattern) = lined.adding("row", PatternFeature(cube, along, "3", across = Across(Axis.Z, "15 mm", "2")))
        assertNull(patterned.whyNotUnlinkableCopy(pattern, 2))
        everyCopyStaysWhereItStood(patterned, pattern)
    }

    /** Holes cut along a slanted line: one unlinked cuts where it cut. */
    @Test
    fun aCutCopyAlongALineOnTheModelCutsWhereItCut() {
        val (plate, _) = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("100 mm", "100 mm"), "5 mm"))
        val (holed, hole) = plate.adding(
            "hole",
            ExtrudeFeature(
                ProfileDefinition.Rectangle("4 mm", "4 mm"),
                "10 mm",
                origin = listOf("8 mm", "8 mm", "-2 mm"),
                operation = Operation.Cut(),
            ),
        )
        val slant = kotlin.math.sqrt(0.5)
        val (lined, line) = holed.adding("line", ConstructionFeature(Datum.FixedLine(listOf(0.0, 0.0, 0.0), listOf(slant, slant, 0.0))))
        val along = Placement.Along(spacing = "20 mm", along = TurnAxis.Construction(line))
        val (part, pattern) = lined.adding("holes", PatternFeature(hole, along, "3", Operation.Cut()))
        val before = evaluate(part)
        val plateOf = { evaluation: Evaluation -> evaluation.bodies.getValue(BodyId("F1")) }
        val (unlinked, copy) = assertNotNull(part.unlinkingCopy(pattern, 3, before))
        val after = evaluate(unlinked)
        assertTrue(
            kotlin.math.abs(MassProperties.of(plateOf(before)).volume - MassProperties.of(plateOf(after)).volume) <= 1e-6,
            "the plate as it was",
        )
        assertTrue(
            MassProperties.of(plateOf(before)).centroid.distanceTo(MassProperties.of(plateOf(after)).centroid) <= 1e-6,
            "cut where it cut",
        )
        assertTrue(unlinked.feature(copy).definition.operation is Operation.Cut, "the copy cuts")
    }
}
