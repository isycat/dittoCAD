package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import dittocad.model.document.Assembly
import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PartPlace
import dittocad.model.document.ProfileDefinition
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The most a tree row newly shown may allocate, the window's whole frames over it counted with it, once the JIT has
 * compiled them: about 1.2 times the 121 kB measured on 2026-11-27. Every icon button's tooltip and highlight composed
 * states, effects and pointer handlers of their own, and each row its press as states: 168 kB a row.
 */
private const val ROW_BYTES = 140L * 1024

/** Parts in each assembly: a part of another picked jumps the list to it, a screen of rows shown anew. */
private const val PER_ASSEMBLY = 50
private const val ASSEMBLIES = 6
private const val WARM_UP = 30
private const val JUMPS = 24

/** Frames in which the list has come to rest. */
private const val GLIDE = 60

/** A part picked in another assembly shows a screen of rows anew; what each costs is counted in bytes, never timed. */
@OptIn(ExperimentalTestApi::class)
@Alone
class RowsGarbageTest {
    @Test
    fun rowsShownAnewByAPickInAnotherAssemblyAllocateLittle() = uiTest {
        val parts = PER_ASSEMBLY * ASSEMBLIES
        val blocks = (1..parts).map { i ->
            Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
                .copy(id = PartId("P$i"), name = "Part $i", assembly = AssemblyId("A${(i - 1) / PER_ASSEMBLY + 1}"))
        }
        val assemblies = (1..ASSEMBLIES).map { Assembly(AssemblyId("A$it"), "Assembly $it", null, place = it) }
        val places = blocks.mapIndexed { i, part -> PartPlace(part.id, listOf(i % 20 * 30.0, i / 20 * 30.0, 0.0)) }
        val document = Document(
            parts = blocks,
            nextPart = parts + 1,
            assemblies = assemblies,
            nextAssembly = ASSEMBLIES + 1,
            places = places,
        )
        val session = Session(document, "parts")
        session.view.enterPart(null)
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        // The rows in view at each frame that were not at the one before: the list glides to what is picked.
        mainClock.autoAdvance = false
        var inView = emptySet<Any>()
        var rows = 0
        // Each pick in the next assembly along, somewhere else in it.
        val jump = { index: Int ->
            session.view.select(Selection.Part(PartId("P${index % ASSEMBLIES * PER_ASSEMBLY + index % 7 + 1}")))
            repeat(GLIDE) {
                mainClock.advanceTimeByFrame()
                waitForIdle()
                val shown = session.view.folds.list.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.key }
                rows += (shown - inView).size
                inView = shown
            }
        }
        repeat(WARM_UP, jump)
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val allocated = { threads.getThreadAllocatedBytes(threads.allThreadIds).filter { it > 0 }.sum() }
        rows = 0
        val before = allocated()
        repeat(JUMPS) { jump(WARM_UP + it) }
        val bytes = allocated() - before
        assertTrue(rows >= JUMPS * 10, "$rows rows shown anew for $JUMPS jumps")
        val each = bytes / rows
        println("a row shown anew allocates ${each / 1024} kB, $rows rows for $JUMPS jumps")
        assertTrue(each <= ROW_BYTES, "a row shown anew allocates ${each / 1024} kB, over ${ROW_BYTES / 1024} kB")
    }
}
