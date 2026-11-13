package dittocad.bench

import dittocad.drawing.DrawingEvaluator
import dittocad.drawing.DrawingWork
import dittocad.drawing.DrawnDrawing
import dittocad.drawing.StandardSheet
import dittocad.exchange.fileText
import dittocad.kernel.math.Aabb
import dittocad.model.document.Drawing
import dittocad.model.document.DrawingId
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import java.io.File

/** One making of a drawing: what it was, how long it took on the clock, the work it did, counted, and what it drew. */
private data class Drawn(val what: String, val millis: Double, val work: DrawingWork, val drawn: DrawnDrawing)

/**
 * The work of drawing one STEP file's first part, counted, as the app draws it: its front, top, side and isometric views
 * laid out as a new drawing lays them out, made; made again with nothing changed; and made again after its first solid
 * is moved [moved] across. The counts are the measure; the times are this machine's, as busy as it was.
 */
internal fun stepDrawingReport(path: String, moved: String): String {
    val file = File(path)
    val part = StepDocuments.read(fileText(file.readBytes()), file.name).document.parts.first()
    val evaluator = Evaluator()
    lateinit var before: Evaluation
    val evaluated = once("evaluate") { before = evaluator.evaluate(part) }
    val box = before.bodies.values.filterNot { it.isEmpty }.map { it.bounds }.reduceOrNull(Aabb::union)
        ?: return "# ${file.nameWithoutExtension}\n\nIts first part has no volumes to draw.\n"
    val drawing = StandardSheet.laidOut(Drawing(DrawingId("D1"), file.nameWithoutExtension, part.id), box)
    val drawings = DrawingEvaluator()
    fun drawn(what: String, evaluation: Evaluation): Drawn {
        val start = drawings.work
        lateinit var made: DrawnDrawing
        val timing = once(what) { made = drawings.evaluate(drawing, evaluation) }
        return Drawn(what, timing.medianMillis, drawings.work - start, made)
    }
    val runs = listOf(
        drawn("made", before),
        drawn("made again, nothing changed", before),
        drawn("made again, its first solid moved $moved across", evaluator.evaluate(movedFirst(part, moved))),
    )
    return buildString {
        appendLine("# ${file.nameWithoutExtension}")
        appendLine()
        val bodies = before.bodies.values.count { !it.isEmpty }
        appendLine("$bodies bodies, evaluated in ${"%.0f".format(evaluated.medianMillis)} ms; ${drawing.views.size} views.")
        appendLine()
        appendLine(
            "| Drawing | ms | Meshed | Views projected | Bodies redone | Looks | Face tests | Crossing pairs | Unsettled | Lines | Problems |",
        )
        appendLine("|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|")
        runs.forEach { (what, millis, work, made) ->
            val counts = listOf(work.meshed, work.projected, work.redone, work.looks, work.tests, work.asked, work.unsettled)
            val lines = made.views.sumOf { it.lines.size }
            appendLine("| $what | ${"%.0f".format(millis)} | ${counts.joinToString(" | ")} | $lines | ${made.problems.size} |")
        }
    }
}

/** [part] with its first imported solid moved [by] along x. */
private fun movedFirst(part: Part, by: String): Part {
    val first = part.features.firstOrNull { it.definition is ImportedFeature } ?: return part
    return part.updating(first.id) { feature ->
        val imported = feature.definition as ImportedFeature
        feature.copy(definition = imported.copy(origin = listOf(by) + imported.origin.drop(1)))
    }
}
