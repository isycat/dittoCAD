package dittocad.numbers

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** A message keeps its sizes as sizes, written in a reader's notation only when shown. */
class MessageTest {
    private val inches = Notation(lengthUnit = LengthUnit.INCH)

    @Test
    fun sizesAreWrittenInTheNotationTheMessageIsReadIn() {
        val said = Message.say("an edge of {} at {}", Message.Size.Length(50.8), Message.Size.Point(25.4, 0.0, -12.7))
        assertEquals("an edge of 50.8 mm at (25.4, 0, -12.7 mm)", said.toString(), "the default notation, in millimetres")
        assertEquals("an edge of 2 in at (1, 0, -0.5 in)", said.written(inches))
        assertEquals("a volume of 1 in³", Message.say("a volume of {}", Message.Size.Volume(16387.064)).written(inches))
        assertEquals("a turn of 90°", Message.say("a turn of {}", Message.Size.Angle(kotlin.math.PI / 2)).toString())
        assertEquals("a shift of 0.3", Message.say("a shift of {}", Message.Size.Number(0.1 + 0.2)).written(inches), "a number has no unit")
    }

    @Test
    fun messagesJoinWithTheirSizesInOrder() {
        val first = Message.say("{} off", Message.Size.Length(25.4))
        val second = Message.say("{} apart", Message.Size.ExactLength(Real.of(Rational.of(127L, 5L))))
        val joined = Message.of("found: ") + Message.joined(listOf(first, second), "; ")
        assertEquals("found: 1 in off; 1 in apart", joined.written(inches))
        assertEquals(Message.of(""), Message.joined(emptyList(), "; "))
    }

    @Test
    fun aTemplateNeedsASizeForEachHole() {
        assertFailsWith<IllegalArgumentException> { Message.say("{} and {}", Message.Size.Length(1.0)) }
    }
}
