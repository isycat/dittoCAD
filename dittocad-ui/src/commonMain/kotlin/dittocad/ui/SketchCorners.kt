package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.code.units.Dimension
import dittocad.kernel.math.Vec2
import dittocad.model.document.SketchDefinition
import dittocad.model.evaluation.SolvedSketch

internal fun Session.chooseSketchTool(tool: SketchTool) {
    val mode = view.sketch
    mode.choose(tool)
    if (mode.tool != SketchTool.FILLET && mode.tool != SketchTool.CHAMFER) return
    val sketch = sketchOf(this, mode.feature) ?: return
    val solved = evaluation.sketches[mode.feature] ?: return
    mode.corners = SketchCorners(this, sketch, solved)
    mode.picked = emptyList()
}

internal class SketchCorners(private val session: Session, private val sketch: SketchDefinition, private val solved: SolvedSketch) {
    private val mode = session.view.sketch
    private val initial = CornerPicks(sketch, solved, mode)
    var first by mutableStateOf(initial.first)
        private set
    var selected by mutableStateOf(initial.corners)
        private set
    var proposed by mutableStateOf<CornerCut?>(null)
        private set
    var lit by mutableStateOf<FilletCorner?>(null)
    var warning by mutableStateOf(initial.warning)
        private set
    private var typed by mutableStateOf<String?>(null)
    val written get() = typed ?: selected.minOfOrNull { it.starting(mode.tool) }?.let(::startingSize).orEmpty()
    private val read = expressionCheck(session.evaluation.parameters.inScope, Dimension.LENGTH)
    var cuts by mutableStateOf(cutsAt(written).orEmpty())
        private set
    val applies get() = cuts.isNotEmpty() && cuts.size == selected.size && cutsAt(written) != null

    private fun cutsAt(text: String): List<CornerCut>? {
        val size = (read(text) as? FieldCheck.Valid)?.value?.value?.takeIf { it.isFinite() && it > 0 } ?: return null
        return selected.map { it.cut(mode.tool, size) ?: return null }.takeIf { it.compatible() }
    }

    fun check(text: String): FieldCheck = when (val answer = read(text)) {
        is FieldCheck.Invalid -> answer
        is FieldCheck.Valid -> if (cutsAt(text) == null) FieldCheck.Invalid(Language.spoken.sizeDoesNotFit()) else answer
    }

    fun size(text: String) {
        typed = (read(text) as? FieldCheck.Valid)?.definition ?: text
        cutsAt(text)?.let { cuts = it }
    }

    fun shape(tool: SketchTool) {
        mode.use(tool)
        mode.corners = this
        proposed = null
        cuts = cutsAt(written).orEmpty()
    }

    fun remove(corner: FilletCorner? = null) {
        first = null
        lit = null
        warning = null
        proposed = null
        selected = if (corner == null) emptyList() else selected - corner
        cuts = cutsAt(written).orEmpty()
    }

    fun hover(item: SketchItem?, at: Vec2?) {
        val point = (item as? SketchItem.Point)?.id
        val candidate = when {
            point != null -> FilletCorner.at(sketch, solved, point)
            item is SketchItem.Curve -> sketch.cornerLine(solved, item.id, at)?.let { first?.meeting(it) }
            else -> null
        }
        proposed = candidate?.takeUnless { corner -> selected.any { it.pair == corner.pair } }?.let { corner ->
            val start = corner.starting(mode.tool)
            val size = (read(written) as? FieldCheck.Valid)?.value?.value
            corner.cut(mode.tool, if (typed == null) minOf(start, size ?: start) else size ?: start)
        }
    }

    fun pick(item: SketchItem?, at: Vec2?) {
        proposed = null
        warning = null
        when (item) {
            is SketchItem.Point -> FilletCorner.at(sketch, solved, item.id)?.let(::toggle)
            is SketchItem.Curve -> sketch.cornerLine(solved, item.id, at)?.let(::pair)
            else -> Unit
        }
    }

    private fun pair(next: CornerLine) {
        val previous = first
        when {
            previous == null -> first = next
            previous.line.id == next.line.id -> first = null
            else -> previous.meeting(next)?.let(::toggle) ?: run { warning = Language.spoken.linesDoNotMeet() }
        }
    }

    private fun toggle(corner: FilletCorner) {
        first = null
        selected.firstOrNull { it.pair == corner.pair }?.let { return remove(it) }
        val before = selected
        selected = before + corner
        val next = cutsAt(written)
        if (next == null) {
            selected = before
            warning = Language.spoken.sizeDoesNotFit()
        } else {
            cuts = next
        }
    }

    fun apply() {
        val feature = mode.feature ?: return
        if (!applies || sketchOf(session, feature) !== sketch) return
        val ready = cuts
        val value = written
        val construction = mode.construction
        mode.stopTool()
        session.editSketch(feature) { it.withCorners(ready, value, construction) }
    }
}

private class CornerPicks(sketch: SketchDefinition, solved: SolvedSketch, mode: SketchMode) {
    private val picked = mode.picked
    private val lines = picked.filterIsInstance<SketchItem.Curve>().mapNotNull { sketch.cornerLine(solved, it.id, mode.pickedAt[it.id]) }
    private val points = picked.filterIsInstance<SketchItem.Point>().mapNotNull { FilletCorner.at(sketch, solved, it.id) }
    private val pairs = if (lines.size == 2) {
        listOfNotNull(lines.first().meeting(lines.last()))
    } else {
        lines.flatMap { line -> line.line.points.map { it to line } }
            .groupBy({ it.first }, { it.second }).values.mapNotNull { at ->
                if (at.size == 2) at.first().meeting(at.last()) else null
            }
    }
    private val parallel = lines.size == 2 && pairs.isEmpty()
    val first: CornerLine? = if (parallel) lines.first() else lines.singleOrNull()
    val warning = if (parallel) Language.spoken.linesDoNotMeet() else null
    val corners = (points + pairs).distinctBy { it.pair }
}
