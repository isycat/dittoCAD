package dittocad.ui

import dittocad.viewport.Mark
import dittocad.viewport.Rgb
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Marks held in runs give each face the mark it was given, and hold a run of faces marked alike as one mark. */
class RunMarksTest {
    private val marks = listOf(null, Mark(Rgb(1, 2, 3), 0.5), Mark(Rgb(4, 5, 6), 0.25))

    @Test
    fun eachFaceHasTheMarkItWasGiven() {
        val random = Random(7)
        repeat(50) {
            val bodies = List(random.nextInt(0, 30)) { random.nextInt(0, 12) }
            val given = mutableListOf<Mark?>(null)
            val making = RunMarks.Making(bodies.sum() + 1)
            for (faces in bodies) {
                making.body(given.size, faces)
                // Some bodies marked alike throughout, others face by face.
                val alike = random.nextBoolean()
                val first = marks.random(random)
                repeat(faces) {
                    val mark = if (alike) first else marks.random(random)
                    given += mark
                    making.face(mark)
                }
            }
            val made = making.made()
            assertEquals(given.size, made.size)
            given.indices.forEach { assertSame(given[it], made[it], "face $it of $bodies") }
            assertEquals(null, made.getOrNull(given.size))
        }
    }

    @Test
    fun manyBodiesMarkedAlikeAreOneRun() {
        val making = RunMarks.Making(1 + 600 * 100)
        repeat(600) { body ->
            making.body(1 + body * 100, 100)
            repeat(100) { making.face(marks[1]) }
        }
        val made = making.made()
        assertTrue((1..60_000).all { made[it] === marks[1] })
        assertEquals(null, made[0])
    }
}
