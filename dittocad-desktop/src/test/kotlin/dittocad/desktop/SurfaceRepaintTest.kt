package dittocad.desktop

import java.awt.Color
import java.awt.image.BufferedImage
import javax.swing.JComponent
import javax.swing.JInternalFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * Windows and Swing paint the window's background over the model's place, under the see-through viewport, as dialogs
 * come and go and Compose lays the window out: the GPU's frame is presented again each time, never left dark (owner,
 * 2026-11-17: the viewport went dark, and flickered while zooming).
 */
class SurfaceRepaintTest {
    @Test
    fun aPaintOfTheViewportsHolePresentsTheModelAgain() {
        var again = 0
        val hole = Hole { again++ }.apply { setSize(40, 30) }
        val image = BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        try {
            hole.paint(graphics)
            hole.paint(graphics)
        } finally {
            graphics.dispose()
        }
        assertEquals(2, again, "each paint over the model's place presents its frame again")
    }

    @Test
    fun thePlatformLeavesTheWindowsBackgroundUnerased() {
        surfaceDrawing({ null }, Color.DARK_GRAY)
        assertEquals("true", System.getProperty("sun.awt.noerasebackground"))
    }

    @Test
    fun swingPaintsNoBackgroundOfItsPanesOverTheModel() {
        val panes = JInternalFrame()
        seeThrough(panes)
        assertFalse(panes.rootPane.isOpaque)
        assertFalse(panes.layeredPane.isOpaque)
        assertFalse((panes.contentPane as JComponent).isOpaque)
    }
}
