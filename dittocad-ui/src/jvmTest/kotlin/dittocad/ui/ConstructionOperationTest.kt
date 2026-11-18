package dittocad.ui

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.evaluation.DatumGeometry
import dittocad.viewport.EdgeKey
import dittocad.viewport.VertexKey
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * docs/ux-standards.md §3 and §11: every way of a construction tool can be chosen whatever is picked, nothing included,
 * and opens as an operation that takes its picks in any order, shows what it places once they place something, and is
 * applied as one edit or cancelled leaving nothing (owner reports 606, 607); any point counts as a point however it was
 * picked (613); a line or an edge picked and P makes a plane at an angle about it, the angle open to type and a ring to
 * drag (614).
 */
class ConstructionOperationTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample)
    private val view get() = sample.view
    private val plate get() = sample.evaluation.bodies.getValue(BodyId("F1"))
    private val corners get() = plate.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinctBy { it.position }
    private fun corner(index: Int) = Pick.OnVertex(VertexKey("F1", corners[index], emptySet()))

    private fun lastDatum(): Datum = (sample.part.features.last().definition as ConstructionFeature).datum

    @Test
    fun aWayChosenWithNothingPickedWaitsForItsPicksAndAppliesAsOneEdit() {
        view.select(Selection.Empty)
        val before = sample.part.features.size
        val history = sample.historyLength
        workspace.runCommand(Commands.ADD_PLANE)
        workspace.holdMenus.keys(workspace, "3")
        val open = assertIs<OpenTool.Construct>(sample.openTool(), "Plane from 3 points opens as an operation")
        assertEquals("Pick 3 points", open.says, "it says what it waits for")
        assertEquals(false, open.applies)
        assertEquals(before, sample.part.features.size, "nothing shows yet")
        // Corners not on one line, clicked one after another without Shift, each added to its picks.
        val three = listOf(0, 1, 2).takeIf { square(it) } ?: listOf(0, 1, 3)
        three.forEach { view.constructClicked(corner(it)) }
        assertEquals(before + 1, sample.part.features.size, "the plane shows once three points are picked")
        assertEquals(true, sample.openTool()?.applies)
        assertEquals(sample.historyLength, history, "shown, not yet an edit")
        sample.applyTool()
        assertNull(sample.openTool())
        assertEquals(before + 1, sample.part.features.size)
        assertEquals(Selection.Feature(sample.part.features.last().id), view.selection, "what it made is picked")
        assertEquals(history + 1, sample.historyLength, "one edit")
        sample.undo()
        assertEquals(before, sample.part.features.size, "undone in one step")
    }

    @Test
    fun aPickClickedAgainIsTakenOutAndCancelLeavesNothing() {
        view.select(Selection.Vertices(listOf(VertexKey("F1", corners[0], emptySet()))))
        val picked = view.selection
        val before = sample.part.features.size
        val history = sample.historyLength
        workspace.runWay(HoldTools.LINE.ways.first { it.id == HoldTools.LINE_FROM_POINTS })
        assertIs<OpenTool.Construct>(sample.openTool(), "one point picked: Line from 2 points waits for the other")
        view.constructClicked(corner(1))
        assertEquals(before + 1, sample.part.features.size, "two points: the line shows")
        view.constructClicked(corner(1))
        assertEquals(before, sample.part.features.size, "clicked again, the point is taken out, and the line with it")
        view.constructClicked(corner(1))
        sample.cancelTool()
        assertNull(sample.openTool())
        assertEquals(before, sample.part.features.size, "cancelled: nothing made")
        assertEquals(history, sample.historyLength, "and nothing to undo")
        assertEquals(picked, view.selection, "what was picked as it opened is picked again")
    }

    @Test
    fun aConstructionPointPickedAsARowIsAPointToEveryWay() {
        sample.add("point", ConstructionFeature(Datum.Point(listOf("5 mm", "6 mm", "7 mm"))))
        val point = sample.part.features.last().id
        val through = HoldTools.LINE.ways.first { it.id == Commands.LINE_THROUGH_POINT }
        // Picked on the model, in the elements panel, or with another row: one point each time (owner report 613).
        listOf(Selection.Feature(point), Selection.Mixed(emptyList(), emptyList(), emptyList(), listOf(point))).forEach {
            view.select(it)
            assertTrue(workspace.available(through.id) && workspace.commands.first { c -> c.id == through.id }.onBar(workspace), "$it")
        }
        sample.add("point", ConstructionFeature(Datum.Point(listOf("15 mm", "6 mm", "7 mm"))))
        view.select(Selection.Rows(listOf(Selection.Feature(point), Selection.Feature(sample.part.features.last().id))))
        assertEquals(2, sample.constructionInputs().points.size, "two point rows: two points")
        workspace.runCommand(Commands.ADD_LINE)
        assertIs<Datum.Line>(lastDatum(), "Line from 2 points, the one way two points allow")
    }

    @Test
    fun anEdgePickedAndPMakesAPlaneAtAnAngleFromItsFaceToTypeOrDrag() {
        val edge = plate.edges.first { it.curve is Line }
        val faces = plate.faces.filter { face -> edge in face.edges }.map { it.name }.toSet()
        view.select(Selection.Edges(listOf(EdgeKey("F1", edge, faces))))
        workspace.runCommand(Commands.ADD_PLANE)
        val made = sample.part.features.last()
        assertIs<Datum.AtAngle>(lastDatum(), "one line picked: Plane at angle about line, at once")
        assertEquals(Opening(made.id, SizeField.ANGLE), view.opening?.copy(onModel = null), "its angle open to type at once")
        assertTrue(view.announced?.name.orEmpty().startsWith("Plane at angle about line, from the face"), "${view.announced}")
        val plane = assertIs<DatumGeometry.Plane>(sample.evaluation.datums[made.id]).frame
        val (a, b) = edge.startVertex.position to edge.endVertex.position
        listOf(a, b).forEach { assertEquals(0.0, (it - plane.origin) dot plane.z.normalized(), 1e-9, "the plane holds the edge") }
        // Typed, as the field takes it: 30 degrees from the face, out of the volume.
        sample.update(made.id) { it.copy(definition = withLeadingValue(it.definition, "30 deg")) }
        val turned = assertIs<DatumGeometry.Plane>(sample.evaluation.datums[made.id]).frame
        val faces30 = plate.faces.filter { it.name in faces && it.surface is Plane }
        assertTrue(
            faces30.any { abs(abs(it.normalAt((a + b) / 2.0) dot turned.z.normalized()) - cos(PI / 6)) < 1e-9 },
            "30 degrees from a face the edge bounds",
        )
        // And dragged: a ring about the edge sets its angle.
        val ring = assertNotNull(PlaneAtAngle.ringOf(lastDatum() as Datum.AtAngle, sample.evaluation.parameters.inScope))
        assertTrue(ring.ring && ring.drags)
        assertEquals(0.0, (ring.direction cross (b - a).normalized()).length, 1e-9, "about the edge")
    }

    @Test
    fun aConstructionLineGivesItsAngleFromTheModelsPlaneThatHoldsIt() {
        sample.add("line", ConstructionFeature(Datum.Line()))
        view.select(Selection.Feature(sample.part.features.last().id))
        workspace.runCommand(Commands.ADD_PLANE)
        val datum = assertIs<Datum.AtAngle>(lastDatum())
        assertEquals("XZ plane", datum.reference, "a Z line's angle is from the XZ plane")
        val plane = assertIs<DatumGeometry.Plane>(sample.evaluation.datums[sample.part.features.last().id]).frame
        assertEquals(cos(PI / 4), abs(plane.z.normalized() dot Vec3.Y), 1e-9, "45 degrees from it")
    }

    private fun square(indices: List<Int>): Boolean {
        val (a, b, c) = indices.map { corners[it].position }
        return ((b - a) cross (c - a)).length > 1e-6
    }
}
