package dittocad.desktop

import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.ui.SKIP_OVERLAP_CHECK
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.StandardView
import dittocad.ui.WARNINGS
import dittocad.ui.WARNINGS_MENU
import dittocad.ui.frame
import dittocad.ui.open

internal const val COLLISION_WARNING_CHECK = "collision-warning"

/**
 * `collision-warning` (milestone M6, interference): two parts, the first and Block, whose boxes overlap, looked at whole. The
 * warning sign shows; a click lists the overlap by the two parts' names, and a click on it picks both parts. Ignore
 * overlaps switched on for Block: the sign goes, the overlap no longer warned of.
 */
internal fun UiRun.collisionWarning(): String {
    val session = step("two parts overlapping") {
        val document = Document().updatingPart(PartId("P1")) { part ->
            part.adding("base", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "10 mm")).first
        }.addingPart(BLOCK).let { (document, made) ->
            if (made != BLOCK_ID) fail("$name: the block's part is $made, not $BLOCK_ID")
            document.updatingPart(made) { part ->
                part.adding(
                    "block",
                    ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "20 mm", origin = listOf("10 mm", "10 mm", "5 mm")),
                ).first
            }
        }
        Session(document, "overlapping", evaluations = workspace.evaluations).also { workspace.open(it) }
    }
    settled(session, "the parts made").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    step("the document looked at whole, from the iso view") {
        session.view.enterPart(null)
        session.view.select(Selection.Empty)
        session.view.camera = session.view.camera.turnedTo(StandardView.ISOMETRIC.direction)
        session.view.frame()
    }
    if (!settles("the warning sign") { nodesTagged(WARNINGS).isNotEmpty() }) {
        fail("$name: two parts overlapping show no warning sign")
    }
    clickAt(step("the warning sign") { nodesTagged(WARNINGS).first().boundsInRoot }.center, "the warning sign")
    if (!settles("the overlap listed") {
            nodesTagged("$WARNINGS_MENU:", prefix = true).isNotEmpty()
        }
    ) {
        fail("$name: the warning sign lists nothing")
    }
    val base = step("the base's name") { session.document.part(PartId("P1")).name }
    val said = step("the overlap's row") { textsUnder("$WARNINGS_MENU:0") }
    if (said.none { base in it && BLOCK in it }) fail("$name: the overlap's row says $said, not both parts' names")
    clickAt(step("the row") { nodesTagged("$WARNINGS_MENU:", prefix = true).first().boundsInRoot }.center, "the overlap's row")
    val both = Selection.Rows(listOf(Selection.Part(PartId("P1")), Selection.Part(BLOCK_ID)))
    if (!settles("both parts picked") { session.view.selection == both }) {
        fail("$name: the overlap's row picked ${session.view.selection}, not both parts")
    }
    step("the block picked") { session.view.select(Selection.Part(BLOCK_ID)) }
    if (!settles("the block's $SKIP_OVERLAP_CHECK") { nodesTagged(SKIP_OVERLAP_CHECK).isNotEmpty() }) {
        fail("$name: the block picked has no $SKIP_OVERLAP_CHECK")
    }
    val switch = shownInInspector(SKIP_OVERLAP_CHECK) ?: fail("$name: $SKIP_OVERLAP_CHECK cannot be scrolled into view")
    clickAt(switch.center, SKIP_OVERLAP_CHECK)
    if (!settles("the sign gone") { nodesTagged(WARNINGS).isEmpty() }) {
        fail("$name: with $SKIP_OVERLAP_CHECK on the block, the warning sign still shows")
    }
    return "two overlapping parts showed the warning sign; its row named $base and $BLOCK and picked both; " +
        "$SKIP_OVERLAP_CHECK on the block took the sign away"
}

private const val BLOCK = "Block"
private val BLOCK_ID = PartId("P2")

/** The edits that need the engine running behind the window, as the app has it: the collision search runs only there. */
internal val BEHIND_EDITS = setOf(ASSEMBLY_REPORTS, COLLISION_WARNING_CHECK)
