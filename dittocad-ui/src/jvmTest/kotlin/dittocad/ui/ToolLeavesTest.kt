package dittocad.ui

import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Report 590. Every tool open, left by any way out of it (another edit context, the document whole, another tab,
 * redo), ends first through one path ([Session.leaveTool]): what it shows is applied, else it is cancelled, and it is
 * never left open, nor the document half changed.
 */
class ToolLeavesTest {
    private val ways: List<Pair<String, (ToolPanelTest) -> Unit>> = listOf(
        "the document looked at whole" to { it.sample.view.enterPart(null) },
        "back to the part's own level" to { it.sample.view.enter(null) },
        "another tab" to { it.workspace.open(Tab.Start) },
        "redo" to { it.sample.redo() },
    )

    @Test
    fun everyToolEndsAsAnotherToolStarts() = ToolPanelTest().kinds.forEach { kind ->
        val fresh = ToolPanelTest()
        val history = fresh.sample.historyLength
        val before = fresh.sample.document
        fresh.open(kind)
        val was = fresh.sample.openTool()
        assertTrue(fresh.workspace.runCommand(Commands.ADD_PLANE), "$kind: a plane started over it")
        val session = fresh.sample
        assertTrue(session.openTool() != was, "$kind ended as another tool started")
        val kept = session.document != before
        assertTrue(!kept || session.historyLength > history, "$kind: what it kept is an edit to undo")
    }

    @Test
    fun everyToolLeftAnyWayEndsAppliedOrCancelledNeverHalfDone() = ToolPanelTest().kinds.forEach { kind ->
        ways.forEach { (way, leave) ->
            val fresh = ToolPanelTest()
            val before = fresh.sample.document
            val history = fresh.sample.historyLength
            fresh.open(kind)
            leave(fresh)
            val session = fresh.sample
            assertNull(session.openTool(), "$kind left by $way: closed")
            assertNull(session.view.inContext, "$kind left by $way: no feature left open in its context")
            // Either nothing it did is kept, or what it did is kept as one step: never a tool's work half there.
            val kept = session.document != before
            assertTrue(!kept || session.historyLength > history, "$kind left by $way: what it kept is an edit to undo")
        }
    }
}
