// It checks solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.ui.Commands
import dittocad.ui.DRAG_HANDLE
import dittocad.ui.LOCKED_SAYS
import dittocad.ui.NUMBER_FIELD
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.StandardView
import dittocad.ui.change
import dittocad.ui.frame
import dittocad.ui.lookIn
import dittocad.ui.newDocument
import dittocad.viewport.InPart
import org.jetbrains.skia.Bitmap
import kotlin.math.abs
import kotlin.math.roundToInt

internal const val TWO_FACES_PICKED_CHECK = "two-faces-picked"
internal const val LOCKED_ARROW_CHECK = "locked-arrow"
internal const val VOLUME_NAMES_CHECK = "volume-names"
internal const val PARAMETER_HOVER_CHECK = "parameter-hover"
internal const val COMBINE_CHECK = "combine-command"

/**
 * `two-faces-picked`: two blocks 14 mm apart, the top of each picked. Nothing on the model says "Moves" or "Stays"; each
 * top shows its own arrow; the pointer over the second's lights that one alone, white; dragging it raises both
 * picked tops as far, as several picked faces pull together (owner, 2026-11-20).
 */
internal fun UiRun.twoFacesPicked(): String {
    val session = twoBlocks()
    step("picking both tops, seen at an angle") {
        session.view.camera = session.view.camera.turnedTo(StandardView.ISOMETRIC.direction)
        session.view.frame()
        session.view.select(Selection.Faces(listOf(topOf(session, FIRST), topOf(session, SECOND))))
    }
    fun arrows() = nodesTagged(DRAG_HANDLE, prefix = true)
    if (!settles("an arrow on each top") { arrows().size == 2 }) fail("$name: ${step("counting") { arrows().size }} arrows, not 2")
    val words = step("the window's texts") { textsByLayer.values.flatten().toSet() }.filter { it in TAGS }
    if (words.isNotEmpty()) fail("$name: the model says $words")
    val second = step("the second block's arrow") {
        arrows().maxBy { it.boundsInRoot.center.x }.let {
            it.config.getOrNull(SemanticsProperties.TestTag)!!.removePrefix("$DRAG_HANDLE:") to
                it.boundsInRoot.center
        }
    }
    val (key, at) = second
    val before = step("the blocks' heights") { heightOf(session, FIRST) to heightOf(session, SECOND) }
    var lit = ""
    clickAt(at, "the second top's arrow", dragTo = at + Offset(0f, -DRAG_UP), over = {
        frame("the arrow under the pointer")
        val image = frame("the arrow under the pointer, drawn")
        lit = step("what is lit") {
            val over = session.view.overHandle
            val argb = Bitmap.makeFromImage(image).getColor(at.x.roundToInt(), at.y.roundToInt())
            val channels = listOf(argb shr RED and BYTE, argb shr GREEN and BYTE, argb and BYTE)
            "over $over, colour $channels".takeUnless { over == key && channels.all { it >= WHITE_LEAST } }.orEmpty()
        }
    })
    if (lit.isNotEmpty()) fail("$name: the pointer on the second top's arrow ($key): $lit")
    val problems = settled(session, "the second top dragged")
    val after = step("the blocks' heights") { heightOf(session, FIRST) to heightOf(session, SECOND) }
    val raised = after.first - before.first
    if (problems.isNotEmpty() || raised <= 0.0 || abs(after.second - before.second - raised) > SAME) {
        fail("$name: dragging the second top's arrow: heights $before to $after; ${problems.joinToString("; ")}")
    }
    return "two tops picked show two arrows and no words; the second's lights alone, white, and drags both as far: $before to $after"
}

/** `locked-arrow`: a block whose height a locked parameter gives, its top picked: its arrow is drawn with the closed lock. */
internal fun UiRun.lockedArrow(): String {
    val session = step("a new document with a block of locked height") {
        workspace.newDocument()
        val session = workspace.front ?: fail("$name: a new document opened no part")
        session.change(session.part.withParameter(HEIGHT, "20 mm").adding(FIRST, ExtrudeFeature(SQUARE, HEIGHT)).first)
        session
    }
    settled(session, "the block made").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    step("picking its top") { session.view.select(Selection.Faces(listOf(topOf(session, FIRST)))) }
    fun described() = nodesTagged(DRAG_HANDLE, prefix = true).mapNotNull {
        it.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
    }
    if (!settles("the top's arrow shown locked") { described().any { it.endsWith(LOCKED_SAYS) } }) {
        fail("$name: the top's arrow is not drawn locked: ${step("reading") { described() }}")
    }
    return "the arrow of a size a locked parameter gives is drawn with the closed lock"
}

/**
 * `volume-names`: two code blocks whose scripts both declare "block", the elements named "blockz" and "block 2", and a cut
 * across both: its Volumes list names them "blockz" and "block 2". In a composite element "pair" that combines them, the
 * cut lists "pair".
 */
internal fun UiRun.volumeNames(): String {
    val apart = namesListed(codeBlocks(Part(), element = false), "two code blocks")
    if (apart != setOf(FIRST, SECOND)) fail("$name: the cut lists $apart, not $FIRST and $SECOND")
    val joined = namesListed(codeBlocks(Part(), element = true), "two code blocks combined")
    if (joined != setOf(PAIR)) fail("$name: the cut lists $joined, not $PAIR")
    return "the cut lists the copies by their own names, $apart, and the combined solid by its element's, $joined"
}

/**
 * `parameter-hover`: a part with a parameter, the part picked: the parameter's value box stands where it stood and is as
 * big as it was while the pointer is over it, when it is clicked, and after.
 */
internal fun UiRun.parameterHover(): String {
    val session = step("a new document with a parameter") {
        workspace.newDocument()
        val session = workspace.front ?: fail("$name: a new document opened no part")
        session.change(session.part.withParameter(HEIGHT, "25 mm"))
        session.view.select(Selection.Part(session.active))
        session
    }
    val tag = "$NUMBER_FIELD:$HEIGHT"
    fun box() = nodesTagged(tag).firstOrNull()?.boundsInRoot
    if (!settles("the parameter's box shown") { box() != null }) fail("$name: no value box for $HEIGHT")
    val away = step("the box") { box()!! }
    var over = away
    clickAt(away.center, "the parameter's box", over = { over = step("the box under the pointer") { box()!! } })
    val clicked = step("the box clicked") {
        box() ?: fail("$name: the box clicked is gone; parameters ${session.part.parameters.map { it.name }}, ${session.view.selection}")
    }
    val sizes = listOf(away, over, clicked).distinct()
    if (sizes.size != 1) fail("$name: the value box moved or resized: away $away, under the pointer $over, clicked $clicked")
    step("leaving the box") { session.view.select(Selection.Empty) }
    return "the value box stands at $away under the pointer and clicked alike"
}

/** `combine-command`: a block picked, its command is called "Combine" and runs, making a composite element that holds it. */
internal fun UiRun.combineCommand(): String {
    val (session, _) = boxDocument()
    step("picking the block") { session.view.select(Selection.Feature(session.part.features.first().id)) }
    val title = step("the command's title") { workspace.commandsById.getValue(Commands.GROUP).lookIn(workspace).title }
    if (title != COMBINE) fail("$name: the command is called \"$title\", not \"$COMBINE\"")
    if (!step(COMBINE) { workspace.runCommand(Commands.GROUP) }) fail("$name: $COMBINE is not offered for a block")
    if (!settles("a composite element made") { session.part.elements.size == 1 }) fail("$name: $COMBINE made no element")
    return "\"$COMBINE\" puts a picked block into a new composite element"
}

/** A new document of two blocks 14 mm apart. */
private fun UiRun.twoBlocks(): Session {
    val session = step("a new document of two blocks") {
        workspace.newDocument()
        val session = workspace.front ?: fail("$name: a new document opened no part")
        val (first, _) = session.part.adding(FIRST, ExtrudeFeature(SQUARE, "20 mm"))
        session.change(first.adding(SECOND, ExtrudeFeature(SQUARE, "20 mm", origin = listOf("54 mm", "0 mm", "0 mm"))).first)
        session
    }
    settled(session, "the blocks made").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    return session
}

/** [part] with two code blocks declaring "block", named [FIRST] and [SECOND], in an element [PAIR] where [element], and a cut across both. */
private fun codeBlocks(part: Part, element: Boolean): Part {
    val (start, holder) = if (element) part.addingElement(PAIR) else part to null
    val gap = if (element) "40 mm" else "60 mm"
    val (first, _) = start.adding(FIRST, CodeFeature(SCRIPT), element = holder)
    val (second, _) = first.adding(SECOND, CodeFeature(SCRIPT, origin = listOf(gap, "0 mm", "0 mm")), element = holder)
    val cut = ExtrudeFeature(SQUARE, "20 mm", origin = listOf("20 mm", "0 mm", "0 mm"), operation = Operation.Cut())
    return second.adding(
        CUT,
        ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "10 mm"), "30 mm", origin = cut.origin, operation = cut.operation),
    ).first
}

/** The names the cut of [part], in a new document, lists in its inspector, as [what]. */
private fun UiRun.namesListed(part: Part, what: String): Set<String> {
    val session = step("a new document of $what and a cut") {
        workspace.newDocument()
        val session = workspace.front ?: fail("$name: a new document opened no part")
        session.change(part)
        session
    }
    settled(session, "$what cut").takeIf { it.isNotEmpty() }?.let { fail("$name: $what: ${it.joinToString("; ")}") }
    step("picking the cut") { session.view.select(Selection.Feature(session.part.features.first { it.name == CUT }.id)) }
    val names = setOf(FIRST, SECOND, PAIR, DECLARED)
    if (!settles("the cut's Volumes listed") {
            inspectorTexts().any { it in names }
        }
    ) {
        fail("$name: the cut lists no volume: ${inspectorTexts()}")
    }
    return step("the names listed") { inspectorTexts().filter { it in names }.toSet() }
}

private fun topOf(session: Session, block: String) = session.scene.faces.firstOrNull { key ->
    val made = session.part.features.first { it.name == block }.id
    key.face.name.value == "${made.value}.top"
} ?: fail("no top on $block")

private fun heightOf(session: Session, block: String): Double =
    session.evaluation.bodies[BodyId(featureOf(session, block).value)]?.bounds?.max?.z ?: 0.0

private fun featureOf(session: Session, block: String): FeatureId = session.part.features.first { it.name == block }.id

private val SQUARE = ProfileDefinition.Rectangle("40 mm", "40 mm")
private val TAGS = setOf("Moves", "Stays")
private const val FIRST = "blockz"
private const val SECOND = "block 2"

// How near two rises in millimetres are to count as one.
private const val SAME = 1e-6
private const val DECLARED = "block"
private const val PAIR = "pair"
private const val CUT = "through"
private const val HEIGHT = "t"
private const val COMBINE = "Combine"
private const val SCRIPT = "volume(\"block\", box(40.mm, 40.mm, 20.mm))\n"
private const val DRAG_UP = 30f
private const val RED = 16
private const val GREEN = 8
private const val BYTE = 0xFF
private const val WHITE_LEAST = 225
