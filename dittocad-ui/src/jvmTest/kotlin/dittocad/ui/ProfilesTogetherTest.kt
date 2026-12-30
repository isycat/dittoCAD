package dittocad.ui

import dittocad.kernel.blend.Blends
import dittocad.kernel.geometry.Plane
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.PathReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveAxis
import dittocad.model.document.RevolveFeature
import dittocad.model.document.RotationAxis
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import dittocad.model.document.SweepFeature
import dittocad.viewport.EdgeKey
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Profiles picked together, however each was picked, offer every sweep that takes them: a
 * face of the model and a sketch, its regions, or several
 * faces, go in together as profiles; the tool asks for what is missing, a revolve's axis or a sweep's path, and an edge
 * picked with them is that. Each makes one of each profile in one edit, one undo.
 */
class ProfilesTogetherTest {
    private val square = SketchDefinition(
        SketchPlane.XZ,
        points = listOf(-2.0 to -12.0, 2.0 to -12.0, 2.0 to -8.0, -2.0 to -8.0).mapIndexed { i, (x, y) ->
            SketchPoint(SketchPointId("P${i + 1}"), x, y)
        },
        curves = (1..4).map { SketchCurve.Line(SketchCurveId("C${it + 4}"), SketchPointId("P$it"), SketchPointId("P${it % 4 + 1}")) },
        nextId = 9,
    )
    private val made = SampleModel.document().adding("profile", SketchFeature(square))
    private val session = Session(made.first, SampleModel.TITLE)
    private val workspace = Workspace(session)
    private val sketch: FeatureId = made.second
    private val top = session.scene.faces.first { it.body == "F1" && it.face.name == FaceName("F1.top") }
    private val edge by lazy {
        val body = session.evaluation.solids.getValue(BodyId("F1"))
        EdgeKey(
            "F1",
            Blends.edgesBetween(body, FaceName("F1.top"), FaceName("F1.side0")).first(),
            setOf(FaceName("F1.top"), FaceName("F1.side0")),
        )
    }

    /**
     * The side of the plate facing along y, the square's way, and an edge of the top running along y from its corner, at
     * the end of the plate the through hole leaves whole.
     */
    private val facingY by lazy {
        session.scene.faces.first { it.body == "F1" && abs((it.face.surface as? Plane)?.frame?.z?.y ?: 0.0) > ALONG }
    }
    private val alongY by lazy {
        val body = session.evaluation.solids.getValue(BodyId("F1"))
        val beside = body.faces.first { face ->
            face.name != FaceName("F1.top") && face.surface is Plane &&
                face.edges.any { it in topEdges(body) } &&
                abs((face.surface as Plane).frame.z.x) > ALONG && abs((face.surface as Plane).frame.origin.x) < 1.0
        }
        val run = topEdges(body).first { it in beside.edges }
        EdgeKey("F1", run, setOf(FaceName("F1.top"), beside.name))
    }

    private fun topEdges(body: dittocad.kernel.topology.Body) = body.faces.first { it.name == FaceName("F1.top") }.edges

    private fun offered() = workspace.commands.filter { it.forSelection && it.onPicks(workspace) }.map { it.id }

    /** The sketch picked in the elements panel, then the face clicked with Ctrl on the model. */
    private fun sketchAndFace() {
        session.view.select(Selection.Feature(sketch))
        session.view.select(Pick.OnFace(top), adding = true)
    }

    private fun madeOf(count: Int): List<FeatureDefinition> = session.part.features.takeLast(count).map { it.definition }

    @Test
    fun aFaceClickedWithCtrlBesideASketchIsKeptWithItAndEverySweepIsOffered() {
        sketchAndFace()
        assertEquals(Selection.Rows(listOf(Selection.Feature(sketch), Selection.Faces(listOf(top)))), session.view.selection)
        val offered = offered()
        listOf(SketchCommands.EXTRUDE, SketchCommands.REVOLVE, SketchCommands.SWEEP).forEach { assertTrue(it in offered, "$it: $offered") }
        // A face picked first, the sketch's row clicked with Ctrl, is the same pick.
        session.view.select(Selection.Faces(listOf(top)))
        session.view.select(toggledRow(session.view.selection, Selection.Feature(sketch), isProfile = session::isProfileRow))
        assertTrue(SketchCommands.SWEEP in offered())
    }

    @Test
    fun aRegionClickedWithCtrlKeepsTheFacePickedAndGoesInAsItsProfile() {
        sketchAndFace()
        val region = regionsOf(session.evaluation.sketches.getValue(sketch)).first().name
        session.pickRegion(Input.Region(sketch, region), adding = true)
        assertEquals(
            Selection.Rows(listOf(Selection.Faces(listOf(top)), Selection.Regions(sketch, listOf(region)))),
            session.view.selection,
        )
        assertTrue(workspace.runCommand(SketchCommands.EXTRUDE))
        assertEquals(ProfileDefinition.Sketched(sketch, listOf(region)), assertIs<ExtrudeFeature>(madeOf(2).first()).profile)
    }

    @Test
    fun extrudeMakesOneOfEachProfileInOneUndo() {
        sketchAndFace()
        val before = session.part.features.size
        assertTrue(workspace.runCommand(SketchCommands.EXTRUDE))
        assertEquals(before + 2, session.part.features.size)
        val (ofSketch, ofFace) = madeOf(2).map { assertIs<ExtrudeFeature>(it) }
        assertEquals(ProfileDefinition.Sketched(sketch), ofSketch.profile)
        assertIs<ProfileDefinition.Face>(ofFace.profile, "linked to the face")
        assertEquals(emptyList(), session.evaluation.problems)
        session.undo()
        assertEquals(before, session.part.features.size, "one undo takes both")
    }

    @Test
    fun sweepWaitsForOnePathThatEveryProfileTakes() {
        sketchAndFace()
        assertTrue(workspace.runCommand(SketchCommands.SWEEP))
        val waiting = assertNotNull(session.view.pickingCurves, "it asks for the path")
        val ids = session.part.features.takeLast(2).map { it.id }
        assertEquals(ids, listOf(waiting.feature) + waiting.also)
        val path = checkNotNull(edgeReferenceOf(edge))
        session.pickEdge(waiting.feature, path, adding = false)
        ids.forEach { assertEquals(PathReference.Edges(listOf(path)), assertIs<SweepFeature>(session.part.feature(it).definition).path) }
    }

    @Test
    fun anEdgePickedWithThemIsTheAxisEachRevolvesAboutAndThePathEachSweepsAlong() {
        sketchAndFace()
        session.view.select(Pick.OnEdge(edge), adding = true)
        val path = checkNotNull(edgeReferenceOf(edge))
        assertTrue(workspace.runCommand(SketchCommands.REVOLVE))
        madeOf(2).forEach { assertEquals(RevolveAxis.About(RotationAxis.Edge(path)), assertIs<RevolveFeature>(it).axis) }
        session.undo()
        // The square and the side facing its way, swept along the top's edge that runs out of both their planes.
        session.view.select(Selection.Feature(sketch))
        session.view.select(Pick.OnFace(facingY), adding = true)
        session.view.select(Pick.OnEdge(alongY), adding = true)
        val along = checkNotNull(edgeReferenceOf(alongY))
        assertTrue(workspace.runCommand(SketchCommands.SWEEP))
        madeOf(2).forEach { assertEquals(PathReference.Edges(listOf(along)), assertIs<SweepFeature>(it).path) }
        assertEquals(emptyList(), session.evaluation.problems)
    }

    private companion object {
        const val ALONG = 0.99
    }

    @Test
    fun twoFacesPickedRevolveEachAboutItsOwnEdge() {
        val side = session.scene.faces.first { it.body == "F1" && it.face.name.value.startsWith("F1.side0") }
        session.view.select(Selection.Faces(listOf(top, side)))
        assertTrue(SketchCommands.REVOLVE in offered(), offered().toString())
        assertTrue(workspace.runCommand(SketchCommands.REVOLVE))
        madeOf(2).forEach { assertIs<RevolveAxis.About>(assertIs<RevolveFeature>(it).axis) }
    }
}
