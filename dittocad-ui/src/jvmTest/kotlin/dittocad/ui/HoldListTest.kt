package dittocad.ui

import androidx.compose.ui.geometry.Offset
import com.isycat.compose.ditto.DarkColors
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.DatumGeometry
import dittocad.viewport.Camera
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.Picking
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The list under a held press: vertices and edges hidden behind the model are in it too,
 * and after everything under the press, the volume, the element that made it and, looking at the document whole, the part.
 */
class HoldListTest {
    private val made = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm"))
    private val session = Session(made.first, "block")
    private val size = 800 to 600

    // Looking straight down on the block's top.
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2 - 1e-3)
    private val aim = Aim(session.scene, Picking(session.scene), camera, size, 8f)
    private val pickables = Pickables(session.view.shown)

    private fun pixelOf(point: Vec3, from: Camera = camera) = checkNotNull(from.project(point, size.first, size.second)).pixel.let {
        Offset(it.x.toFloat(), it.y.toFloat())
    }

    private fun Session.hold(point: Vec3, from: Camera = camera): Through? {
        val shown = view.shown
        val aimed = Aim(shown, Picking(shown), from, size, REACH)
        val datums = DatumIndex(shownDatums(this), DatumReach.of(this))
        listThrough(Picture({ aimed }, { true }, Pickables(shown), REACH to REACH, datums), pixelOf(point, from), DarkColors)
        return view.through
    }

    @Test
    fun theOriginListsAllThreePlanesButTheirExtensionsAreNotPickable() {
        val held = assertNotNull(session.hold(Vec3.ZERO, camera.turnedTo(StandardView.ISOMETRIC.direction)))
        assertEquals(OriginPlane.entries.map { it.words }.toSet(), held.listed.map { it.name }.toSet())
        val beyond = Vec3(aim.planesHalf * 2, 0.0, 0.0)
        assertTrue(session.hold(beyond)?.listed.isNullOrEmpty())
    }

    @Test
    fun distantConstructionPointsDoNotEnterTheHitTest() {
        val at = pixelOf(Vec3.ZERO)
        fun candidates(count: Int): Set<FeatureId> {
            val shown = (0 until count).associate { FeatureId("F$it") to DatumGeometry.Point(Vec3.X * (it * aim.planesHalf)) }
            return DatumIndex(shown, DatumReach.of(session)).near(aim, at, REACH).keys
        }
        assertEquals(setOf(FeatureId("F0")), candidates(10))
        assertEquals(candidates(10), candidates(1_000))
    }

    @Test
    fun aPlaneBehindTwoVolumesIsOfferedOnceAlongsideBothVolumes() {
        val above = ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "5 mm", origin = listOf("0 mm", "0 mm", "15 mm"))
        val (part, upper) = made.first.adding("upper", above)
        val stacked = Session(part, "stacked")
        val held = assertNotNull(stacked.hold(Vec3(10.0, 10.0, 0.0)))
        assertEquals(4, held.picks.filterIsInstance<Pick.OnFace>().size)
        assertEquals(listOf<Selection>(Selection.Feature(upper), Selection.Feature(made.second)), held.wholes)
        val plane = held.listed.single { it.name == OriginPlane.XY.words }
        plane.light(true)
        assertEquals(OriginPlane.XY, held.plane)
        plane.light(false)
        plane.take(false)
        val sketch = assertNotNull(sketchOf(stacked, stacked.view.sketch.feature))
        assertEquals(SketchPlane.XY, sketch.plane)
    }

    @Test
    fun aCornerListsConstructionBehindItButADraftTakesOnlyFaces() {
        val origin = listOf("0 mm", "0 mm", "0 mm")
        val (first, plane) = made.first.adding("plane", ConstructionFeature(Datum.Plane(SketchPlane.XY, origin)))
        val (second, axis) = first.adding("axis", ConstructionFeature(Datum.Line(Axis.X, origin, Direction.BOTH)))
        val (part, point) = second.adding("point", ConstructionFeature(Datum.Point(origin)))
        val placed = Session(part, "construction")
        val held = assertNotNull(placed.hold(Vec3.ZERO))
        assertEquals(setOf(plane, axis, point), held.picks.filterIsInstance<Pick.OnDatum>().map { it.feature }.toSet())
        assertTrue(held.picks.any { it is Pick.OnEdge })
        assertTrue(held.picks.any { it is Pick.OnVertex })
        placed.view.held.close()
        placed.view.select(Selection.Empty)
        assertTrue(Workspace(placed).runCommand(Commands.DRAFT))
        val filtered = assertNotNull(placed.hold(Vec3(1.0, 1.0, 0.0)))
        assertTrue(filtered.picks.isNotEmpty() && filtered.picks.all { it is Pick.OnFace })
        assertTrue(filtered.listed.isEmpty() && filtered.wholes.isEmpty())
    }

    @Test
    fun coincidentSketchesAndTheirRegionsAreAllOfferedBehindTheBlock() {
        val (start, centre) = SketchDefinition().addingPoint(10.0, 10.0)
        val disc = SketchFeature(start.addingCurve { SketchCurve.Circle(it, centre, 5.0) }.first)
        val (one, first) = made.first.adding("first", disc)
        val (two, second) = one.adding("second", disc)
        val drawn = Session(two, "discs")
        val held = assertNotNull(drawn.hold(Vec3(14.75, 10.0, 0.0)))
        assertTrue(held.picks.any { it is Pick.OnFace })
        val names = held.listed.map { it.name }
        assertTrue(names.containsAll(listOf("first", "second")), "$names")
        val regions = held.listed.mapNotNull { row ->
            row.light(true)
            drawn.view.regionHovered?.sketch.also { row.light(false) }
        }
        assertEquals(setOf(first, second), regions.toSet())
        drawn.view.select(Selection.Feature(first))
        val atCentre = assertNotNull(drawn.hold(Vec3(10.0, 10.0, 0.0)))
        val picked = Selection.SketchedPoints(first, listOf(centre))
        atCentre.listed.single { it.name == sketchedPointsInWords(drawn, picked) }.take(false)
        assertEquals(picked, drawn.view.selection)
    }

    @Test
    fun aVertexBehindTheModelIsListedThoughNotPickedByAClick() {
        val bottom = pickables.vertices.keys.first { it.vertex.position.z < 1e-6 }
        val at = pixelOf(bottom.vertex.position)
        assertTrue(bottom !in pickables.verticesNear(at, aim, { true }, REACH), "a click does not reach it through the top")
        assertTrue(bottom in pickables.verticesNear(at, aim, { true }, REACH, hidden = true), "the held list does")
        val hiddenEdges =
            pickables.edgesNear(at, aim, { true }, REACH, hidden = true) - pickables.edgesNear(at, aim, { true }, REACH).toSet()
        assertTrue(hiddenEdges.isNotEmpty(), "and the edges behind, which a click does not")
    }

    @Test
    fun theListEndsWithTheVolumeOnceDrawnAsItsRow() {
        val body = session.view.shown.bodies.single()
        val face = FaceKey(body.id, body.body.faces.first())
        val wholes = session.wholesOf(listOf(Pick.OnFace(face)))
        // The volume once, as its row in the elements panel: never a volume and an element of one name (regression case 698).
        assertEquals(listOf<Selection>(Selection.Feature(made.second)), wholes)
        val look = session.wholeLook(wholes.single())
        val feature = session.part.feature(made.second)
        assertEquals(WholeLook(feature.name, iconOf(feature), kindOf(feature)), look, "drawn as its row is (regression case 699)")
        assertTrue(session.wholesOf(emptyList()).isEmpty(), "nothing under the press, nothing it is in")
    }

    /**
     * Looking at a document of two parts whole, where a click on a face picks its part: a face chosen from the list is
     * that face alone, Shift adds or takes out another, and an edge or a vertex chosen is itself.
     */
    @Test
    fun aFaceChosenFromTheListIsThatFaceNotItsPart() {
        val document = Document().updatingPart(PartId("P1")) {
            it.adding("base", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "5 mm")).first
        }.addingPart("Block").let { (two, block) ->
            two.updatingPart(block) {
                it.adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
            }
        }
        val whole = Session(document, "two parts").also { it.view.enterPart(null) }
        val body = whole.view.shown.bodies.last()
        val (top, side) = body.body.faces.take(2).map { FaceKey(body.id, it) }
        whole.view.select(Pick.OnFace(top))
        assertTrue(whole.view.selection is Selection.Part, "a click picks the part whole: ${whole.view.selection}")
        whole.pickThrough(Pick.OnFace(top), adding = false)
        assertEquals(Selection.Faces(listOf(top)), whole.view.selection, "chosen from the list, the face alone")
        whole.pickThrough(Pick.OnFace(side), adding = true)
        assertEquals(setOf(top, side), whole.view.selection.picks.faces.toSet(), "Shift adds another face")
        whole.pickThrough(Pick.OnFace(top), adding = true)
        assertEquals(Selection.Faces(listOf(side)), whole.view.selection, "and takes one out")
        val edge = body.body.faces.first().edges.first().let { e ->
            EdgeKey(body.id, e, body.body.faces.filter { e in it.edges }.map { it.name }.toSet())
        }
        whole.pickThrough(Pick.OnEdge(edge), adding = false)
        assertEquals(Selection.Edges(listOf(edge)), whole.view.selection, "an edge chosen is itself")
    }

    private companion object {
        const val REACH = 8f
    }
}
