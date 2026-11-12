package dittocad.ui

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * A picked face's handle asks how far the face can move without working it out on the window's thread (owner report
 * 378: picking a face of the Wabeco file froze the app, the window's thread moving a B-spline face trial after trial).
 * The reach is worked out aside, once a face, and is there to read when it comes.
 */
class SelectingFaceFreezesNothingTest {
    // What was asked to be worked out aside, run only when the test says.
    private val aside = ArrayDeque<() -> Unit>()
    private val reach = FaceReach { work, done -> aside.addLast { done(work()) } }

    @Test
    fun aFacesReachIsWorkedOutAsideOnceAndReadWhenItComes() {
        val box = Solids.box(Vec3(40.0, 30.0, 20.0), "b", Frame.WORLD).orThrow()
        val top = box.faces.maxBy { it.bounds.center.z }.name
        assertNull(reach.of(listOf(box), false, box, top, 0.0), "unknown at first: nothing is worked out on the asking thread")
        assertEquals(1, aside.size, "asked for aside")
        assertNull(reach.of(listOf(box), false, box, top, 0.0))
        assertEquals(1, aside.size, "asked for once, however often the window draws the handle")
        aside.removeFirst()()
        val range = assertNotNull(reach.of(listOf(box), false, box, top, 0.0))
        assertEquals(-20.0, range.start, 0.01, "in as far as the volume is high: $range")
    }

    @Test
    fun aReachForBodiesSinceReplacedIsDropped() {
        val box = Solids.box(Vec3(40.0, 30.0, 20.0), "b", Frame.WORLD).orThrow()
        val other = Solids.box(Vec3(10.0, 10.0, 10.0), "c", Frame.WORLD).orThrow()
        val top = box.faces.maxBy { it.bounds.center.z }.name
        reach.of(listOf(box), false, box, top, 0.0)
        reach.of(listOf(other), false, other, other.faces.first().name, 0.0)
        aside.removeFirst()()
        assertNull(reach.of(listOf(other), false, box, top, 0.0), "the first box's reach came after it was replaced")
    }
}
