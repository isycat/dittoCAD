package dittocad.ui

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Vec3
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.DocumentFormat
import dittocad.model.evaluation.DatumGeometry
import dittocad.viewport.FaceKey
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * docs/ux-standards.md §1: a round thing gives its axis wherever an axis is asked. A hole's round face, or the circle
 * round its rim, picked with the line tool tapped makes a line on its axis, linked to the face and saying so; unlinked,
 * the line stays where the axis lay, and linked again it follows the face once more; it is saved and read back.
 */
class RoundAxesTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample)
    private val view = sample.view
    private val pickables = Pickables(view.shown)

    // The plate's hole, of radius 8, runs through it along Z.
    private val hole: FaceKey get() = view.shown.faces.first { it.body == PLATE && (it.face.surface as? Cylinder)?.radius == 8.0 }
    private val axis get() = (hole.face.surface as Cylinder).frame

    private fun made() = sample.part.features.last()

    private fun line() = sample.evaluation.datums[made().id] as DatumGeometry.Line

    private fun assertOnAxis(line: DatumGeometry.Line) {
        val offset = line.origin - axis.origin
        assertEquals(0.0, (offset - axis.z * (offset dot axis.z)).length, 1e-6, "through the hole's axis")
        assertEquals(1.0, abs(line.direction dot axis.z), 1e-9, "along it")
    }

    @Test
    fun aRoundFacePickedGivesTheLineOnItsAxisLinkedToIt() {
        view.select(Selection.Faces(listOf(hole)))
        workspace.runCommand(Commands.ADD_LINE)
        assertIs<Datum.OnAxis>((made().definition as ConstructionFeature).datum)
        assertEquals("Line from cylinder", view.announced?.name)
        assertOnAxis(line())
        view.select(Selection.Faces(listOf(hole)))
        workspace.runCommand(Commands.ADD_RAY)
        assertEquals(Direction.ALONG, ((made().definition as ConstructionFeature).datum as Datum.OnAxis).runs)
        assertTrue(line().ray, "a ray runs one way from the axis's origin")
    }

    @Test
    fun aCircleEdgeGivesTheAxisOfTheRoundFaceItBounds() {
        val rim = pickables.edges.map { it.key }.first { it.body == PLATE && (it.edge.curve as? Circle)?.radius == 8.0 }
        view.select(Selection.Edges(listOf(rim)))
        workspace.runCommand(Commands.ADD_LINE)
        assertEquals("Line from circle", view.announced?.name)
        assertOnAxis(line())
    }

    @Test
    fun unlinkedItStaysWhereTheAxisLayAndLinksAgain() {
        view.select(Selection.Faces(listOf(hole)))
        workspace.runCommand(Commands.ADD_LINE)
        val id = made().id
        val linked = line()
        sample.unlink(id)
        val fixed = assertIs<Datum.FixedLine>((sample.part.feature(id).definition as ConstructionFeature).datum)
        val now = sample.evaluation.datums[id] as DatumGeometry.Line
        assertEquals(0.0, now.origin.distanceTo(linked.origin) + now.direction.distanceTo(linked.direction), 1e-9)
        assertEquals(Vec3(fixed.direction[0], fixed.direction[1], fixed.direction[2]), linked.direction)
        sample.relink(id)
        assertIs<Datum.OnAxis>((sample.part.feature(id).definition as ConstructionFeature).datum)
        assertOnAxis(sample.evaluation.datums[id] as DatumGeometry.Line)
    }

    @Test
    fun linesOnAnAxisAndFixedLinesAreSavedAndReadBack() {
        view.select(Selection.Faces(listOf(hole)))
        workspace.runCommand(Commands.ADD_LINE)
        val id = made().id
        val linked = DocumentFormat.decode(DocumentFormat.encode(sample.document))
        assertEquals(sample.document, linked)
        sample.unlink(id)
        assertEquals(sample.document, DocumentFormat.decode(DocumentFormat.encode(sample.document)))
    }

    private companion object {
        const val PLATE = "F1"
    }
}
