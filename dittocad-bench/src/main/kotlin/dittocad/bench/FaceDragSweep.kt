package dittocad.bench

import dittocad.exchange.fileText
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.ChamferMoves
import dittocad.kernel.geometry.Plane
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.interiorPoints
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
import dittocad.model.evaluation.Joining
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

/** What one drag came to: made (OK), refused (NO), made in the wrong place (WRONG), stopped (OVER) or thrown (FAULT). */
internal data class DragOutcome(val result: String, val ms: Long, val why: String, val volumes: Pair<Double, Double>?)

/** One drag of [face] of [body], a body of [part] evaluated as [base], by [distance] along its normal. */
internal class FaceDrag(
    val document: Document,
    val part: Part,
    val base: Evaluation,
    val body: Body,
    val face: Face,
    val distance: Double,
) {
    private val at = face.edges.firstOrNull()?.midpoint ?: face.bounds.center
    private val normal = normalOf(face)
    private val inside = face.interiorPoints().firstOrNull()

    /** Whether a face beside the one dragged is a chamfer the part holds: it rides along keeping its size. */
    val chamferBeside: Boolean
        get() = body.facesBeside(face).any { it.name in base.heldBlends && ChamferMoves.chamferOf(body, it.name) != null }

    /** The drag made and judged, with the volume of [body] before and of the dragged body after where it was made. */
    fun outcome(evaluator: Evaluator, limit: Long): DragOutcome {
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
        return evaluated.fold(
            { after -> after?.let { judged(it, ms) } ?: DragOutcome("OVER", ms, "", null) },
            { DragOutcome("FAULT", ms, it.toString(), null) },
        )
    }

    /** The drag's line: made, refused or over, and why, one line per placed instance of the part. */
    fun made(evaluator: Evaluator, limit: Long): String {
        val (result, ms, why) = outcome(evaluator, limit)
        // One line per placed instance of the part: itself and each linked copy, the point placed in world millimetres.
        val instances = listOf(part) + document.linkedTo[part.id].orEmpty().mapNotNull { id -> document.parts.firstOrNull { it.id == id } }
        return instances.joinToString("\n") { instance ->
            val world = inside?.let { Joining.placementOf(document, instance.id).point(it) }
            listOf(
                instance.name,
                face.name.value,
                face.surface::class.simpleName,
                distance,
                result,
                ms,
                why.replace('\t', ' ').replace('\n', ' '),
                world?.x ?: "",
                world?.y ?: "",
                world?.z ?: "",
            )
                .joinToString("\t")
        }
    }

    /** Whether [after] holds the drag: no new problem, and a flat face where it was dragged to. */
    private fun judged(after: Evaluation, ms: Long): DragOutcome {
        val new = after.problems.filter { problem -> base.problems.none { it.said == problem.said } }
        val bodyAfter = after.bodies.values.map { it.laidOut() }.firstOrNull { it.faceNamed(face.name) != null }
            ?: after.bodies.values.singleOrNull()?.laidOut()
        val now = bodyAfter?.faceNamed(face.name)
        // A volume that cannot be measured is a fault of the solid made, kept with the drag rather than ending the run.
        val measured = bodyAfter?.let { runCatching { MassProperties.of(body).volume to MassProperties.of(it).volume } }
        val volumes = measured?.getOrNull()
        val unmeasured = measured?.exceptionOrNull()?.let { "$UNMEASURED: $it" }
        val (result, why) = when {
            new.isNotEmpty() -> "NO" to new.joinToString("; ") { it.said.toString() }
            face.surface !is Plane -> "OK" to ""
            // Dragged past the material beside it, as a notch's wall dragged across the notch fills it, the face is
            // gone from a sound solid: made.
            now == null -> "OK" to "the face is gone, the solid sound"
            (now.surface as? Plane)?.let { abs(it.signedDistance(at + normal * distance)) <= LOOSEST_FIT } == true -> "OK" to ""
            else -> "WRONG" to "the face does not lie where it was dragged"
        }
        return DragOutcome(result, ms, listOfNotNull(why.ifEmpty { null }, unmeasured).joinToString("; "), volumes)
    }
}

/** How a drag's why starts where the volume of the solid made could not be measured. */
internal const val UNMEASURED = "its volume could not be measured"

private const val DRAG_HEADER = "part\tface\tsurface\tdistance\tresult\tms\twhy\tpx\tpy\tpz"

private const val DRAG_PART_ARG = 5

private const val DRAG_FACE_ARG = 6
