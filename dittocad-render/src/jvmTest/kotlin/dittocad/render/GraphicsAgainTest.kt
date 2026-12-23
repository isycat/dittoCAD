package dittocad.render

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class GraphicsAgainTest {
    private val clock = TestTimeSource()
    private val again = GraphicsAgain(clock)

    @Test
    fun `lost graphics are asked for at once, then less and less often while there are none`() {
        assertEquals(listOf(0, 1, 2, 4, 8, 16, 32, 60, 60).map { it.seconds }, List(9) { again.wait() })
    }

    @Test
    fun `graphics lost again soon after they came back are waited for longer, not asked for at once over and over`() {
        val waits = List(4) {
            again.had()
            clock += 1.seconds
            again.wait()
        }
        assertEquals(listOf(0, 1, 2, 4).map { it.seconds }, waits)
    }

    @Test
    fun `graphics that lasted are asked for at once when lost`() {
        repeat(5) { again.wait() }
        again.had()
        clock += 1.minutes
        assertEquals(Duration.ZERO, again.wait())
        assertEquals(1.seconds, again.wait())
    }
}
