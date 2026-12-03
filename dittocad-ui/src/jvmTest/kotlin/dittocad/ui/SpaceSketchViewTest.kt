package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.document.sketchLinksOf
import dittocad.model.document.sketchPoint
import dittocad.model.document.sketchWay
import dittocad.viewport.Annotation
import dittocad.viewport.Camera
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A sketch drawn in 3D about the model, on the one list (decisions 3 and 4): lines from point to point, a point off the
 * plane free, each point on the model linked to where it was clicked by an ordinary link.
 */
class SpaceSketchViewTest {
    private val part =
        Session(Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "10 mm"), "10 mm")).first, "bracket")
    private val workspace = Workspace(part)

    // Looking down at the block from above and to the side.
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 3, PI / 4)
    private val size = 800 to 600

    private fun pixel(at: Vec3): Offset = camera.project(at, size.first, size.second)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }

    private val top get() = part.evaluation.solids.getValue(BodyId("F1")).faces.first { it.name == FaceName("F1.top") }

    private fun drawn(sketch: FeatureId): SketchDefinition = checkNotNull(sketchOf(part, sketch))

    private fun at(sketch: FeatureId) = pointsInModel(part.evaluation.sketches[sketch])

    /** Sketch [sketch] with a line from (3, 2, 10) on the top up to (3, 2, 30), and, with [across], one from there to (13, 2, 10). */
    private fun upFromTheTop(sketch: FeatureId, across: Boolean = false): List<SketchCurve.Line> {
        part.editSketch(sketch) { drawn ->
            val (withFoot, foot) = drawn.addingPoint(3.0, 2.0, 10.0)
            val (withTop, top) = withFoot.addingPoint(3.0, 2.0, 30.0)
            val (up, _) = withTop.addingCurve { SketchCurve.Line(it, foot, top) }
            if (!across) return@editSketch up
            val (withEnd, end) = up.addingPoint(13.0, 2.0, 10.0)
            withEnd.addingCurve { SketchCurve.Line(it, foot, end) }.first
        }
        return drawn(sketch).curves.filterIsInstance<SketchCurve.Line>()
    }

    @Test
    fun aLineInSpaceIsNamedAndMeasuredByItsLengthThereAndShowsItBesideItself() {
        val sketch = part.sketchIn3D()
        val line = upFromTheTop(sketch).single()
        val solved = part.evaluation.sketches.getValue(sketch)
        assertEquals("Line 20 mm", SketchNames(drawn(sketch), solved).curve(line.id))
        val spans = sketchSizesShown(drawn(sketch), solved, emptyMap()).map { it.shown.annotation }.filterIsInstance<Annotation.Span>()
        val span = spans.single()
        assertTrue(
            span.from.distanceTo(Vec3(3.0, 2.0, 10.0)) < 1e-6 && span.to.distanceTo(Vec3(3.0, 2.0, 30.0)) < 1e-6,
            "between its ends: $span",
        )
    }

    @Test
    fun anAngleBetweenLinesInSpaceIsDrawnWhereTheyMeetThere() {
        val sketch = part.sketchIn3D()
        val (up, across) = upFromTheTop(sketch, across = true)
        part.editSketch(sketch) { it.constrained(SketchConstraint.Angle(up.id, across.id, "90 deg")) }
        val solved = part.evaluation.sketches.getValue(sketch)
        val angle = sketchSizesShown(drawn(sketch), solved, emptyMap()).map {
            it.shown.annotation
        }.filterIsInstance<Annotation.Angle>().single()
        assertTrue(angle.vertex.distanceTo(Vec3(3.0, 2.0, 10.0)) < 1e-6, "from where they meet, on the top: ${angle.vertex}")
        val arms = listOf(angle.from.normalized(), angle.to.normalized())
        assertTrue(
            arms.any {
                it.distanceTo(Vec3(0.0, 0.0, 1.0)) < 1e-6
            } && arms.any { it.distanceTo(Vec3(1.0, 0.0, 0.0)) < 1e-6 },
            "along each line: $arms",
        )
    }

    @Test
    fun anAngleBetweenLinesInSpaceIsPutWhereItsSizeIsDragged() {
        val sketch = part.sketchIn3D()
        val (up, across) = upFromTheTop(sketch, across = true)
        part.editSketch(sketch) { it.constrained(SketchConstraint.Angle(up.id, across.id, "90 deg")) }
        val angle = drawn(sketch).constraints.single { it is SketchConstraint.Angle }
        // Put off from where the lines meet, (3, 2, 10), as seen square onto the sketch's plane.
        val middle = sizeMiddle(angle, drawn(sketch), part.evaluation.sketches.getValue(sketch))
        assertTrue(middle != null && middle.distanceTo(Vec2(3.0, 2.0)) < 1e-6, "its size has a place to be dragged from: $middle")
        fun shown() = sketchSizesShown(drawn(sketch), part.evaluation.sketches.getValue(sketch), emptyMap())
            .single { it.shown.annotation is Annotation.Angle }
        val place = checkNotNull(shown().place) { "its size can be dragged" }
        part.editSketch(sketch) { place(it, Vec2(8.0, 6.0)) }
        val label = (shown().shown.annotation as Annotation.Angle).label
        assertTrue(
            label != null && label.distanceTo(Vec3(8.0, 6.0, 10.0)) < 1e-6,
            "its text where it was dragged, by where they meet: $label",
        )
    }

    @Test
    fun aLineFromTheTopFaceUpZIsLinkedThereAndAlongZ() {
        val sketch = part.sketchIn3D()
        assertEquals(SketchTool.LINE, part.view.sketch.tool)
        val onTop = Vec3(3.0, 2.0, 10.0)
        var model: ModelHit? = ModelHit.OnFace(onTop, FaceKey("F1", top))
        val pointer = { SketchPointer(part, sketch, camera, size, reach = 8f) { model } }
        pointer().click(pixel(onTop), adding = false)
        model = null
        pointer().click(pixel(Vec3(3.0, 2.0, 30.0)), adding = false)
        val drawn = drawn(sketch)
        assertEquals(2, drawn.points.size)
        assertTrue(drawn.points.all { it.free }, "both off the sketch's plane: ${drawn.points}")
        val line = assertIs<SketchCurve.Line>(drawn.curves.single(), "the two clicks joined")
        val links = part.document.sketchLinksOf(part.active, sketch)
        val foot = links.firstNotNullOf { link -> link.handle.sketchPoint?.takeIf { link.to is Anchor.OnFace } }
        assertEquals(line.start, foot, "the foot linked to the spot on the top it was clicked at")
        val way = links.single { it.handle.sketchWay != null }
        assertEquals(line.id, way.handle.sketchWay)
        assertEquals(SketchPlane.XY, assertIs<Anchor.OnPlane>(way.to).plane, "along Z, the ground's normal")
        assertTrue(abs(at(sketch).getValue(foot).z - 10.0) < 1e-6, "on the top face")
        assertEquals(emptyList(), part.evaluation.problems, "every link holds")

        // Escape ends the line; the selection tool picks it.
        workspace.runKeys("Escape")
        assertNull(part.view.sketch.chainedFrom)
        part.view.sketch.use(SketchTool.SELECT)
        val (a, b) = at(sketch).let { it.getValue(line.start) to it.getValue(line.end) }
        pointer().click(pixel((a + b) * 0.5), adding = false)
        assertEquals(listOf<SketchItem>(SketchItem.Curve(line.id)), part.view.sketch.picked)
    }

    @Test
    fun aPointOnAnEdgeOfOtherThanTwoFacesIsFixedWhereItWasClicked() {
        // An edge no two faces of the body part names no place for a link: the point is fixed, and nothing fails.
        val sketch = part.sketchIn3D()
        val straight = top.loops.first().coedges.first().edge
        val (from, to) = straight.startVertex.position to straight.endVertex.position
        val bent = BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), listOf(from, (from + to) * 0.5 + Vec3(0.0, 0.0, 1.0), to))
        val edge = Edge(bent, 0.0, 1.0, straight.startVertex, straight.endVertex)
        val at = bent.point(0.5)
        SketchPointer(part, sketch, camera, size, reach = 8f) { ModelHit.OnEdge(at, EdgeKey("F1", edge, emptySet())) }
            .click(pixel(at), adding = false)
        assertIs<SketchConstraint.Fixed>(drawn(sketch).constraints.single())
        assertTrue(part.evaluation.problems.isEmpty(), "${part.evaluation.problems}")
    }

    @Test
    fun aTypedLengthHoldsTheDistanceAndAFreeLineTakesOnlyWhatMeansTheSameInSpace() {
        val sketch = part.sketchIn3D()
        var model: ModelHit? = ModelHit.OnFace(Vec3(3.0, 2.0, 10.0), FaceKey("F1", top))
        val pointer = { SketchPointer(part, sketch, camera, size, reach = 8f) { model } }
        pointer().click(pixel(Vec3(3.0, 2.0, 10.0)), adding = false)
        model = null
        // Out in space, its depth given by a length typed.
        pointer().hover(pixel(Vec3(14.0, 1.0, 25.0)))
        "20".forEach { assertTrue(part.typeSize(it)) }
        assertTrue(part.placeTyped())
        val line = assertIs<SketchCurve.Line>(drawn(sketch).curves.single())
        val held = assertIs<SketchConstraint.Distance>(drawn(sketch).constraints.single())
        assertEquals(setOf(line.start, line.end), setOf(held.a, held.b))
        assertTrue(abs(at(sketch).getValue(line.start).distanceTo(at(sketch).getValue(line.end)) - 20.0) < 1e-6)
        val solved = part.evaluation.sketches.getValue(sketch)
        val picked = listOf<SketchItem>(SketchItem.Curve(line.id))
        assertTrue(!ConstraintKind.HORIZONTAL.accepts(picked, drawn(sketch), solved), "level means on the plane")
        assertTrue(ConstraintKind.DIMENSION.accepts(picked, drawn(sketch), solved), "a length means the same in space")
        assertEquals("${solved.freedom.count} free", freedomText(solved))
    }

    @Test
    fun aPointLinkedToTheTopSlidesAlongItWhenDraggedItsLinkFollowingAndUndoneAsOne() {
        val sketch = part.sketchIn3D()
        val onTop = Vec3(3.0, 2.0, 10.0)
        var model: ModelHit? = ModelHit.OnFace(onTop, FaceKey("F1", top))
        val pointer = { SketchPointer(part, sketch, camera, size, reach = 8f) { model } }
        pointer().click(pixel(onTop), adding = false)
        val point = drawn(sketch).points.single().id
        val before = part.document.sketchLinksOf(part.active, sketch).single()
        workspace.runKeys("Escape")
        part.view.sketch.use(SketchTool.SELECT)
        assertTrue(pointer().grab(pixel(onTop)), "a point linked to a spot on a face can be dragged along the face")
        repeat(4) { step ->
            val to = Vec3(3.0 + 2.0 * (step + 1), 2.0 + (step + 1), 10.0)
            model = ModelHit.OnFace(to, FaceKey("F1", top))
            pointer().dragTo(pixel(to))
            val now = at(sketch).getValue(point)
            assertTrue(now.distanceTo(to) < 1e-3, "on the face under the pointer at each step: $now, not $to")
        }
        pointer().drop()
        val link = part.document.sketchLinksOf(part.active, sketch).single()
        val spot = assertIs<Anchor.OnFace>(link.to)
        assertEquals(assertIs<Anchor.OnFace>(before.to).face, spot.face, "still linked to the top")
        assertTrue(spot != before.to, "the link's spot followed the point")
        assertEquals(emptyList(), part.evaluation.problems)
        part.undo()
        assertEquals(before, part.document.sketchLinksOf(part.active, sketch).single(), "one undo puts the link back")
        assertTrue(at(sketch).getValue(point).distanceTo(onTop) < 1e-6, "and the point")
    }

    @Test
    fun aPointAtAnEdgesMiddleIsLinkedHalfWayAlongIt() {
        val sketch = part.sketchIn3D()
        val edge = top.edges.first { it.curve is dittocad.kernel.geometry.Line }
        val middle = edge.curve.point((edge.start + edge.end) / 2)
        val pointer = SketchPointer(part, sketch, camera, size, reach = 8f) { ModelHit.OnEdge(middle, EdgeKey("F1", edge, emptySet())) }
        pointer.hover(pixel(middle))
        assertEquals("Edge middle", part.view.sketch.spaceAim?.on?.words)
        pointer.click(pixel(middle), adding = false)
        val link = part.document.sketchLinksOf(part.active, sketch).single()
        assertEquals(0.5, assertIs<Anchor.OnEdge>(link.to).along, "half way, wherever the edge goes")
        assertTrue(at(sketch).getValue(drawn(sketch).points.single().id).distanceTo(middle) < 1e-6)
    }

    @Test
    fun aRoundEdgesCentreIsSnappedToOnceThePointerHasBeenOnIt() {
        val round = Session(Part().adding("disc", ExtrudeFeature(ProfileDefinition.Circle("10 mm"), "5 mm")).first, "disc")
        val sketch = round.sketchIn3D()
        // The top rim: the bottom one's centre is the sketch's own origin, a point of the sketch, which is snapped to first.
        val rim = round.evaluation.solids.values.single().edges.filter { it.curve is dittocad.kernel.geometry.Circle }
            .maxBy { (it.curve as dittocad.kernel.geometry.Circle).frame.origin.z }
        val centre = (rim.curve as dittocad.kernel.geometry.Circle).frame.origin
        val onRim = rim.curve.point(rim.start)
        var model: ModelHit? = ModelHit.OnEdge(onRim, EdgeKey(round.evaluation.solids.keys.single().value, rim, emptySet()))
        val pointer = { SketchPointer(round, sketch, camera, size, reach = 8f) { model } }
        pointer().hover(pixel(onRim))
        model = null
        pointer().hover(pixel(centre))
        assertEquals("Centre", round.view.sketch.spaceAim?.on?.words, "the rim's centre at $centre")
        pointer().click(pixel(centre), adding = false)
        assertIs<Anchor.Centre>(round.document.sketchLinksOf(round.active, sketch).single().to)
        assertTrue(
            pointsInModel(
                round.evaluation.sketches[sketch],
            ).getValue(checkNotNull(sketchOf(round, sketch)).points.single().id).distanceTo(centre) <
                1e-6,
        )
    }

    @Test
    fun aFreePointIsDraggedLiveAndUndoneAsOne() {
        val sketch = part.sketchIn3D()
        part.editSketch(sketch) { it.addingPoint(3.0, 2.0, 15.0).first }
        val point = drawn(sketch).points.single().id
        workspace.runKeys("Escape")
        part.view.sketch.use(SketchTool.SELECT)
        val pointer = SketchPointer(part, sketch, camera, size, reach = 8f) { null }
        assertTrue(pointer.grab(pixel(Vec3(3.0, 2.0, 15.0))), "the free point can move, so it is grabbed")
        repeat(4) { pointer.dragTo(pixel(Vec3(3.0 + 2.0 * (it + 1), 2.0, 15.0))) }
        val moved = at(sketch).getValue(point)
        // With no face under it, it moves on the plane through where it was pressed, square to the view: under the pointer.
        assertTrue((pixel(moved) - pixel(Vec3(11.0, 2.0, 15.0))).getDistance() < 1e-2, "followed the pointer: $moved")
        assertTrue(abs((moved - Vec3(3.0, 2.0, 15.0)) dot camera.facing) < 1e-6, "square to the view: $moved")
        pointer.drop()
        assertNull(part.view.sketch.spaceDragged)
        part.undo()
        val back = at(sketch).getValue(point)
        assertTrue(back.distanceTo(Vec3(3.0, 2.0, 15.0)) < 1e-6, "one undo puts it back: $back")
    }
}

/** A new sketch on the XY plane, open, drawing in 3D with the Line tool, as the sketch's 3D button leaves it. */
internal fun Session.sketchIn3D(): FeatureId {
    newSketch()
    view.sketch.toggleThreeD()
    return checkNotNull(view.sketch.feature)
}
