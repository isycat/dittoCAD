package dittocad.desktop

import dittocad.kernel.geometry.Plane
import dittocad.model.document.JointKind
import dittocad.model.document.PartId
import dittocad.ui.Commands
import dittocad.ui.Selection
import dittocad.viewport.drawnSurface
import kotlin.math.abs

internal const val MATE_DISTANCE_CHECK = "mate-distance"

/**
 * `mate-distance` (M6, joints): [plateAndPin], the plate's top picked and the pin's end added, Join: one mate, the pin's
 * end on the plate's top. In the document's inspector its Joint chosen Distance and 5 typed: the pin's end stands 5 mm
 * above the top, nothing it cannot hold.
 */
internal fun UiRun.mateDistance(): String {
    val session = plateAndPin()
    step("picking the plate's top, then the pin's end") {
        session.view.select(flat(session, PartId("P1"), TOP))
        session.view.select(flat(session, PIN, END), adding = true)
    }
    if (!step("Join") { workspace.runCommand(Commands.JOIN) }) fail("$name: Join is not offered for a plate's top and a pin's end")
    settled(session, "the pin joined")
    val holds = step("the joints") { session.document.joints.map { it.holds } }
    if (holds != listOf(JointKind.MATE)) fail("$name: Join on two flat faces made $holds, not one mate")
    fun gap() = step("the pin's end over the plate's top") {
        val end = (session.view.drawing.scene.drawnSurface(flat(session, PIN, END)) as Plane).frame.origin.z
        end - (session.view.drawing.scene.drawnSurface(flat(session, PartId("P1"), TOP)) as Plane).frame.origin.z
    }
    if (abs(gap()) > CLOSE) fail("$name: mated, the pin's end stands ${gap()} mm off the plate's top")
    step("the document's inspector, nothing picked") {
        workspace.panels.inspectorAlways(true)
        session.view.select(Selection.Empty)
    }
    clickInInspector("Distance")
    if (!settles("the joint a distance") { session.document.joints.singleOrNull()?.holds == JointKind.DISTANCE }) {
        fail("$name: Distance chosen left the joint ${session.document.joints.map { it.holds }}")
    }
    typeInto("Distance", "5")
    val problems = settled(session, "the pin 5 mm off")
    if (problems.isNotEmpty()) fail("$name: the distance of 5 mm: ${problems.joinToString("; ")}")
    if (abs(gap() - APART) > CLOSE) {
        fail("$name: a distance of 5 mm typed left the pin's end ${gap()} mm off the top (${session.document.joints.single().value})")
    }
    return "a plate's top and a pin's end joined by Join as a mate, touching; made a Distance of 5 mm in the inspector, " +
        "the pin's end stood 5 mm off, nothing wrong"
}

private const val TOP = "F1.top"
private const val END = "F1.bottom"
private const val APART = 5.0
private const val CLOSE = 1e-4
