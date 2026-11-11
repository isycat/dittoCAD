package dittocad.ui

import java.awt.GraphicsEnvironment
import kotlin.test.Test
import kotlin.test.assertTrue

/** The UI's tests run headless: they never open a window or touch the machine's keyboard and mouse. */
class HeadlessTest {
    @Test
    fun testsRunWithoutADisplay() {
        assertTrue(GraphicsEnvironment.isHeadless(), "jvmTest sets java.awt.headless")
    }
}
