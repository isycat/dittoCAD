package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchDefinition
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.evaluateExpression
import dittocad.model.evaluation.lifted
import dittocad.viewport.Annotation

/**
 * What a size typed sets: the constraint at [index] of the sketch [from], as it stood, solved, when the typing began.
 * [finish] makes all that was typed one step to undo.
 */
internal class MadeSize(val index: Int, val from: SketchDefinition, val solved: SolvedSketch, val finish: () -> Unit) {
    val pattern = from.constraints[index].let { it is SketchConstraint.LinearPattern || it is SketchConstraint.CircularPattern }
}

/**
 * The size typed for what was just [made]: an offset's distance, a fillet's radius, a chamfer's distance, or a
 * pattern's count and step. [change] gives the sketch with it, null where what is typed is no such size.
 */
internal class MadeInput(val made: MadeSize, text: String, active: Int, val change: ((SketchDefinition) -> SketchDefinition)?) :
    SizeInput(text, active) {
    override val fieldCount = if (made.pattern) 2 else 1
    override val ready = change != null
    override val invalid = !ready && !blank
}

/** What a size can be typed for now that is already in the sketch: the offset being placed, or the corner or pattern just made. */
private fun Session.justMade(): MadeSize? {
    val mode = view.sketch
    val sketch = mode.feature?.let { sketchOf(this, it) }
    val solved = mode.feature?.let(evaluation.sketches::get)
    if (sketch == null || solved == null) return null
    val offsetting = mode.offsetting
    val made = when {
        offsetting != null -> sketch.offsetOf(offsetting.from)
        mode.patterning == null && mode.sizing != null -> mode.sizing
        else -> patternTyped()
    }
    return made?.takeIf { it in sketch.constraints.indices }?.let { index ->
        MadeSize(index, sketch, solved) { if (offsetting == null) endGesture() }
    }
}

/** [text] typed for what was just made, its field [active] open; null where nothing waits for a size. */
internal fun Session.madeInput(text: String, active: Int): MadeInput? {
    val made = view.sketch.madeInput?.made ?: justMade() ?: return null
    return MadeInput(made, text, active, if (made.pattern) patternChange(made, text) else sizeChange(made, text))
}

private fun Session.sizeChange(made: MadeSize, text: String): ((SketchDefinition) -> SketchDefinition)? {
    if (text.isBlank()) return null
    // Kept as a field keeps it: a bare number in the length unit shown, a parameter by its name.
    val values = evaluation.parameters.inScope
    val written = definitionOf(text, Dimension.LENGTH, values)
    evaluateExpression(written, values).valueOrNull()?.takeIf { it.dimension == Dimension.LENGTH && it.value > 0.0 } ?: return null
    val solved = view.sketch.feature?.let(evaluation.sketches::get)
    return { it.resizedAt(made.index, written, solved, values) }
}

/** Opens [input] or goes on typing in it: the sketch follows at once, all of it one step to undo. */
internal fun Session.takeMade(input: MadeInput) {
    val mode = view.sketch
    val feature = mode.feature ?: return
    if (mode.madeInput == null && mode.offsetting == null) beginGesture()
    mode.madeInput = input
    editSketch(feature) { input.change?.invoke(input.made.from) ?: input.made.from }
}

/** Keeps the size typed for what was just made; false, typing on, where what is typed is no size. */
internal fun Session.placeMade(input: MadeInput): Boolean {
    if (!input.ready) return false
    val mode = view.sketch
    mode.stopTyping()
    mode.closeSize()
    placeOffset()
    return true
}

/** Takes back the size being typed: the next point goes to the pointer again, and what was just made has the size it had. */
internal fun Session.dropTyped() {
    val mode = view.sketch
    val made = mode.madeInput?.made
    val feature = mode.feature
    if (made != null && feature != null) editSketch(feature) { made.from }
    mode.stopTyping()
}

/** Closes the size being typed: what it already set stays, as one step to undo. */
internal fun SketchMode.stopTyping() {
    drawingInput = null
    val input = madeInput ?: return
    madeInput = null
    input.made.finish()
}

/**
 * The size typed for what was just made, or for the pattern picked, is closed: the next key is no size until something is
 * made or picked again. An offset still following the pointer goes on waiting for its distance.
 */
internal fun SketchMode.closeSize() {
    sizing = null
    patterning = null
    closed = picked.singleOrNull() as? SketchItem.Constraint
}

/** Whether a click goes to the size typed for what was just made: it places an offset, and nothing while what is typed is no size. */
internal fun Session.placeOnClick(): Boolean {
    val input = view.sketch.madeInput ?: return false
    val offsets = view.sketch.offsetting != null
    if (input.blank) {
        dropTyped()
        view.sketch.closeSize()
    }
    return !input.blank && (!placeMade(input) || offsets)
}

/** The key of the size drawn for the constraint at [index]. */
internal fun sizeKey(index: Int) = "Size ${index + 1}"

/** The key of the size on the model that [input] types: an offset's is shown once for its whole chain. */
private fun keyOf(input: MadeInput) = sizeKey(offsetChain(input.made.from, input.made.index).first())

/** [driven] without the size being typed for what was just made, and that size, where the field to type it in stands. */
internal fun Session.typedApart(driven: List<DrivenSize>): Pair<List<DrivenSize>, Annotation?> {
    val mode = view.sketch
    val input = mode.madeInput ?: return driven to null
    val key = keyOf(input)
    val (typed, others) = driven.partition { it.key == key }
    val place = typed.firstOrNull()?.annotation
        ?: mode.pointer?.let { Annotation.Note(lifted(input.made.solved.frame, it), input.text) }
        ?: Annotation.Note(input.made.solved.frame.origin, input.text)
    return others to place
}
