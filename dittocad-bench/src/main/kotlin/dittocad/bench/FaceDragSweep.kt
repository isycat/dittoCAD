package dittocad.bench

import dittocad.exchange.fileText
import dittocad.kernel.geometry.Plane
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.model.document.Document
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.document.locatingFace
import dittocad.model.document.locationHolderOf
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.levelFor
import dittocad.model.exchange.StepDocuments
import dittocad.numbers.Notation
import java.io.File
import kotlin.math.abs

/**
 * Every face of a STEP file's solids that the app drags as a face (not one a Fillet or Chamfer element holds), dragged
 * out and in along its normal as the app drags it: the file opened as the app opens it, its fillets and chamfers held as
 * elements, the face's location set, and the part evaluated. A drag counts as made where the evaluation finds no more
 * problems than the part had, and a flat face lies as far from where it was as it was dragged. One line of a table a
 * drag, as [FaceMoveSweep] writes, by tools/face-sweep.sh --how drag.
 *
 * Args: the table to write, the STEP file, the share `i/n`, the distances in millimetres separated by commas, the
 * milliseconds an evaluation may take before it is dropped and written as over, then optionally a part of a part's name
 * and the end of a face's name to sweep only those.
 */
fun main(args: Array<String>) {
    val sweep = SweepArgs(args)
    val named = args.getOrNull(DRAG_PART_ARG).orEmpty()
    val only = args.getOrNull(DRAG_FACE_ARG).orEmpty()
    val opened = StepDocuments.read(fileText(File(sweep.path).readBytes()), File(sweep.path).name)
    val evaluator = opened.solids ?: Evaluator()
    val document = opened.document
    // A linked copy of a part is dragged through its source: each part that reads a file of its own once.
    val parts = document.parts.asSequence().filter { part ->
        named in part.name && part.features.any { (it.definition as? ImportedFeature)?.fromFile == true }
    }
    val drags = parts.flatMap { part ->
        val base = evaluator.evaluate(document, part.id)
        base.bodies.values.asSequence().map { it.laidOut() }.flatMap { body ->
            body.faces.asSequence().filter { it.name !in base.heldBlends && it.name.value.endsWith(only) }.flatMap { face ->
                sweep.distances.asSequence().map { distance ->
                    { FaceDrag(document, part, base, body, face, distance).made(evaluator, sweep.limit) }
                }
            }
        }
    }
    sweep.write(DRAG_HEADER, drags)
}

/** One drag of [face] of [body], a body of [part] evaluated as [base], by [distance] along its normal. */
private class FaceDrag(
    val document: Document,
    val part: Part,
    val base: Evaluation,
    val body: Body,
    val face: Face,
    val distance: Double,
) {
    private val at = face.edges.firstOrNull()?.midpoint ?: face.bounds.center
    private val normal = normalOf(face)

    /** The drag's line: made, refused or over, and why. */
    fun made(evaluator: Evaluator, limit: Long): String {
        val reference = FaceReference(face.name.value)
        val by = normal * distance
        val location = FaceLocation(reference, listOf(by.x, by.y, by.z).map { "$it mm" })
        val scope = part.locationHolderOf(reference)?.element ?: part.levelFor(FaceMoveFeature(reference, "0 mm"), null, base)
        val moved = document.updatingPart(part.id) { it.locatingFace(location, scope) }
        val start = System.nanoTime()
        val deadline = start + limit * NANOS_A_MILLI
        val evaluated = runCatching {
            evaluator.evaluate(moved, part.id, false, Notation.DEFAULT) { System.nanoTime() > deadline }
        }
        val ms = (System.nanoTime() - start) / NANOS_A_MILLI
        val (result, why) = evaluated.fold({ it?.let(::judged) ?: ("OVER" to "") }, { "FAULT" to it.toString() })
        return listOf(
            part.name,
            face.name.value,
            face.surface::class.simpleName,
            distance,
            result,
            ms,
            why.replace('\t', ' ').replace('\n', ' '),
        )
            .joinToString("\t")
    }

    /** Whether [after] holds the drag: no new problem, and a flat face where it was dragged to. */
    private fun judged(after: Evaluation): Pair<String, String> {
        val new = after.problems.filter { problem -> base.problems.none { it.said == problem.said } }
        val now = after.bodies.values.firstNotNullOfOrNull { it.laidOut().faceNamed(face.name) }
        return when {
            new.isNotEmpty() -> "NO" to new.joinToString("; ") { it.said.toString() }
            face.surface !is Plane -> "OK" to ""
            // Dragged past the material beside it, as a notch's wall dragged across the notch fills it, the face is
            // gone from a sound solid: made.
            now == null -> "OK" to "the face is gone, the solid sound"
            (now.surface as? Plane)?.let { abs(it.signedDistance(at + normal * distance)) <= LOOSEST_FIT } == true -> "OK" to ""
            else -> "WRONG" to "the face does not lie where it was dragged"
        }
    }
}

private const val DRAG_HEADER = "part\tface\tsurface\tdistance\tresult\tms\twhy"

private const val DRAG_PART_ARG = 5

private const val DRAG_FACE_ARG = 6
