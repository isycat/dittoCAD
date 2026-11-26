package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A composite element's Combine children (the owner's name, 2026-11-16): its volumes are one solid wherever they meet,
 * overlapping or sharing a face, as an add makes them; off, each stays its own, as an imported file's solids do.
 */
class CombineChildrenTest {
    /** A tray's floor and a wall standing on it, sharing a face, and a block apart from both, in one element. */
    private fun tray(joined: Boolean = true): Part {
        val (start, element) = Part().addingElement("tray", joined = joined)
        return start
            .adding("floor", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "2 mm"), element = element).first
            .adding(
                "wall",
                ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "2 mm"), "10 mm", origin = listOf("0 mm", "0 mm", "2 mm")),
                element = element,
            ).first
            .adding(
                "block",
                ExtrudeFeature(ProfileDefinition.Rectangle("5 mm", "5 mm"), "5 mm", origin = listOf("100 mm", "0 mm", "0 mm")),
                element = element,
            ).first
    }

    @Test
    fun volumesThatShareAFaceAreOneSolidAndOneApartStaysItsOwn() {
        val evaluation = Evaluator().evaluate(tray())
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        assertEquals(setOf(BodyId("F1"), BodyId("F3")), evaluation.bodies.keys, "the wall is added to the floor, kept under its id")
        val floor = evaluation.bodies.getValue(BodyId("F1"))
        assertEquals(1, floor.shells.size, "one closed solid, no seam between floor and wall")
        assertNear(40.0 * 20.0 * 2.0 + 40.0 * 2.0 * 10.0, MassProperties.of(floor).volume, "both volumes, once")
    }

    @Test
    fun anExtrusionLinkedToAVolumeTakenIntoAnotherFindsItsFaceThere() {
        // Linked while the wall was a volume of its own (report 73): joined, its top is a face of the floor's solid.
        val wallTop = ProfileDefinition.Face(FaceLink(BodyId("F2"), "F2.top"))
        val part = tray().adding("raised", ExtrudeFeature(wallTop, "3 mm")).first
        val evaluation = Evaluator().evaluate(part)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        val raised = evaluation.bodies.getValue(BodyId("F4"))
        assertNear(40.0 * 2.0 * 3.0, MassProperties.of(raised).volume, "the wall's top, raised 3 mm")
        assertNear(12.0, raised.bounds.min.z, "standing on the wall's top")
    }

    @Test
    fun childElementsThatMeetAreOneSolidWithFacesAsOneExtrusionHas() {
        val (start, tray) = Part().addingElement("tray")
        val (floored, floor) = start.addingElement("floor", tray)
        val (walled, wall) = floored.addingElement("wall", tray)
        val part = walled
            .adding("floor", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "2 mm"), element = floor).first
            .adding(
                "wall",
                ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "2 mm"), "10 mm", origin = listOf("0 mm", "0 mm", "2 mm")),
                element = wall,
            ).first
        val evaluation = Evaluator().evaluate(part)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        val solid = evaluation.bodies.values.single()
        assertEquals(1, solid.shells.size)
        // An L extruded has its two ends, six sides: the floor's and the wall's flush faces are one face each.
        assertEquals(8, solid.faces.size, "${solid.faces.map { it.name.value }}")
    }

    @Test
    fun offEachVolumeStaysItsOwn() {
        val evaluation = Evaluator().evaluate(tray(joined = false))
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        assertEquals(setOf(BodyId("F1"), BodyId("F2"), BodyId("F3")), evaluation.bodies.keys)
    }

    @Test
    fun aNewElementAddsAllAndOneSavedBeforeKeepsItsVolumesApart() {
        val part = tray()
        assertTrue(part.element(ElementId("E1")).joined, "on unless turned off")
        val saved = DocumentFormat.encode(Document.of(part)).replace("\"version\": ${Document.VERSION}", "\"version\": 69")
        assertFalse(DocumentFormat.decode(saved).parts.single().element(ElementId("E1")).joined, "a file from before kept as it was")
        val off = DocumentFormat.decode(DocumentFormat.encode(Document.of(tray(joined = false))))
        assertFalse(off.parts.single().element(ElementId("E1")).joined, "off is saved")
    }

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(kotlin.math.abs(expected - actual) < 1e-6, "$what: expected $expected, got $actual")
}
