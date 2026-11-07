package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.model.code.Interpreter
import dittocad.model.code.parseProgram
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LanguageTest {
    @Test
    fun programsSubtractAndIntersectSolids() {
        val source = """
            body cut = subtract(box(20 mm, 20 mm, 20 mm), move(box(10 mm, 10 mm, 30 mm), 5 mm, 5 mm, -5 mm))
            body shared = intersect(box(20 mm, 20 mm, 20 mm), move(box(20 mm, 20 mm, 20 mm), 10 mm, 10 mm, 10 mm))
        """.trimIndent()
        val result = Interpreter("F1").run(parseProgram(source))
        assertNull(result.diagnostic)
        assertTrue(abs(MassProperties.of(result.bodies.getValue("cut")).volume - 6000.0) < 1e-9)
        assertTrue(abs(MassProperties.of(result.bodies.getValue("shared")).volume - 1000.0) < 1e-9)
    }

    @Test
    fun aLongLoopStopsAtTheStepLimit() {
        val result = Interpreter("F1", maxSteps = 1000).run(parseProgram("let x = for i in 0 until 5000 { i * 2 }"))
        assertEquals("the program ran for more than 1000 steps", assertNotNull(result.diagnostic).message)
    }

    @Test
    fun endlessRecursionStopsAtTheDepthLimit() {
        val result = Interpreter("F1", maxSteps = 10_000_000).run(parseProgram("fun f(n) = f(n + 1)\nlet x = f(0)"))
        assertEquals("calls nest deeper than 256", assertNotNull(result.diagnostic).message)
    }

    @Test
    fun aLoopLongerThanTheListLimitIsRefusedBeforeRunning() {
        val result = Interpreter("F1").run(parseProgram("let x = for i in 0 until 20000 { i }"))
        assertEquals("a loop of 20000 steps is longer than 10000", assertNotNull(result.diagnostic).message)
    }
}
