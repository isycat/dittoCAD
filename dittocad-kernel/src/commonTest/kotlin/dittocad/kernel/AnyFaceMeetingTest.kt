package dittocad.kernel

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.BoxLevels
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.anyFaceMeeting
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AnyFaceMeetingTest {
    @Test
    fun aCutLeavesTheOldBoxesButOnlyTheNewFacesCanAnswer() {
        val removed = box(1.0, 1.0, 1.0)
        val far = box(1.0, 1.0, 1.0, Vec3.X * 5.0, "far")
        val stock = Body(removed.faces + far.faces)
        val query = removed.bounds
        assertTrue(stock.anyFaceMeeting(query, 0.0))
        val cut = carriedBody(stock, removed.faces.associateWith { emptyList<Face>() }, emptyList())
        assertFalse(cut.anyFaceMeeting(query, 0.0))
        assertTrue(cut.anyFaceMeeting(far.bounds, 0.0))
        val replacement = box(1.0, 1.0, 1.0, Vec3.Y * 0.5, "new")
        val made = carriedBody(cut, emptyMap(), replacement.faces)
        assertTrue(made.anyFaceMeeting(query, 0.0))
        assertFalse(made.anyFaceMeeting(query, 0.0) { it !in replacement.faces })
        listOf(Body.EMPTY, stock, cut, made).forEach { body ->
            listOf(query, far.bounds, stock.bounds).forEach { bounds ->
                val expected = body.facesMeeting(bounds, 0.0)
                assertEquals(expected.isNotEmpty(), body.anyFaceMeeting(bounds, 0.0))
                assertEquals(expected.any { it !in far.faces }, body.anyFaceMeeting(bounds, 0.0) { it !in far.faces })
            }
        }
    }

    @Test
    fun oneLiveBoxAnswersEvenWhenEveryBoxOverlaps() {
        val bounds = Aabb(Vec3.ZERO, Vec3(1.0, 1.0, 1.0))
        val beside = Aabb(Vec3(1.5, 0.0, 0.0), Vec3(2.5, 1.0, 1.0))
        listOf(10, 1000).forEach { count ->
            val levels = BoxLevels.of((0 until count).toList()) { bounds }
            var seen = 0
            assertFalse(levels.anyMeeting(beside, 0.0) { true.also { seen++ } })
            assertEquals(0, seen)
            assertTrue(levels.anyMeeting(beside, 0.5) { true.also { seen++ } })
            assertEquals(1, seen)
            assertEquals(count, levels.meeting(beside, 0.5) { true }.size)
        }
    }
}
