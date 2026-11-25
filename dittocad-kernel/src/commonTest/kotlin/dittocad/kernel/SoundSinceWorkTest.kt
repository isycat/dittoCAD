package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Whether a try made something sound is settled by a face of it found wrong on its own, without the whole check: a
 * delete of a file's chamfer that closes the gap the wrong way round leaves a face bounding no area, and each such try
 * cost a whole check of the solid it made.
 */
class SoundSinceWorkTest {
    @Test
    fun aFaceWrongOnItsOwnSettlesItWithoutTheWholeCheck() {
        val whole = box(10.0, 10.0, 10.0)
        val first = whole.faces.first()
        val backwards = Face(first.surface, first.forward, first.loops.map(Loop::reversed), first.name)
        val made = Body(listOf(backwards) + whole.faces.drop(1))
        // The solid it was made from was checked when it was read, as a file's solid is.
        BodyCheck.findings(whole, Tolerance.DEFAULT)
        val before = CheckWork.solids
        assertFalse(BodyCheck.soundSince(made, listOf(whole), Tolerance.DEFAULT), "a face bounding no area is not sound")
        assertEquals(0L, CheckWork.solids - before, "the whole check was made")
        assertTrue(BodyCheck.newFindings(made, listOf(whole), Tolerance.DEFAULT).isNotEmpty(), "the whole check finds it too")
        assertTrue(BodyCheck.soundSince(box(10.0, 10.0, 10.0, name = "other"), listOf(whole), Tolerance.DEFAULT), "a box is sound")
    }
}
