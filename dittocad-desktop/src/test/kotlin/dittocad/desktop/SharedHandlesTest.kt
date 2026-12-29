package dittocad.desktop

import toolkit.pictures.SharedPictures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A shared picture's handles are exported once, and each one made is closed once, after the view that imported it. */
class SharedHandlesTest {
    /** Handles as Windows keeps them: one kept open is not closed. */
    private class Handles : HandleCalls {
        val open = mutableSetOf<Long>()
        private val kept = mutableSetOf<Long>()
        private var last = 0L

        private val names = mutableMapOf<Long, Long>()

        fun make(names: Long? = null): Long = (++last).also {
            open += it
            this.names[it] = names ?: it
        }

        override fun copy(handle: Long): Long {
            assertTrue(handle in open, "a closed handle is copied")
            return make(handle)
        }

        override fun keepOpen(handle: Long, kept: Boolean) {
            assertTrue(handle in open, "a closed handle is changed")
            if (kept) this.kept += handle else this.kept -= handle
        }

        override fun same(one: Long, other: Long) = one in open && other in open && names[one] == names[other]

        override fun close(handle: Long) {
            if (handle in kept) return
            assertTrue(open.remove(handle), "a handle is closed twice")
        }
    }

    private val windows = Handles()
    private var exports = 0
    private val export = {
        exports++
        LongArray(3) { windows.make() }
    }

    private fun SharedPictures.Handles.all() = listOf(memory, ready, done)

    @Test
    fun eachViewImportsCopiesOfTheHandlesExportedOnce() {
        val shared = SharedHandles(windows, HandleClosing.WHEN_DONE)
        val picture = shared.OfPicture(export)
        shared.next()
        val first = picture.take().all()
        // The host's view closes each as soon as it is imported; the driver still reads it.
        first.forEach(windows::close)
        assertTrue(windows.open.containsAll(first), "the copies stay open for the driver")
        shared.next()
        val second = picture.take().all()
        assertEquals(1, exports, "exported once")
        repeat(2) { shared.next() }
        assertTrue(first.none { it in windows.open } && windows.open.containsAll(second), "the view before is done with its own")
        picture.retire()
        repeat(3) { shared.next() }
        assertEquals(emptySet(), windows.open, "nothing is left open")
    }

    @Test
    fun oneTheDriverClosedIsNotClosedAgain() {
        val shared = SharedHandles(windows, HandleClosing.WHEN_DONE)
        val picture = shared.OfPicture(export)
        shared.next()
        val copies = picture.take().all()
        shared.next()
        copies.forEach(windows::close)
        picture.retire()
        repeat(3) { shared.next() }
        assertEquals(emptySet(), windows.open)
        assertTrue("0 closed here" in shared.describe() && "3 by the driver" in shared.describe(), shared.describe())
    }

    @Test
    fun closedWithTheNextPictureWhereAsked() {
        val shared = SharedHandles(windows, HandleClosing.of("next-picture"))
        val picture = shared.OfPicture(export)
        shared.next()
        val copies = picture.take().all()
        shared.next()
        assertTrue(copies.none { it in windows.open })
    }

    @Test
    fun aPictureNeverShownExportsNothing() {
        val shared = SharedHandles(windows, HandleClosing.WHEN_DONE)
        shared.OfPicture(export).retire()
        shared.next()
        assertEquals(0, exports)
    }
}
