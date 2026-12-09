package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PartPlace
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The window makes one painter for each icon, however many rows of the elements panel draw it, counted, never timed:
 * each row made a painter for each of its icons as it came into view, a sixth of the time it took to compose.
 */
@OptIn(ExperimentalTestApi::class)
class IconPaintersTest {
    private fun partsOf(count: Int): Document {
        val parts = (1..count).map { i ->
            Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
                .copy(id = PartId("P$i"), name = "Part $i")
        }
        return Document(
            parts = parts,
            nextPart = count + 1,
            places = parts.mapIndexed { i, part ->
                PartPlace(part.id, listOf(i * 30.0, 0.0, 0.0))
            },
        )
    }

    @Test
    fun rowsInViewShareEachIconsPainter() = uiTest {
        val session = Session(partsOf(PARTS), "parts")
        session.view.enterPart(null)
        val painters = IconPainters()
        setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalIconPainters provides painters) {
                DittoScreen(androidx.compose.runtime.remember { Workspace(session) })
            }
        }
        waitForIdle()
        val first = painters.count
        // Rows far down the list come into view, their icons drawn by the painters made.
        listOf(PARTS / 2, PARTS).forEach { part ->
            runOnIdle { session.view.select(Selection.Part(PartId("P$part"))) }
            waitForIdle()
        }
        assertTrue(PanelWork.by["PartRow"] ?: 0 > ICONS, "rows composed: ${PanelWork.by["PartRow"]}")
        assertTrue(painters.count - first <= NEW_ICONS, "painters made for the rows come into view: ${painters.count - first}")
    }

    private companion object {
        const val PARTS = 200

        // More rows composed than icons there are, and few painters new as the rows come into view: those of the picked
        // part's inspector, each row's own icons made before.
        const val ICONS = 40
        const val NEW_ICONS = 12
    }
}
