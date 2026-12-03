package dittocad.kernel.topology

import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.retainedBytes
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An answer kept with a body holds the faces it was read from as a plain array: kept as a set, each face took a map
 * node of 32 bytes and its table's share, 1,500 answers of about 70 faces each on the RC buggy at rest (2026-12-03).
 */
class KeptAnswerHeldJvmTest {
    private val box = Solids.box(Vec3(10.0, 20.0, 30.0), "box").orThrow()

    @Test
    fun anAnswerKeepsTheFacesItWasReadFromAsAnArray() {
        val answer = box.keptOrCarried("faces") { box.faces.size to box.faces.toSet() }
        assertEquals(box.faces.size, answer)
        val kept = checkNotNull(box.answers.kept["faces"])
        val held = retainedBytes(kept, box.faces + kept.value)
        val array = HEADER + box.faces.size.toLong() * REFERENCE
        assertTrue(held <= OWN + array + PADDING, "$held bytes kept for an answer read from ${box.faces.size} faces")
    }

    private companion object {
        /** The answer's own object: its header and two references. */
        const val OWN = 24L
        const val HEADER = 16L
        const val REFERENCE = 4L
        const val PADDING = 8L
    }
}
