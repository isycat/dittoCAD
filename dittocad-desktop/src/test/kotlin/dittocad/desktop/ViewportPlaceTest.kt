package dittocad.desktop

import java.awt.Insets
import javax.swing.JPanel
import javax.swing.JRootPane
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The model is drawn on the window's client area, so the viewport's place is counted from there, in the restored and
 * the maximised window alike: the root pane sits at the frame's insets, which a maximised window has on its top too.
 */
class ViewportPlaceTest {
    /** Compose's panel inside a root pane at the frame's [insets], as AWT lays a window out. */
    private fun composePanel(insets: Insets): JPanel {
        val root = JRootPane().apply { setLocation(insets.left, insets.top) }
        val content = JPanel(null)
        root.layeredPane.add(content)
        return JPanel(null).also(content::add)
    }

    @Test
    fun theViewportStartsAtTheClientAreasCornerWhetherRestoredOrMaximised() {
        // The frame's sides at 100%, and at 150%; a maximised window has its top too.
        listOf(FRAME, FRAME * 3 / 2).forEach { side ->
            val restored = Insets(0, side, side, side)
            val maximised = Insets(side, side, side, side)
            assertEquals(0 to 0, inClientArea(composePanel(restored), restored), "restored: no strip on the left")
            assertEquals(0 to 0, inClientArea(composePanel(maximised), maximised), "maximised: no strip on the top or left")
        }
    }

    private companion object {
        /** A sizing frame's side as Windows reports it at 100%: its border and padding. */
        const val FRAME = 8
    }
}
