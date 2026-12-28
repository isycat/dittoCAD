package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.ConstructionPick
import dittocad.model.document.Datum
import dittocad.model.document.HandleOwner
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.DatumGeometry
import dittocad.viewport.FaceKey
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * docs/ux-standards.md §1: construction geometry is picked together with faces, edges and vertices, in either order, and
 * a face and a plane picked together offer the line where they meet, which a tap on the line tool makes at once.
 */
class ConstructionWithPicksTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample)
    private val view = sample.view
    private val plate get() = sample.evaluation.solids.getValue(BodyId("F1"))
    private val top get() = FaceKey("F1", plate.faces.maxBy { face -> (face.surface as? Plane)?.frame?.z?.z ?: -2.0 })
    private val height get() = (top.face.surface as Plane).frame.origin.z

    private fun across(): dittocad.model.document.FeatureId {
        sample.add("plane", ConstructionFeature(Datum.Plane(SketchPlane.XZ, listOf("0 mm", "7 mm", "0 mm"))))
        return sample.part.features.last().id
    }

    @Test
    fun aPlaneAndAFacePickTogetherInEitherOrder() {
        val plane = across()
        view.select(Pick.OnDatum(plane))
        view.select(Pick.OnFace(top), adding = true)
        assertEquals(Selection.Mixed(listOf(top), emptyList(), emptyList(), listOf(plane)), view.selection, "plane, then face")
        view.select(Pick.OnDatum(plane), adding = true)
        assertEquals(Selection.Faces(listOf(top)), view.selection, "added again, the plane comes out")
        view.select(Pick.OnDatum(plane), adding = true)
        assertEquals(Selection.Mixed(listOf(top), emptyList(), emptyList(), listOf(plane)), view.selection, "face, then plane")
        assertEquals("1 face, 1 construction", describe(sample, view.selection))
    }

    @Test
    fun aPlanesRowPickedWithCtrlJoinsAFacePickedOnTheModel() {
        // Regression case 520: a face picked on the model, then the plane's row with Ctrl, for the line where they meet.
        val plane = across()
        val isDatum = { id: dittocad.model.document.FeatureId -> id in sample.evaluation.datums }
        view.select(Pick.OnFace(top))
        view.select(toggledRow(view.selection, Selection.Feature(plane), isDatum))
        assertEquals(Selection.Mixed(listOf(top), emptyList(), emptyList(), listOf(plane)), view.selection, "the face and the plane")
        assertEquals(
            Selection.Faces(listOf(top)),
            toggledRow(view.selection, Selection.Feature(plane), isDatum),
            "again, the plane comes out",
        )
    }

    @Test
    fun anyTwoPicksShowTheLeastDistanceBetweenThemConstructionAmongThem() {
        // A plane 5 mm over the plate's top, a line along X 3 mm over it, and a point 4 mm over its middle: each with
        // the top shows how far apart they are; two of them together too.
        fun add(datum: Datum): dittocad.model.document.FeatureId {
            sample.add("construction", ConstructionFeature(datum))
            return sample.part.features.last().id
        }
        val over = add(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "${height + 5} mm")))
        val line = add(Datum.Line(Axis.X, listOf("0 mm", "10 mm", "${height + 3} mm")))
        val point = add(Datum.Point(listOf("20 mm", "20 mm", "${height + 4} mm")))
        fun least() = annotationsOf(sample).filterIsInstance<dittocad.viewport.Annotation.Span>().map { it.from.distanceTo(it.to) }
        listOf(over to 5.0, line to 3.0, point to 4.0).forEach { (id, apart) ->
            view.select(Selection.Mixed(listOf(top), emptyList(), emptyList(), listOf(id)))
            assertEquals(true, least().any { abs(it - apart) < 1e-6 }, "the top and $id: ${least()}")
        }
        view.select(Selection.Mixed(emptyList(), emptyList(), emptyList(), listOf(over, line)))
        assertEquals(true, least().any { abs(it - 2.0) < 1e-6 }, "the plane and the line: ${least()}")
        view.select(Selection.Mixed(emptyList(), emptyList(), emptyList(), listOf(line, point)))
        assertEquals(true, least().any { abs(it - kotlin.math.hypot(10.0, 1.0)) < 1e-6 }, "the line and the point: ${least()}")
    }

    @Test
    fun theLineToolMakesTheLineWhereTheyMeetAndSaysSo() {
        val plane = across()
        view.select(Selection.Mixed(listOf(top), emptyList(), emptyList(), listOf(plane)))
        workspace.runCommand(Commands.ADD_LINE)
        // A plain line tied where the two meet (CON-03): it runs along X, as the face and the plane meet.
        assertIs<Datum.Line>((sample.part.features.last().definition as ConstructionFeature).datum)
        assertEquals(2, sample.document.snapLinks.count { it.handle.of == HandleOwner.Feature(sample.part.features.last().id) })
        assertEquals("Line where 2 planes meet", sample.view.announced?.name)
        val made = sample.evaluation.datums[sample.part.features.last().id] as DatumGeometry.Line
        assertEquals(1.0, abs(made.direction.normalized().x), 1e-9, "along X")
        assertEquals(0.0, abs(made.origin.y - 7.0) + abs(made.origin.z - height), 1e-4)
    }

    @Test
    fun slantedPlanesMeetAlongASlantedLine() {
        // Upright, through the Z axis at 45 degrees to X and Y, it meets the top face along no axis of the model.
        val points = listOf(listOf("0 mm", "0 mm", "0 mm"), listOf("1 mm", "1 mm", "0 mm"), listOf("0 mm", "0 mm", "1 mm"))
        assertNotNull(sample.addConstruction("plane", ConstructionPick.ThroughPoints(points)))
        val plane = sample.part.features.last().id
        view.select(Selection.Mixed(listOf(top), emptyList(), emptyList(), listOf(plane)))
        workspace.runCommand(Commands.ADD_LINE)
        // A plain line, turned to run where they meet and tied there (CON-03).
        assertIs<Datum.Line>((sample.part.features.last().definition as ConstructionFeature).datum)
        val made = sample.evaluation.datums[sample.part.features.last().id] as DatumGeometry.Line
        val slanted = (sample.evaluation.datums[plane] as DatumGeometry.Plane).frame
        assertEquals(0.0, made.direction dot slanted.z.normalized(), 1e-9, "in the slanted plane")
        assertEquals(0.0, made.direction.z, 1e-9, "and in the top face's")
        assertEquals(height, made.origin.z, 1e-6)
        assertEquals(0.0, (made.origin - slanted.origin) dot slanted.z.normalized(), 1e-6)
    }

    @Test
    fun parallelPlanesMeetNowhere() {
        sample.add("plane", ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "50 mm"))))
        view.select(Selection.Mixed(listOf(top), emptyList(), emptyList(), listOf(sample.part.features.last().id)))
        assertNull(ConstructionPicks.lineWhereMeet(sample))
    }

    @Test
    fun aPlaneGoneDropsOutOfTheSelection() {
        val plane = across()
        view.select(Selection.Mixed(listOf(top), emptyList(), emptyList(), listOf(plane)))
        workspace.runCommand(Commands.UNDO)
        assertEquals(Selection.Faces(listOf(top)), view.selection)
    }
}
