package dittocad.desktop

import dittocad.kernel.blend.Blends
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.ProfileDefinition
import dittocad.ui.Commands
import dittocad.ui.Pick
import dittocad.ui.SELECT_TANGENT
import dittocad.ui.SWITCH_FIELD
import dittocad.ui.Selection
import dittocad.ui.StandardView
import dittocad.ui.applyTool
import dittocad.ui.change
import dittocad.ui.edgesUnder
import dittocad.ui.frame
import dittocad.ui.newDocument

internal const val TANGENT_PICK_CHECK = "tangent-pick"

/**
 * `tangent-pick`: a block with one upright corner rounded, seen from the top. Fillet chosen with nothing picked shows
 * "Select tangent edges"; switched on, it changes nothing; the pointer on the top's edge along one side lights, and a click then picks, it, the
 * corner's arc and the next side's edge. The fillet picked afterwards shows no such switch: it is no value of the fillet.
 */
internal fun UiRun.tangentPick(): String {
    val session = step("a new document of a block with a rounded corner") {
        workspace.newDocument()
        val session = workspace.front ?: fail("$name: a new document opened no part")
        val (block, made) = session.part.adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm"))
        val side = { n: Int -> FaceReference("${made.value}.side$n") }
        session.change(block.adding("corner", BlendFeature(listOf(EdgeReference(side(0), side(1))), "5 mm")).first)
        session.view.camera = session.view.camera.turnedTo(StandardView.TOP.direction)
        session.view.frame()
        session
    }
    settled(session, "the block made").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    if (!step("Fillet") { workspace.runCommand(Commands.FILLET) }) fail("$name: Fillet does not open with nothing picked")
    val tag = "$SWITCH_FIELD:$SELECT_TANGENT"
    fun switch() = nodesTagged(tag).firstOrNull()?.boundsInRoot
    if (!settles("the switch in the fillet tool") { switch() != null }) fail("$name: the fillet tool shows no \"$SELECT_TANGENT\"")
    val before = step("the part") { session.part }
    clickAt(step("the switch") { switch()!!.center }, SELECT_TANGENT)
    if (!step("reading the switch") { session.view.selectTangentEdges }) fail("$name: a click on \"$SELECT_TANGENT\" left it off")
    if (step("the part again") { session.part } != before) fail("$name: switching it on changed the part")
    val block = step("the block") { session.part.features.first().id.value }
    val at = step("the top's edge along side 0") {
        val body = session.evaluation.solids.values.first()
        Blends.edgesBetween(body, FaceName("$block.top"), FaceName("$block.side0")).first().midpoint
    }
    var lit = 0
    clickAt(pixelOf(session, at) ?: fail("$name: the edge is not in view"), "the top's edge along side 0", over = {
        frame("the edge under the pointer")
        lit = step("what the pointer lights") { (session.view.hovering as? Pick.OnEdge)?.key?.let(session::edgesUnder).orEmpty().size }
    })
    if (lit != RUN) fail("$name: the pointer on the edge lights $lit edges, not the 3 of the run a click picks")
    fun named() = (session.part.features.last().definition as? BlendFeature)?.edgesNamed.orEmpty()
    if (!settles("the fillet made of the run") {
            named().size == RUN
        }
    ) {
        fail("$name: the click picked ${step("reading") { named() }}, not the 3 edges of the run")
    }
    step("applying it") { session.applyTool() }
    step("picking the fillet") { session.view.select(Selection.Feature(session.part.features.last().id)) }
    if (settles("no switch in the fillet's inspector", seconds = NONE_SECONDS) {
            switch() != null
        }
    ) {
        fail("$name: \"$SELECT_TANGENT\" shows in the inspector")
    }
    return "\"$SELECT_TANGENT\" shows in the fillet tool, changes nothing when switched, and a click then took the 3 edges of the run"
}

// The edges of the run: the top's edge along side 0, the corner's arc, the edge along side 1.
private const val RUN = 3

// How long the inspector is given to show a switch it must not show.
private const val NONE_SECONDS = 2L
