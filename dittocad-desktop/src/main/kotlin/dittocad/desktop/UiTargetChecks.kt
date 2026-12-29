package dittocad.desktop

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.ui.ACTS_ON
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.change
import dittocad.ui.newDocument
import kotlin.math.abs

internal const val CUT_REASONS_CHECK = "cut-reasons"

/**
 * `cut-reasons` (the brief's feature list, owner priority 2, gaps 1 and 2): two blocks 10 mm apart, a cut standing
 * across the gap 5 mm into each, and a third block resting on the cut's top. The cut picked, the inspector lists the two
 * blocks it meets, each "Overlaps", and the block on top, which it only touches, switched off. A click on
 * the right block's switch keeps it out, whole again, and a second lets it in; a click on the touching block's switch
 * lets it in, and a second lets it go.
 */
internal fun UiRun.cutReasons(): String {
    val session = step("a new document of three blocks and a cut") {
        workspace.newDocument()
        val session = workspace.front ?: fail("$name: a new document opened no part")
        session.change(blocksAndCut(session.part))
        session
    }
    settled(session, "the blocks cut").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    val cut = step("the cut") { session.part.features.first { it.name == CUT }.id }
    val (left, right, top) = step("the blocks") {
        listOf(LEFT, RIGHT, TOP).map { block -> BodyId(session.part.features.first { it.name == block }.id.value) }
    }
    if (step("what it cuts") { cutBy(session, cut) } != listOf(left, right)) fail("$name: the cut acts on ${cutBy(session, cut)}")
    step("picking the cut") { session.view.select(Selection.Feature(cut)) }
    listOf(left, right).forEach { block -> says(block, MEETS) }
    if (!settles("the block on top listed") { inspectorTexts().any { it.startsWith(TOUCHES_PREFIX) } }) {
        fail("$name: the block the cut only touches is not listed: ${inspectorTexts()}")
    }
    val whole = step("the right block's volume") { volumeOf(session, right) }
    toggle(right)
    if (!settles("the right block kept out") { cutBy(session, cut) == listOf(left) && volumeOf(session, right) > whole }) {
        fail("$name: a click on the right block's switch left the cut acting on ${cutBy(session, cut)}")
    }
    says(right, KEPT_OUT)
    toggle(right)
    if (!settles("the right block let in again") {
            cutBy(session, cut) == listOf(left, right) &&
                abs(volumeOf(session, right) - whole) < SAME_VOLUME
        }
    ) {
        fail("$name: a second click on the right block's switch left the cut acting on ${cutBy(session, cut)}")
    }
    toggle(top)
    if (!settles("the block on top let in") {
            top in cutBy(session, cut)
        }
    ) {
        fail("$name: a click on the touching block's switch did not let it in")
    }
    says(top, LET_IN)
    toggle(top)
    if (!settles("the block on top let go") { top !in cutBy(session, cut) }) fail("$name: a second click on its switch did not let it go")
    return "a cut across two blocks says of each why it cuts it and lists the block it only touches; switches kept a block " +
        "out and let it in again, and let the touching block in and out"
}

/** [part] with a block at the origin, one 10 mm to its right, a cut across the gap and a block resting on the cut. */
private fun blocksAndCut(part: Part): Part {
    val block = ProfileDefinition.Rectangle("40 mm", "40 mm")
    return listOf(
        LEFT to ExtrudeFeature(block, "20 mm"),
        RIGHT to ExtrudeFeature(block, "20 mm", origin = listOf("50 mm", "0 mm", "0 mm")),
        TOP to ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm", origin = listOf("35 mm", "0 mm", "20 mm")),
        CUT to ExtrudeFeature(
            ProfileDefinition.Rectangle("20 mm", "20 mm"),
            "20 mm",
            origin = listOf("35 mm", "0 mm", "0 mm"),
            operation = Operation.Cut(),
        ),
    ).fold(part) { made, (name, feature) -> made.adding(name, feature).first }
}

/** The inspector says [words] of why the cut acts on [block], or does not. */
private fun UiRun.says(block: BodyId, words: String) {
    val tag = "$ACTS_ON:${block.value}"
    if (!settles("$words said of ${block.value}") { nodesTagged(tag).any { textOf(it) == words } }) {
        fail("$name: the inspector says ${step("reading") { nodesTagged(tag).map(::textOf) }} of ${block.value}, not \"$words\"")
    }
}

/** [block]'s switch in the cut's inspector clicked. */
private fun UiRun.toggle(block: BodyId) {
    shownInInspector("$ACTS_ON:${block.value}")
    val at = standing("the switch of ${block.value}") {
        nodesTagged("$ACTS_ON:${block.value}").firstOrNull { SemanticsProperties.ToggleableState in it.config }?.boundsInRoot
    } ?: fail("$name: no switch for ${block.value} in the inspector")
    clickAt(at.center, "the switch of ${block.value}")
}

private fun cutBy(session: Session, cut: FeatureId) = session.evaluation.targetsOf(cut)?.targets.orEmpty()

private fun volumeOf(session: Session, body: BodyId) = session.evaluation.solids[body]?.let { MassProperties.of(it).volume } ?: 0.0

private fun textOf(node: androidx.compose.ui.semantics.SemanticsNode): String =
    node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()

private const val LEFT = "Left"
private const val RIGHT = "Right"
private const val TOP = "On top"
private const val CUT = "Cut"
private const val MEETS = "Overlaps"
private const val KEPT_OUT = "Switched off by you"
private const val LET_IN = "Switched on by you"
private const val TOUCHES_PREFIX = "On top"
private const val SAME_VOLUME = 1e-6
