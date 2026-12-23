package dittocad.bench

import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.whileStillWanted
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.model.document.BlendFeature
import dittocad.model.document.Document
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.filletRunOf
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.withRunSized
import dittocad.numbers.Notation

/**
 * One fillet case of a corpus, as the app does it, on [face] of [body], a body of [part] evaluated as [base]: a Fillet
 * element put on the edge between [face] and the case's other face ([FaceMoveCorpus.CREATE]), the Fillet element holding
 * [face] given the case's radius ([FaceMoveCorpus.RESIZE]), or [face] deleted from the solid read from the file, the gap
 * healed, as Delete on a picked face does ([FaceMoveCorpus.REMOVE]). Made where the evaluation finds no more problems
 * than the part had.
 */
internal class FilletOp(
    val document: Document,
    val part: Part,
    val base: Evaluation,
    val body: Body,
    val face: Face,
    val case: FaceMoveCorpus.Case,
) {
    /** The case made and judged, with the volume of [body] before and of the body after where it was made. */
    fun outcome(evaluator: Evaluator, limit: Long): DragOutcome {
        val changed = changed() ?: return DragOutcome(NO, 0, refusal(), null)
        val start = System.nanoTime()
        val deadline = start + limit * NANOS_A_MILLI
        val next = document.updatingPart(part.id) { changed }
        val evaluated = runCatching { evaluator.evaluate(next, part.id, false, Notation.DEFAULT) { System.nanoTime() > deadline } }
        val ms = (System.nanoTime() - start) / NANOS_A_MILLI
        return evaluated.fold(
            { after -> after?.let { judged(it, ms, limit) } ?: DragOutcome("OVER", ms, "", null) },
            { DragOutcome("FAULT", ms, it.toString(), null) },
        )
    }

    /** The part with the case's change; null where the app has nothing to change, as a face no Fillet element holds. */
    private fun changed(): Part? = when (case.op) {
        FaceMoveCorpus.CREATE -> case.other?.let { other ->
            val edge = EdgeReference(FaceReference(face.name.value), FaceReference(other), case.near)
            part.adding(FILLET, BlendFeature(listOf(edge), "${case.by} mm")).first
        }
        FaceMoveCorpus.RESIZE -> resized()
        FaceMoveCorpus.REMOVE -> removed()
        else -> null
    }

    /** The part with the smooth run of the fillet [face] given the case's radius, as the app sizes a picked fillet. */
    private fun resized(): Part? {
        val held = base.heldBlends[face.name]?.let(part::featureOrNull) ?: return null
        val blend = held.definition as? BlendFeature ?: return null
        val size = "${case.by} mm"
        base.filletRunOf(face)?.let { return part.withRunSized(it, size).first }
        val sized = held.copy(definition = blend.copy(size = size))
        return part.copy(features = part.features.map { if (it.id == held.id) sized else it })
    }

    /** The part with [face] deleted from the solid read from the file that makes it. */
    private fun removed(): Part? {
        val maker = part.featureOrNull(makerOf(face.name)) ?: return null
        if ((maker.definition as? ImportedFeature)?.fromFile != true) return null
        return part.adding(DELETED_FACES, FaceDeleteFeature(listOf(FaceReference(face.name.value))), element = maker.element).first
    }

    private fun refusal(): String = when (case.op) {
        FaceMoveCorpus.RESIZE -> NOT_HELD
        FaceMoveCorpus.CREATE -> "the case names no second face"
        else -> "no solid read from a file makes the face"
    }

    /** The case judged: the solid's volume before and after is measured within [limit] too, and said unmeasured past it. */
    private fun judged(after: Evaluation, ms: Long, limit: Long): DragOutcome {
        val new = after.problems.filter { problem -> base.problems.none { it.said == problem.said } }
        if (new.isNotEmpty()) return DragOutcome(NO, ms, new.joinToString("; ") { it.said.toString() }, null)
        val bodyAfter = after.bodies.values.singleOrNull()?.laidOut()
        val deadline = System.nanoTime() + limit * NANOS_A_MILLI
        val measured = bodyAfter?.let {
            runCatching {
                whileStillWanted({ System.nanoTime() < deadline }) { MassProperties.of(body).volume to MassProperties.of(it).volume }
            }
        }
        val unmeasured = measured?.exceptionOrNull()?.let { "$UNMEASURED: $it" }.orEmpty()
        return DragOutcome("OK", ms, unmeasured, measured?.getOrNull())
    }
}

/** Why a resize is refused where no Fillet element holds the face: the app sees no fillet there to resize. */
internal const val NOT_HELD = "no Fillet element holds the face"

private const val NO = "NO"

private const val FILLET = "Fillet"

private const val DELETED_FACES = "deleted faces"
