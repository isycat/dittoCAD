package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.SketchRegion
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A report of 2026-11-16, as a user works: profiles made with Use this face's profile can be picked. A sketch on a
 * face uses the face's outline; a circle and a rectangle drawn inside it are each a region under the pointer, picked by
 * a click and extruded alone, and the sketch swept whole still leaves them as holes.
 */
class OutlineRegionsTest {
    private val plate = FeatureId("F1")
    private val part = Session(
        Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "10 mm")).first,
        "plate",
    )
    private val workspace = Workspace(part)
    private val camera = Camera(Vec3(0.0, 0.0, 10.0), 200.0, -PI / 2, PI / 2)
    private val size = 800 to 600
    private val sketch: FeatureId by lazy { checkNotNull(part.view.sketch.feature) }

    private fun solved() = part.evaluation.sketches.getValue(sketch)

    private fun pointer() = SketchPointer(part, sketch, camera, size, reach = 3f)

    /** Where the sketch's ([x], [y]) is drawn. */
    private fun pixel(at: Vec2): Offset = solved().frame.toWorld(Vec3(at.x, at.y, 0.0)).let { world ->
        camera.project(world, size.first, size.second)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }
    }

    /** The middle of the face's outline, in the sketch. */
    private fun middle(): Vec2 = solved().geometry.points.values.let { points ->
        Vec2((points.minOf { it.x } + points.maxOf { it.x }) / 2, (points.minOf { it.y } + points.maxOf { it.y }) / 2)
    }

    /** The face's outline used, and inside it a circle of radius about 4 left of the middle and a rectangle right of it. */
    private fun drawn(): Vec2 {
        part.newSketch(faceLink = FaceLink(BodyId(plate.value), "${plate.value}.top"))
        assertTrue(workspace.answerQuestion("Enter"), "a sketch started on a face asks to use its outline, and Enter says so")
        val middle = middle()
        workspace.runKeys("C")
        pointer().click(pixel(middle + Vec2(-8.3, 1.7)), adding = false)
        pointer().click(pixel(middle + Vec2(-4.2, 1.7)), adding = false)
        workspace.runKeys("R")
        pointer().click(pixel(middle + Vec2(3.3, -4.1)), adding = false)
        pointer().click(pixel(middle + Vec2(11.7, 3.9)), adding = false)
        workspace.runKeys("Escape")
        if (part.view.sketch.feature != sketch) part.openSketch(sketch)
        return middle
    }

    private fun areaOf(region: SketchRegion) = measuresOf(listOf(region)).area

    private fun volumeOf(feature: FeatureId) = MassProperties.of(
        part.evaluation.solids.values.first { it.faces.any { face -> face.name.value.startsWith(feature.value) } },
    ).volume

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-3 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    @Test
    fun loopsDrawnInsideAFacesOutlineAreRegionsUnderThePointer() {
        val middle = drawn()
        val regions = regionsOf(solved())
        assertEquals(3, regions.size, "the face round the two loops, the disc and the rectangle: ${regions.map { it.name }}")
        val face = regions.single { it.filled }
        assertEquals(2, face.profile.holes.size)
        val disc = regions.single { it.profile.outer is ProfileLoop.Round }
        val inner = regions.single { it !== face && it !== disc }
        assertEquals(SketchItem.Region(disc.name), pointer().itemAt(pixel(middle + Vec2(-8.3, 3.7))))
        assertEquals(SketchItem.Region(inner.name), pointer().itemAt(pixel(middle + Vec2(7.0, 0.5))))
        assertEquals(SketchItem.Region(face.name), pointer().itemAt(pixel(middle + Vec2(0.0, -9.0))))
        assertNear(40.0 * 30.0, regions.sumOf(::areaOf), "the regions cover the face once")
    }

    @Test
    fun aLoopInsideTheOutlineIsPickedByAClickAndExtrudedAlone() {
        val middle = drawn()
        val disc = regionsOf(solved()).single { it.profile.outer is ProfileLoop.Round }
        pointer().click(pixel(middle + Vec2(-8.3, 3.7)), adding = false)
        assertEquals(listOf<SketchItem>(SketchItem.Region(disc.name)), part.view.sketch.picked)
        part.sweepSketch(sketch, Sweep.EXTRUDE)
        part.typeDepth()
        val raised = part.part.features.last()
        assertEquals(listOf(disc.name), ((raised.definition as ExtrudeFeature).profile as ProfileDefinition.Sketched).regions)
        assertEquals(emptyList(), part.evaluation.problems)
        assertNear(areaOf(disc) * 10.0, volumeOf(raised.id), "the disc alone, 10 mm deep")
        assertEquals(listOf(disc.name), part.regionsIn((raised.definition as ExtrudeFeature).profile as ProfileDefinition.Sketched))
    }

    @Test
    fun theSketchSweptWholeStillLeavesTheLoopsAsHoles() {
        drawn()
        val face = regionsOf(solved()).single { it.filled }
        part.sweepSketch(sketch, Sweep.EXTRUDE)
        part.typeDepth()
        val raised = part.part.features.last()
        val profile = (raised.definition as ExtrudeFeature).profile as ProfileDefinition.Sketched
        assertEquals(null, profile.regions, "nothing picked: the sketch as a whole")
        assertEquals(emptyList(), part.evaluation.problems)
        assertNear(areaOf(face) * 10.0, volumeOf(raised.id), "the face's outline less the two loops")
        assertEquals(listOf(face.name), part.regionsIn(profile), "its regions, as its context lists and lights them")
        assertEquals(null, part.regionGroupsOf(raised.id), "one volume: nothing to split apart")
    }
}
