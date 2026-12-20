package dittocad.ui

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PartId
import dittocad.model.document.PartLink
import dittocad.model.document.PatternWay
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.addingAssembly
import dittocad.model.evaluation.dissolvingPattern
import dittocad.model.evaluation.movingPart
import dittocad.model.evaluation.settingPatternWay
import dittocad.viewport.EdgeKey
import dittocad.viewport.Ray
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pattern parts on a part picked whole: linked copies in a row beside it, one undo, and a copy is not dragged on its own. */
class PartPatternUiTest {
    private val p2 = PartId("P2")

    /** A base block, and a 10 x 10 x 10 block as part two, which is patterned. */
    private val session = Session(
        Document().updatingPart(PartId("P1")) {
            it.adding("base", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "5 mm")).first
        }.addingPart("Block").let { (document, block) ->
            document.updatingPart(block) {
                it.adding(
                    "block",
                    ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("0 mm", "0 mm", "20 mm")),
                ).first
            }
        },
        "patterned",
    ).also { it.view.enterPart(null) }

    @Test
    fun aPartPickedWholeIsPatternedInARowOfLinkedCopiesAsOneUndo() {
        session.view.select(Selection.Part(p2))
        assertTrue(Workspace(session).runCommand(PATTERN_PARTS))
        val pattern = session.document.patterns.single()
        assertEquals(listOf(p2), pattern.sources)
        val copies = pattern.copies.map { it.part }
        assertEquals(2, copies.size)
        copies.forEach { assertEquals(PartLink(p2), session.document.part(it).link) }
        val spacing = (pattern.way as PatternWay.Row).spacing
        assertEquals("15 mm", spacing, "half as far again as the block is wide")
        assertEquals(Vec3(15.0, 0.0, 0.0), Joining.placementOf(session.document, copies[0]).point(Vec3.ZERO))
        assertTrue(session.patternOf(copies[0]) == pattern && session.patternOf(p2) == pattern, "found from a copy and the source")
        session.undo()
        assertTrue(session.document.patterns.isEmpty() && session.document.parts.size == 2, "one undo takes it all away")
    }

    @Test
    fun aCopyIsNotDraggedAndThePatternIsNotPatternedAgain() {
        session.view.select(Selection.Part(p2))
        assertTrue(Workspace(session).runCommand(PATTERN_PARTS))
        val copy = session.document.patterns.single().copies.first().part
        session.view.select(Selection.Part(copy))
        assertTrue(!Workspace(session).available(PATTERN_PARTS), "a copy is not a source")
        val face = session.view.shown.faces.first { session.view.drawing.partOf(it.body) == copy }
        assertNull(session.partDragAt(Pick.OnFace(face), Ray(faceMiddle(face) + Vec3(0.0, 0.0, 100.0), -Vec3.Z), Vec3.Z))
    }

    @Test
    fun theCountSetAddsCopiesThatAreDrawn() {
        session.view.select(Selection.Part(p2))
        assertTrue(Workspace(session).runCommand(PATTERN_PARTS))
        val way = session.document.patterns.single().way as PatternWay.Row
        session.changeDocument(session.document.settingPatternWay("Pattern", way.copy(count = 4)))
        val drawn = session.view.shown.faces.map { session.view.drawing.partOf(it.body) }.toSet()
        assertEquals(5, drawn.size, "the base, the block and three copies drawn: $drawn")
    }

    @Test
    fun anAssemblyPickedWholeIsPatternedAndItsCopiesPartsAreDrawn() {
        val (withSub, sub) = session.document.addingAssembly("Sub")
        session.changeDocument(withSub.movingPart(p2, sub))
        session.view.select(Selection.Assembly(sub))
        assertTrue(Workspace(session).runCommand(PATTERN_PARTS))
        val copies = session.document.patterns.single().assemblyCopies
        assertEquals(2, copies.size)
        assertEquals(session.patternOfAssembly(sub), session.patternOfAssembly(copies.first().assembly))
        val drawn = session.view.shown.faces.map { session.view.drawing.partOf(it.body) }.toSet()
        assertEquals(4, drawn.size, "the base, the block and the block in each copy drawn: $drawn")
    }

    @Test
    fun aPartPickedWholeIsMirroredAndItsImageIsDrawnReflectedAndKeptAsTheBaseIsEdited() {
        session.view.select(Selection.Part(p2))
        assertTrue(Workspace(session).runCommand(MIRROR_PARTS))
        val pattern = session.document.patterns.single()
        val image = pattern.copies.single().part
        // The block, 0 to 10 along X, mirrored across x = 13: from 16 to 26.
        assertEquals(PatternWay.Mirror(listOf(1.0, 0.0, 0.0), "13 mm"), pattern.way)
        val placed = Joining.placementOf(session.document, image)
        val xs = session.resultOf(image).evaluation.solids.values.single().vertices.map { placed.point(it.position).x }
        assertEquals(16.0, xs.min(), 1e-6)
        assertEquals(26.0, xs.max(), 1e-6)
        assertTrue(session.resultOf(image).reflected)
        val made = session.partsEvaluated
        session.changeDocument(session.document.updatingPart(PartId("P1")) { it.copy(name = "Base plate") })
        session.resultOf(image)
        assertEquals(made, session.partsEvaluated, "an edit of another part makes the image again nowhere")
    }

    /** The base's top, a flat face at z = 5 facing up, as the model draws it. */
    private fun baseTop() = session.view.shown.faces.first { key ->
        session.view.drawing.partOf(key.body) == PartId("P1") && (key.face.surface as? Plane)?.let { plane ->
            val normal = if (key.face.forward) plane.frame.z else -plane.frame.z
            (normal - Vec3.Z).length < 1e-9 && abs(plane.frame.origin.z - 5.0) < 1e-9
        } == true
    }

    @Test
    fun mirrorPartsWaitsForAFlatFaceClickedAndMirrorsInItsPlane() {
        session.view.select(Selection.Part(p2))
        assertTrue(Workspace(session).runCommand(MIRROR_PARTS))
        val name = session.document.patterns.single().name
        assertEquals(name, session.view.pickingForParts, "waiting for the plane, as a mirror of volumes waits")
        session.partRepeatPicked(name, Pick.OnFace(baseTop()))
        assertEquals(PatternWay.Mirror(listOf(0.0, 0.0, 1.0), "5 mm"), session.document.patterns.single().way)
        // The block, 20 to 30 up, reflected in z = 5: from -20 to -10.
        val image = session.document.patterns.single().copies.single().part
        val placed = Joining.placementOf(session.document, image)
        val zs = session.resultOf(image).evaluation.solids.values.single().vertices.map { placed.point(it.position).z }
        assertEquals(-20.0, zs.min(), 1e-6)
        assertEquals(-10.0, zs.max(), 1e-6)
    }

    @Test
    fun aFaceOfAnotherPartClickedWithCtrlBeforePatternPartsOrMirrorPartsSetsItsWayAtOnce() {
        val block = session.view.shown.faces.first { session.view.drawing.partOf(it.body) == p2 }
        session.view.select(block)
        session.view.select(baseTop(), adding = true)
        // Two parts, picked by the faces Join takes (regression case 625: picking by faces keeps them parts).
        assertEquals(listOf(block, baseTop()), session.facesPickedToJoin()?.toList(), "the two faces, as Join takes them")
        assertTrue(Workspace(session).runCommand(PATTERN_PARTS))
        assertNull(session.view.pickingForParts, "its way already picked: no click awaited")
        val pattern = session.document.patterns.single()
        assertEquals(listOf(p2), pattern.sources, "the first face's part repeated")
        assertEquals(PatternWay.Row(listOf(0.0, 0.0, 1.0), "15 mm", 3), pattern.way)
        session.undo(2)
        assertTrue(session.document.patterns.isEmpty(), "the pattern and its way taken back")
        session.view.select(block)
        session.view.select(baseTop(), adding = true)
        assertTrue(Workspace(session).runCommand(MIRROR_PARTS))
        assertNull(session.view.pickingForParts)
        assertEquals(PatternWay.Mirror(listOf(0.0, 0.0, 1.0), "5 mm"), session.document.patterns.single().way)
    }

    @Test
    fun aStraightEdgeOfAnotherPartClickedWithCtrlBeforePatternPartsSetsItsRowAndAMirrorStillWaits() {
        val block = session.view.shown.faces.first { session.view.drawing.partOf(it.body) == p2 }
        val top = baseTop()
        val alongY = top.face.loops.flatMap { it.coedges }.map { it.edge }.first { edge ->
            (edge.curve as? Line)?.direction?.let { abs(abs(it.y) - 1.0) < 1e-9 } == true
        }
        val edge = EdgeKey(top.body, alongY, emptySet())
        session.view.select(Pick.OnFace(block))
        session.view.select(Pick.OnEdge(edge), adding = true)
        assertEquals(Selection.Mixed(listOf(block), listOf(edge), emptyList()), session.view.selection, "the part's face and the edge")
        assertTrue(Workspace(session).runCommand(PATTERN_PARTS))
        assertNull(session.view.pickingForParts, "its way already picked: no click awaited")
        val way = session.document.patterns.single().way as PatternWay.Row
        assertEquals(1.0, abs(way.direction[1]), 1e-9, "along the edge")
        assertEquals("15 mm", way.spacing)
        session.undo(2)
        session.view.select(Pick.OnFace(block))
        session.view.select(Pick.OnEdge(edge), adding = true)
        assertTrue(Workspace(session).runCommand(MIRROR_PARTS))
        assertEquals(session.document.patterns.single().name, session.view.pickingForParts, "an edge gives no plane: a click awaited")
    }

    @Test
    fun patternPartsWaitsForAClickAndAFlatFaceSetsItToRepeatSquareToIt() {
        session.view.select(Selection.Part(p2))
        assertTrue(Workspace(session).runCommand(PATTERN_PARTS))
        val name = checkNotNull(session.view.pickingForParts)
        session.partRepeatPicked(name, Pick.OnFace(baseTop()))
        assertEquals(PatternWay.Row(listOf(0.0, 0.0, 1.0), "15 mm", 3), session.document.patterns.single().way)
    }

    @Test
    fun anAssemblyIsMirroredAndAMirrorImageUnlinksToAPartMadeReflected() {
        val (withSub, sub) = session.document.addingAssembly("Sub")
        session.changeDocument(withSub.movingPart(p2, sub))
        session.view.select(Selection.Assembly(sub))
        assertTrue(Workspace(session).runCommand(MIRROR_PARTS))
        val name = checkNotNull(session.view.pickingForParts)
        session.partRepeatPicked(name, Pick.OnFace(baseTop()))
        val copy = session.document.patterns.single().assemblyCopies.single().assembly
        val image = session.document.parts.single { it.assembly == copy }.id
        val zsOf = { part: PartId ->
            val placed = Joining.placementOf(session.document, part)
            session.resultOf(part).evaluation.solids.values.single().vertices.map { placed.point(it.position).z }
        }
        assertEquals(-20.0, zsOf(image).min(), 1e-6, "the block, 20 to 30 up, reflected in z = 5")
        session.changeDocument(session.document.dissolvingPattern(name))
        session.view.select(Selection.Assembly(copy))
        assertTrue(Workspace(session).runCommand(Commands.MAKE_INDEPENDENT))
        assertTrue(session.document.part(image).reflected, "its part a mirror image of its own")
        assertEquals(-20.0, zsOf(image).min(), 1e-6, "standing where it stood")
        assertEquals(-10.0, zsOf(image).max(), 1e-6)
    }

    @Test
    fun aPartsConstructionPlaneAndLineShowWhileAPatternOfPartsWaitsAndAreTakenWhenClicked() {
        // The base, moved 100 along Y, holds a construction plane 8 above its origin and a line up its Z axis.
        val base = PartId("P1")
        session.changeDocument(
            session.document.updatingPart(base) {
                it.adding("plane", ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "8 mm")))).first
                    .adding("line", ConstructionFeature(Datum.Line(Axis.Z, listOf("0 mm", "0 mm", "0 mm")))).first
            }.copy(places = listOf(Joining.placeOf(base, Transform.translation(Vec3(0.0, 100.0, 0.0))))),
        )
        session.view.select(Selection.Part(p2))
        assertTrue(Workspace(session).runCommand(MIRROR_PARTS))
        val name = checkNotNull(session.view.pickingForParts)
        val shown = shownDatums(session)
        assertEquals(2, shown.size, "the base's plane and line, shown where the base stands: $shown")
        val (planeKey, plane) = shown.entries.single { it.value is DatumGeometry.Plane }
        session.partRepeatPicked(name, Pick.OnDatum(planeKey))
        assertEquals(PatternWay.Mirror(listOf(0.0, 0.0, 1.0), "8 mm"), session.document.patterns.single().way, "$plane")
        assertTrue(shownDatums(session).isEmpty(), "none shown once nothing waits")
        // A pattern takes the line, where the base stands, to repeat round.
        session.view.select(Selection.Part(p2))
        assertTrue(Workspace(session).runCommand(PATTERN_PARTS))
        val pattern = checkNotNull(session.view.pickingForParts)
        val lineKey = shownDatums(session).entries.single { it.value is DatumGeometry.Line }.key
        session.partRepeatPicked(pattern, Pick.OnDatum(lineKey))
        val round = session.document.patterns.single { it.name == pattern }.way as PatternWay.Round
        assertEquals(listOf(0.0, 100.0, 0.0), round.origin)
        assertEquals("120 deg", round.angle)
    }
}
