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

    // What is picked: the same until a test picks anew.
    private var picked: Any = Any()
    private val reach = FaceReach({ picked }) { work, done -> aside.addLast { done(work()) } }

    @Test
    fun aFacesReachIsWorkedOutAsideOnceAndReadWhenItComes() {
        val box = Solids.box(Vec3(40.0, 30.0, 20.0), "b", Frame.WORLD).orThrow()
        val top = box.faces.maxBy { it.bounds.center.z }.name
        assertNull(reach.of(box, top, 0.0, held = false), "unknown at first: nothing is worked out on the asking thread")
        assertEquals(1, aside.size, "asked for aside")
        assertNull(reach.of(box, top, 0.0, held = false))
        assertEquals(1, aside.size, "asked for once, however often the window draws the handle")
        aside.removeFirst()()
        val range = assertNotNull(reach.of(box, top, 0.0, held = false))
        assertEquals(-20.0, range.start, 0.01, "in as far as the volume is high: $range")
    }

    @Test
    fun aFaceOnlyPickedSetsNoTrialsGoingUntilItsReachIsWanted() {
        val box = Solids.box(Vec3(40.0, 30.0, 20.0), "b", Frame.WORLD).orThrow()
        val top = box.faces.maxBy { it.bounds.center.z }.name
        repeat(3) { assertNull(reach.of(box, top, 0.0, held = false, wanted = false)) }
        assertEquals(0, aside.size, "a pick alone works nothing out (report 552)")
        assertNull(reach.of(box, top, 0.0, held = false, wanted = true))
        assertEquals(1, aside.size, "the pointer on its handle asks for it")
        aside.removeFirst()()
        assertNotNull(reach.of(box, top, 0.0, held = false, wanted = false), "known, it is read whether wanted or not")
    }

    @Test
    fun aBodysReachIsKeptWhateverElseChanges() {
        val box = Solids.box(Vec3(40.0, 30.0, 20.0), "b", Frame.WORLD).orThrow()
        val top = box.faces.maxBy { it.bounds.center.z }.name
        reach.of(box, top, 0.0, held = false)
        aside.removeFirst()()
        // Another volume dragged makes the rest of the scene anew; this one is the same body, its reach the same.
        repeat(5) { assertNotNull(reach.of(box, top, 0.0, held = false)) }
        assertEquals(0, aside.size, "nothing worked out again")
    }

    @Test
    fun aDragKeepsTheReachItHadAtThePress() {
        val box = Solids.box(Vec3(40.0, 30.0, 20.0), "b", Frame.WORLD).orThrow()
        val taller = Solids.box(Vec3(40.0, 30.0, 25.0), "b", Frame.WORLD).orThrow()
        val top = box.faces.maxBy { it.bounds.center.z }.name
        reach.of(box, top, 0.0, held = false)
        aside.removeFirst()()
        val atPress = reach.of(box, top, 0.0, held = false)
        assertEquals(atPress, reach.of(taller, top, 5.0, held = true), "the drag's own steps change nothing it stops at")
    }

    @Test
    fun aNewPickDropsTheWorkForTheFacesOfTheOneBefore() {
        val box = Solids.box(Vec3(40.0, 30.0, 20.0), "b", Frame.WORLD).orThrow()
        val (top, bottom) = box.faces.maxBy { it.bounds.center.z }.name to box.faces.minBy { it.bounds.center.z }.name
        reach.of(box, top, 0.0, held = false)
        picked = Any()
        reach.of(box, bottom, 0.0, held = false)
        aside.removeFirst()()
        assertEquals(1, aside.size, "the top's trials dropped as the bottom was picked, not worked out again")
        aside.removeFirst()()
        assertNotNull(reach.of(box, bottom, 0.0, held = false))
        picked = Any()
        assertNull(reach.of(box, top, 0.0, held = false), "the top asked for again as it is picked again")
        aside.removeFirst()()
        assertNotNull(reach.of(box, top, 0.0, held = false))
    }

    @Test
    fun facesAskedForUnderOnePickAreAllWorkedOut() {
        val box = Solids.box(Vec3(40.0, 30.0, 20.0), "b", Frame.WORLD).orThrow()
        val (top, bottom) = box.faces.maxBy { it.bounds.center.z }.name to box.faces.minBy { it.bounds.center.z }.name
        repeat(3) {
            reach.of(box, top, 0.0, held = false)
            reach.of(box, bottom, 0.0, held = false)
        }
        assertEquals(2, aside.size, "each asked for once, however the window asks between them")
        repeat(2) { aside.removeFirst()() }
        assertNotNull(reach.of(box, top, 0.0, held = false))
        assertNotNull(reach.of(box, bottom, 0.0, held = false))
    }
}
