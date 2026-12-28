package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dittocad.kernel.check.MassProperties
import dittocad.model.document.Across
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PathReference
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RotationAxis
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.viewport.FaceKey
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A picked volume patterned or mirrored from the selection's actions, its placement and plane then set in the inspector. */
@OptIn(ExperimentalTestApi::class)
class RepeatCommandTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")
    private val session = Session(Part().adding("block", block).first, "block")
    private val workspace = Workspace(session)

    private fun volume(body: String) = MassProperties.of(session.evaluation.solids.getValue(BodyId(body))).volume

    private fun bounds(body: String) = session.evaluation.bodies.getValue(BodyId(body)).bounds

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    @Test
    fun aPickedVolumeIsPatternedAlongXApartAndPlacedRoundAnAxisInTheInspector() = uiTest {
        assertFalse(workspace.runsOnPicks(Commands.PATTERN), "not without a volume picked")
        session.view.select(Selection.Body(BodyId("F1")))
        assertTrue(workspace.runCommand(Commands.PATTERN))
        val pattern = session.part.features.last()
        val along = Placement.Along(Axis.X, "15 mm")
        assertEquals(
            PatternFeature(FeatureId("F1"), along, "3", body = BodyId("F1")),
            pattern.definition,
            "the body picked, whole",
        )
        assertEquals(Selection.Feature(pattern.id), session.view.selection, "selected, for its placement to be set")
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(setOf("F1", "F2/2", "F2/3"), session.evaluation.bodies.keys.map { it.value }.toSet())
        assertNear(1000.0, volume("F2/3"), "each copy the block's volume")
        assertNear(30.0, bounds("F2/3").minX, "the third 30 mm along X, apart from the second")
        assertEquals("pattern", kindOf(pattern))
        assertEquals("pattern", pattern.name, "named in lowercase, as every feature is")

        setContent { DittoScreen(workspace) }
        onNodeWithText("Around").performClick()
        waitForIdle()
        assertIs<Placement.Around>((session.part.features.last().definition as PatternFeature).placement)
        assertEquals(emptyList(), session.evaluation.problems)
        assertNear(-5.0 - 5.0 * sqrt(3.0), bounds("F2/2").minX, "a third of a turn about Z takes the block's far corner to x = -5 - 5√3")
    }

    @Test
    fun aPatternMadeWithoutItsLineOpensAsItsToolWhichEnterAppliesAndEscapeTakesBack() {
        session.view.select(Selection.Body(BodyId("F1")))
        assertTrue(workspace.runCommand(Commands.PATTERN))
        val pattern = session.part.features.last().id
        assertEquals(pattern, session.view.pickingFace, "waiting for a line or face to place it")
        assertEquals(pattern, session.view.inContext?.feature, "open as its tool")
        assertTrue(session.toolOpen, "Enter and Escape are the tool's")
        session.applyTool()
        assertEquals(pattern, session.part.features.last().id, "applied, kept")
        assertNull(session.view.pickingFace, "no wait left once applied")
        assertNull(session.view.inContext, "closed")
        session.view.select(Selection.Body(BodyId("F1")))
        assertTrue(workspace.runCommand(Commands.PATTERN))
        val count = session.part.features.size
        session.cancelTool()
        assertEquals(count - 1, session.part.features.size, "cancelled, its making taken back")
        assertNull(session.view.pickingFace, "no wait left once cancelled")
    }

    @Test
    fun aPatternSetAlongAPathNoLongerWaitsForALine() {
        var path = SketchDefinition()
        val (start, end) = listOf(0.0 to 0.0, 0.0 to 40.0).map { (x, y) -> path.addingPoint(x, y).also { path = it.first }.second }
        val line = path.addingCurve { SketchCurve.Line(it, start, end) }.also { path = it.first }.second
        val sketched = Session(Part().adding("block", block).first.adding("path", SketchFeature(path)).first, "path")
        sketched.view.select(Selection.Body(BodyId("F1")))
        assertTrue(Workspace(sketched).runCommand(Commands.PATTERN))
        val pattern = sketched.part.features.last()
        assertEquals(pattern.id, sketched.view.pickingFace, "waiting for a line")
        sketched.setDefinition(
            pattern.id,
            (pattern.definition as PatternFeature).copy(placement = Placement.Path(FeatureId("F2"), listOf(line))),
        )
        assertNull(sketched.view.pickingFace, "placed by the path, nothing left for a click to give it")
    }

    @Test
    fun aPatternWithoutASketchTakesEdgesOneAtATime() = uiTest {
        session.view.select(Selection.Body(BodyId("F1")))
        assertTrue(workspace.runCommand(Commands.PATTERN))
        setContent { DittoScreen(workspace) }
        onNodeWithText("Path").performClick()
        waitForIdle()
        val pattern = session.part.features.last().id
        assertEquals(pattern, session.view.pickingCurves?.feature)
        val first = EdgeReference(FaceReference("F1.side0"), FaceReference("F1.top"))
        val second = EdgeReference(FaceReference("F1.side1"), FaceReference("F1.top"))
        session.pickEdge(pattern, first, adding = false)
        session.pickEdge(pattern, second, adding = true)
        assertEquals(PathReference.Edges(listOf(first, second)), session.pathOf(pattern))
        assertEquals(emptyList(), session.evaluation.problems)
        session.pickEdge(pattern, first, adding = true)
        assertEquals(PathReference.Edges(listOf(second)), session.pathOf(pattern))
    }

    @Test
    fun aPatternIsPlacedAlongASketchedPathInTheInspector() = uiTest {
        var path = SketchDefinition()
        val (start, end) = listOf(0.0 to 0.0, 0.0 to 40.0).map { (x, y) -> path.addingPoint(x, y).also { path = it.first }.second }
        val line = path.addingCurve { SketchCurve.Line(it, start, end) }.also { path = it.first }.second
        val sketched = Session(Part().adding("block", block).first.adding("path", SketchFeature(path)).first, "path")
        val inside = Workspace(sketched)
        sketched.view.select(Selection.Body(BodyId("F1")))
        assertTrue(inside.runCommand(Commands.PATTERN))
        setContent { DittoScreen(inside) }
        onNodeWithText("Path").performClick()
        waitForIdle()
        val placement = (sketched.part.features.last().definition as PatternFeature).placement
        assertEquals(Placement.Path(FeatureId("F2"), listOf(line)), placement, "along the sketch's line")
        assertEquals(emptyList(), sketched.evaluation.problems)
        val last = sketched.evaluation.bodies.getValue(BodyId("F3/3")).bounds
        assertNear(40.0, last.minY, "the last copy at the line's far end")
    }

    @Test
    fun aPickedBodyIsMirroredWholeWithWhatLaterFeaturesCutFromIt() {
        val plate = ExtrudeFeature(
            ProfileDefinition.Rectangle("30 mm", "20 mm"),
            "5 mm",
            origin = listOf("10 mm", "0 mm", "0 mm"),
        )
        val hole = ExtrudeFeature(
            ProfileDefinition.Circle("3 mm"),
            "5 mm",
            origin = listOf("25 mm", "10 mm", "0 mm"),
            operation = Operation.Cut(),
        )
        val drilled = Session(Part().adding("plate", plate).first.adding("hole", hole).first, "plate")
        drilled.view.select(Selection.Body(BodyId("F1")))
        assertTrue(Workspace(drilled).runCommand(Commands.MIRROR))
        assertEquals(emptyList(), drilled.evaluation.problems)
        val image = MassProperties.of(drilled.evaluation.solids.getValue(BodyId("F3"))).volume
        assertNear(30.0 * 20.0 * 5.0 - PI * 9.0 * 5.0, image, "the plate's image has its hole")
        assertNear(-40.0, drilled.evaluation.bodies.getValue(BodyId("F3")).bounds.minX, "reflected in the YZ plane")
    }

    @Test
    fun aPickedHoleIsPatternedAsItCuts() {
        val plate = ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "20 mm"), "5 mm")
        val hole = ExtrudeFeature(
            ProfileDefinition.Circle("2 mm"),
            "5 mm",
            origin = listOf("5 mm", "10 mm", "0 mm"),
            operation = Operation.Cut(),
        )
        val drilled = Session(Part().adding("plate", plate).first.adding("hole", hole).first, "plate")
        drilled.view.select(Selection.Feature(FeatureId("F2")))
        assertTrue(Workspace(drilled).runCommand(Commands.PATTERN))
        val pattern = drilled.part.features.last().definition as PatternFeature
        assertEquals(Operation.Cut(), pattern.operation, "the copies cut, as the hole does")
        assertEquals(emptyList(), drilled.evaluation.problems)
        val left = MassProperties.of(drilled.evaluation.solids.getValue(BodyId("F1"))).volume
        assertNear(60.0 * 20.0 * 5.0 - 3 * PI * 4.0 * 5.0, left, "the plate less three holes")
    }

    @Test
    fun aPickedVolumeIsMirroredInTheYzPlaneThenInAFacePickedForIt() = uiTest {
        session.view.select(Selection.Feature(FeatureId("F1")))
        assertTrue(workspace.runCommand(Commands.MIRROR))
        val mirror = session.part.features.last()
        assertEquals(MirrorFeature(FeatureId("F1"), PlaneReference.Principal()), mirror.definition)
        assertEquals(emptyList(), session.evaluation.problems)
        assertNear(1000.0, volume("F2"), "the image keeps the block's volume")
        assertNear(-10.0, bounds("F2").minX, "reflected in the YZ plane")
        assertEquals("mirror", kindOf(mirror))

        setContent { DittoScreen(workspace) }
        // The plane's one select field lists a pick on the model last.
        onNodeWithTag("$SELECT_FIELD:In").performClick()
        waitForIdle()
        onNodeWithTag("$SELECT_OPTION:${OnModel.FACE.pick}").performClick()
        waitForIdle()
        assertEquals(mirror.id, session.view.pickingFace, "it waits for a face")
        val body = session.evaluation.solids.getValue(BodyId("F1"))
        val side = body.faces.single { face -> abs(face.bounds.minX - 10.0) < 1e-9 && abs(face.bounds.maxX - 10.0) < 1e-9 }
        session.facePicked(mirror.id, FaceKey("F1", side))
        session.view.pickingFace = null
        waitForIdle()
        assertIs<PlaneReference.Face>((session.part.features.last().definition as MirrorFeature).plane)
        assertEquals(emptyList(), session.evaluation.problems)
        assertNear(10.0, bounds("F2").minX, "reflected in the block's face at x = 10 mm")
        assertNull(session.view.pickingFace)
    }

    private fun face(normal: (dittocad.kernel.math.Aabb) -> Boolean) =
        FaceKey("F1", session.evaluation.solids.getValue(BodyId("F1")).faces.single { normal(it.bounds) })

    /** The volume, Mirror, the face, and it is made. */
    @Test
    fun aMirrorTakesTheFlatFaceClickedNextWithNothingElseAsked() {
        session.view.select(Selection.Feature(FeatureId("F1")))
        assertTrue(workspace.runCommand(Commands.MIRROR))
        val mirror = session.part.features.last().id
        assertEquals(mirror, session.view.pickingFace, "it waits for the plane at once")
        session.facePicked(mirror, face { abs(it.minX - 10.0) < 1e-9 && abs(it.maxX - 10.0) < 1e-9 })
        assertIs<PlaneReference.Face>((session.part.feature(mirror).definition as MirrorFeature).plane)
        assertNear(10.0, bounds("F2").minX, "reflected in the block's face at x = 10 mm")
    }

    @Test
    fun aMirrorTakesAConstructionPlaneClickedNext() {
        val withPlane = Part().adding("block", block).first
            .adding("plane", ConstructionFeature(Datum.Plane(SketchPlane.YZ, listOf("20 mm", "0 mm", "0 mm")))).first
        val planed = Session(withPlane, "plane")
        planed.view.select(Selection.Feature(FeatureId("F1")))
        assertTrue(Workspace(planed).runCommand(Commands.MIRROR))
        val mirror = planed.part.features.last().id
        planed.datumPicked(mirror, FeatureId("F2"))
        assertEquals(PlaneReference.Construction(FeatureId("F2")), (planed.part.feature(mirror).definition as MirrorFeature).plane)
        assertEquals(emptyList(), planed.evaluation.problems)
        assertNear(30.0, planed.evaluation.bodies.getValue(BodyId(mirror.value)).bounds.minX, "reflected in the plane at x = 20 mm")
    }

    /** The volume, Pattern, the count, the face. */
    @Test
    fun aPatternTypesItsCountThenGoesAlongTheAxisOfAFlatFaceClickedNext() {
        session.view.select(Selection.Body(BodyId("F1")))
        assertTrue(workspace.runCommand(Commands.PATTERN))
        val pattern = session.part.features.last().id
        assertEquals(SizeField.COUNT, session.view.opening?.field, "its count open to type")
        assertEquals(pattern, session.view.pickingFace, "and its direction waiting for a click")
        session.facePicked(pattern, face { abs(it.minZ - 10.0) < 1e-9 && abs(it.maxZ - 10.0) < 1e-9 })
        assertEquals(
            Placement.Along(Axis.Z, "15 mm"),
            (session.part.feature(pattern).definition as PatternFeature).placement,
            "up, off the top",
        )
        session.facePicked(pattern, face { abs(it.minY) < 1e-9 && abs(it.maxY) < 1e-9 })
        assertEquals(
            Placement.Along(Axis.Y, "-15 mm"),
            (session.part.feature(pattern).definition as PatternFeature).placement,
            "the way the front faces",
        )
        assertEquals(emptyList(), session.evaluation.problems)
        assertNear(-30.0, bounds("F2/3").minY, "the third 30 mm towards the front")
    }

    /** A plane picked with the volume before Mirror, its row beside the volume's: reflected in it, nothing left to click. */
    @Test
    fun aVolumeAndAPlanePickedTogetherAreMirroredAtOnce() {
        val withPlane = Part().adding("block", block).first
            .adding("plane", ConstructionFeature(Datum.Plane(SketchPlane.YZ, listOf("20 mm", "0 mm", "0 mm")))).first
        val planed = Session(withPlane, "plane")
        planed.view.select(Selection.Rows(listOf(Selection.Feature(FeatureId("F1")), Selection.Feature(FeatureId("F2")))))
        val inside = Workspace(planed)
        assertFalse(inside.runsOnPicks(Commands.PATTERN), "a plane is no line to repeat round")
        assertTrue(inside.runCommand(Commands.MIRROR))
        val mirror = planed.part.features.last()
        assertEquals(PlaneReference.Construction(FeatureId("F2")), (mirror.definition as MirrorFeature).plane)
        assertNull(planed.view.pickingFace, "nothing waits for a click")
        assertNear(30.0, planed.evaluation.bodies.getValue(BodyId(mirror.id.value)).bounds.minX, "reflected in the plane at x = 20 mm")
    }

    /** A slanted line picked with the volume before Pattern: repeated along it, its count open to type (format 106). */
    @Test
    fun aVolumeAndASlantedLinePickedTogetherArePatternedAlongIt() {
        val slant = sqrt(0.5)
        val withLine = Part().adding("block", block).first
            .adding("line", ConstructionFeature(Datum.Line(Axis.X))).first
            .updating(FeatureId("F2")) { it.copy(rotation = listOf("0 deg", "0 deg", "45 deg")) }
        val lined = Session(withLine, "line")
        lined.view.select(Selection.Rows(listOf(Selection.Feature(FeatureId("F2")), Selection.Feature(FeatureId("F1")))))
        val inside = Workspace(lined)
        assertFalse(inside.runsOnPicks(Commands.MIRROR), "a line is no plane to mirror in")
        assertTrue(inside.runCommand(Commands.PATTERN))
        val pattern = lined.part.features.last()
        val placement = (pattern.definition as PatternFeature).placement
        assertEquals(
            Placement.Along(spacing = "22 mm", along = RotationAxis.Construction(FeatureId("F2"))),
            placement,
            "half as far again as it is wide that way",
        )
        assertEquals(SizeField.COUNT, lined.view.opening?.field, "its count open to type")
        assertNull(lined.view.pickingFace, "nothing else waits for a click")
        assertEquals(emptyList(), lined.evaluation.problems)
        val third = lined.evaluation.bodies.getValue(BodyId("${pattern.id.value}/3")).bounds.min
        assertNear(44.0 * slant, third.x, "the third two steps along the line in x")
        assertNear(44.0 * slant, third.y, "and in y")
        val written = DocumentFormat.encode(dittocad.model.document.Document(parts = listOf(lined.part)))
        assertEquals(lined.part, DocumentFormat.decode(written).parts.single(), "kept in the file")
    }

    /**
     * A mirror in a face of the model: the volume, the face clicked with
     * Ctrl beside it, Mirror: reflected in the face at once, one step to undo, nothing left to click.
     */
    @Test
    fun aFaceClickedWithCtrlBesideAPickedVolumeIsWhatMirrorReflectsIn() {
        val right = face { abs(it.minX - 10.0) < 1e-9 && abs(it.maxX - 10.0) < 1e-9 }
        session.view.select(Selection.Feature(FeatureId("F1")))
        session.view.select(right, adding = true)
        assertEquals(Selection.Rows(listOf(Selection.Feature(FeatureId("F1")), Selection.Faces(listOf(right)))), session.view.selection)
        assertEquals("1 volume, 1 face", describe(session, session.view.selection))
        assertTrue(workspace.runsOnPicks(Commands.PATTERN), "a flat face square to X gives a pattern its direction too")
        val undoable = session.historyLength
        assertTrue(workspace.runCommand(Commands.MIRROR))
        val mirror = session.part.features.last()
        assertIs<PlaneReference.Face>((mirror.definition as MirrorFeature).plane)
        assertNull(session.view.pickingFace, "nothing waits for a click")
        assertEquals(undoable + 1, session.historyLength, "made as one step")
        assertEquals(emptyList(), session.evaluation.problems)
        assertNear(10.0, bounds(mirror.id.value).minX, "reflected in the block's face at x = 10 mm")
    }

    /** The face clicked with Ctrl again is let go, and the volume stays picked alone. */
    @Test
    fun aFaceClickedWithCtrlAgainBesideAVolumeLeavesTheVolume() {
        val top = face { abs(it.minZ - 10.0) < 1e-9 && abs(it.maxZ - 10.0) < 1e-9 }
        session.view.select(Selection.Body(BodyId("F1")))
        session.view.select(top, adding = true)
        session.view.select(top, adding = true)
        assertEquals(Selection.Body(BodyId("F1")), session.view.selection)
    }

    /** A straight edge clicked with Ctrl beside the volume before Pattern: repeated along it, only its count left to type. */
    @Test
    fun anEdgeClickedWithCtrlBesideAPickedVolumeIsWhatPatternRepeatsAlong() {
        val body = session.evaluation.solids.getValue(BodyId("F1"))
        val upright = body.faces.flatMap { it.edges }.first { edge ->
            (edge.endVertex.position - edge.startVertex.position).let { abs(it.x) + abs(it.y) == 0.0 }
        }
        val faces = body.faces.filter { upright in it.edges }.map { it.name }.toSet()
        session.view.select(Selection.Body(BodyId("F1")))
        session.view.select(Pick.OnEdge(dittocad.viewport.EdgeKey("F1", upright, faces)), adding = true)
        assertFalse(workspace.runsOnPicks(Commands.MIRROR), "an edge is no plane to mirror in")
        assertTrue(workspace.runCommand(Commands.PATTERN))
        val pattern = session.part.features.last().id
        val placement = (session.part.feature(pattern).definition as PatternFeature).placement as Placement.Along
        assertIs<RotationAxis.Edge>(placement.along, "along the edge")
        assertNull(session.view.pickingFace, "nothing waits for a click")
        assertEquals(SizeField.COUNT, session.view.opening?.field, "its count open to type")
        assertNear(30.0, abs(bounds("${pattern.value}/3").minZ), "the third 30 mm up or down the upright edge")
    }

    /** A pattern waiting for its direction takes a straight edge clicked: along it. */
    @Test
    fun aPatternTakesAStraightEdgeClickedNext() {
        session.view.select(Selection.Body(BodyId("F1")))
        assertTrue(workspace.runCommand(Commands.PATTERN))
        val pattern = session.part.features.last().id
        val body = session.evaluation.solids.getValue(BodyId("F1"))
        val upright = body.faces.flatMap { it.edges }.first { edge ->
            (edge.endVertex.position - edge.startVertex.position).let { abs(it.x) + abs(it.y) == 0.0 }
        }
        val faces = body.faces.filter { upright in it.edges }.map { it.name }.toSet()
        session.edgePicked(pattern, dittocad.viewport.EdgeKey("F1", upright, faces))
        val placement = (session.part.feature(pattern).definition as PatternFeature).placement as Placement.Along
        assertIs<RotationAxis.Edge>(placement.along, "along the edge")
        assertEquals("15 mm", placement.spacing)
        assertEquals(emptyList(), session.evaluation.problems)
        assertNear(30.0, abs(bounds("${pattern.value}/3").minZ), "the third 30 mm up or down the upright edge")
    }

    /** A second direction's rows start apart, so a count is enough. */
    @Test
    fun rowsOfAPatternStartApartAsItsCopiesDo() {
        session.view.select(Selection.Body(BodyId("F1")))
        assertTrue(workspace.runCommand(Commands.PATTERN))
        val pattern = session.part.features.last()
        val rows = session.rowsAcross(pattern.definition as PatternFeature)
        assertEquals(Across(Axis.Y, "15 mm", "2"), rows, "across Y, half as far again apart as the block is deep")
        session.update(pattern.id) { it.copy(definition = (it.definition as PatternFeature).copy(across = rows.copy(count = "3"))) }
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(9, session.evaluation.bodies.keys.count { it.value == "F1" || it.value.startsWith("${pattern.id.value}/") }, "3 by 3")
    }
}
