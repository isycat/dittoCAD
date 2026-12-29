package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec2
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.lifted
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * docs/ux-standards.md §9: a sketch started on a face asks at the heads-up place whether to use the face's outline, U
 * using it and N or Escape not; a sketch on a plane does not ask; and the region the outline bounds, a circle drawn in
 * it a hole, is picked as any other.
 */
class OutlineQuestionTest {
    private val plate = FeatureId("F1")
    private val part = Session(
        Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "10 mm")).first,
        "plate",
    )
    private val workspace = Workspace(part)
    private val onTop = FaceLink(BodyId(plate.value), "${plate.value}.top")

    private fun sketch() = checkNotNull(part.view.sketch.feature)

    private fun curves() = (part.part.feature(sketch()).definition as SketchFeature).sketch.curves

    @Test
    fun aSketchOnAFaceAsksAndEnterUsesTheOutline() {
        part.newSketch(faceLink = onTop)
        val question = assertNotNull(part.question(), "it asks")
        assertEquals(OUTLINE_QUESTION, question.tag)
        assertEquals(listOf(true, false), question.answers.map { it.escape })
        assertTrue(workspace.answerQuestion("Enter"))
        assertEquals(4, curves().size, "a curve on each edge")
        assertNull(part.question())
    }

    @Test
    fun escapeSaysNoAndAPlaneSketchDoesNotAsk() {
        part.newSketch(faceLink = onTop)
        assertTrue(workspace.answerQuestion("Escape"))
        assertEquals(0, curves().size)
        assertNull(part.question(), "answered, it asks no more")
        part.newSketch()
        assertNull(part.question(), "a sketch on a plane has no outline to use")
    }

    @Test
    fun theRegionTheOutlineBoundsIsPickedAsAnyOther() {
        part.newSketch(faceLink = onTop)
        workspace.answerQuestion("Enter")
        val solved = part.evaluation.sketches.getValue(sketch())
        val corners = solved.geometry.points.values
        val low = Vec2(corners.minOf { it.x }, corners.minOf { it.y })
        val high = Vec2(corners.maxOf { it.x }, corners.maxOf { it.y })
        val frame = solved.frame
        // Looking straight down on the top face, at the sketch's middle.
        val middle = (low + high) * 0.5
        val camera = Camera(lifted(frame, middle), 200.0, -PI / 2, PI / 2)
        val size = 800 to 600
        val pointer = SketchPointer(part, sketch(), camera, size, reach = 8f)
        fun pixel(at: Vec2): Offset = camera.project(lifted(frame, at), size.first, size.second)!!.pixel.let {
            Offset(it.x.toFloat(), it.y.toFloat())
        }
        part.view.sketch.use(SketchTool.CIRCLE)
        pointer.click(pixel(middle), adding = false)
        pointer.click(pixel(middle + Vec2(10.0, 0.0)), adding = false)
        part.view.sketch.use(SketchTool.SELECT)
        val ring = assertIs<SketchItem.Region>(pointer.itemAt(pixel(low + Vec2(3.0, 3.0))), "the ring the outline bounds")
        pointer.click(pixel(low + Vec2(3.0, 3.0)), adding = false)
        assertEquals(listOf<SketchItem>(ring), part.view.sketch.picked, "a click picks the ring")
    }
}
