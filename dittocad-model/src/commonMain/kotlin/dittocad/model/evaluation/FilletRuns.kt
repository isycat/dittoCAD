package dittocad.model.evaluation

import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.endToEndRun
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.over
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.Part

/**
 * The run of one fillet of a file's solid, end to end ([Rounds.endToEndRun]), that Fillet element [holder] holds among others: the
 * [edges] it rounds, and the edges [left] to [holder], which names [whole], without it. Given a size of its own, the run
 * is a Fillet element as [holder] is (Model: closed kinds), and [holder] keeps the rest ([withRunSized]).
 */
data class FilletRun(val holder: FeatureId, val edges: List<EdgeReference>, val left: List<EdgeReference>, val whole: List<EdgeReference>)

/**
 * The runs among the fillets of files' solids that [row], a Fillet element beside the [others] of its part, holds as those
 * [files] state them ([held]).
 */
class FilletRuns internal constructor(
    private val row: BlendFeature,
    private val others: List<BlendFeature>,
    private val files: List<FileSolid>,
    private val held: (FileSolid) -> List<HeldBlend>,
) {
    /**
     * The run of the fillet [face], or the runs that meet at it where it is a ball between fillets; null where
     * that is all [holder], whose definition this row is, holds, or it holds no such fillet: then its own size is the fillet's.
     */
    internal fun of(holder: FeatureId, face: Face): FilletRun? {
        if (!row.isPlainFillet) return null
        val (file, own) = files.firstNotNullOfOrNull { file ->
            (face.origins + face.name).firstNotNullOfOrNull(file::fileFace)?.let { file to it }
        } ?: return null
        val filed = file.solid.body
        val tolerance = Tolerance.DEFAULT.over(filed)
        val stated = held(file).flatMapTo(LinkedHashSet()) { it.faces }
        if (own !in stated) return null
        val fillets = stated.mapNotNull { name -> Rounds.roundOf(filed, name, tolerance)?.let { BlendPiece(it.face, it.sides) } }
        val run = runFrom(filed, own, fillets, tolerance)
        val (taken, rest) = fillets.partition { it.face in run }
        if (taken.isEmpty() || rest.isEmpty()) return null
        val edges = { pieces: List<BlendPiece> -> pieces.flatMap { file.edgesOf(it, fillets) }.distinct() }
        val elsewhere = row.edges.filterNot { edge -> edge.unscopedBy(file.scope).let { own -> fillets.any { it.lies(own) } } }
        // Two of a file's chains can share fillets: those another element names and this one does not stay that one's.
        val kept = edges(rest).filter { edge -> names(row, edge) || others.none { names(it, edge) } }
        return FilletRun(holder, edges(taken), kept + elsewhere, row.edges)
    }

    private fun names(row: BlendFeature, edge: EdgeReference): Boolean =
        row.edges.any { it.joins(FaceName(edge.first.value), FaceName(edge.second.value)) }

    /** The fillets the run of [face] takes in: from it, or from each of [fillets] beside it where it is a ball. */
    private fun runFrom(body: Body, face: FaceName, fillets: List<BlendPiece>, tolerance: Tolerance): Set<FaceName> {
        val own = fillets.mapTo(LinkedHashSet()) { it.face }
        val beside by lazy { body.faceCalled(face)?.let(body::facesBeside).orEmpty().map { it.name } }
        val from = if (face in own) listOf(face) else beside.filter { it in own }
        return from.flatMapTo(LinkedHashSet()) { Rounds.endToEndRun(body, it, tolerance, fitted = true) }
    }
}

/** The faces of files' solids blend row [row] holds as the files made them ([Evaluation.heldBlends]). */
fun Evaluation.heldBy(row: FeatureId): Set<FaceName> = (outcomes[row] as? FeatureOutcome.Done)?.held?.keys.orEmpty()

/** The run of the fillet [face] of a file's solid that a Fillet element holds among others ([FilletRuns.of]). */
fun Evaluation.filletRunOf(face: Face): FilletRun? =
    heldBlends[face.name]?.let { (outcomes[it] as? FeatureOutcome.Done)?.runs?.of(it, face) }

/** This part with [run] made [size]: a Fillet element of its own after the one that held it, which keeps the rest. */
fun Part.withRunSized(run: FilletRun, size: String): Pair<Part, FeatureId> {
    val own = features.firstOrNull { (it.definition as? BlendFeature)?.edges == run.edges }
    if (own != null) return updating(own.id) { it.copy(definition = (it.definition as BlendFeature).copy(size = size)) } to own.id
    val holder = feature(run.holder)
    val definition = holder.definition as BlendFeature
    // Where another of its runs was taken out since, the holder keeps what neither took.
    val left = if (definition.edges == run.whole) run.left else definition.edges - run.edges.toSet()
    val (added, id) = updating(run.holder) { it.copy(definition = definition.copy(edges = left)) }
        .adding(
            freeName("Fillet", features.map { it.name }),
            definition.copy(edges = run.edges, size = size),
            holder.priority,
            holder.element,
        )
    return added.updating(id) { it.standingAs(holder) } to id
}

/** Whether it is a fillet of picked edges alone, of one size: what a run can be taken out of. */
private val BlendFeature.isPlainFillet: Boolean
    get() = shape == BlendShape.FILLET && chains.isEmpty() && forks.isEmpty() && faces.isEmpty() && bodies.isEmpty()

/** The face of this file's solid that [name] is on the part; null where it is none of them. */
private fun FileSolid.fileFace(name: FaceName): FaceName? =
    if (name.value.startsWith(scope)) solid.body.faceCalled(FaceName(name.value.removePrefix(scope)))?.name else null

/** The edges, named on the part, that [piece] rounds: near a point on it where another of [fillets] lies between the same faces. */
private fun FileSolid.edgesOf(piece: BlendPiece, fillets: List<BlendPiece>): List<EdgeReference> = piece.sides.pairs().map { (a, b) ->
    val shared = fillets.any { it.face != piece.face && it.lies(a, b) }
    EdgeReference(FaceReference(scope + a.value), FaceReference(scope + b.value), if (shared) piece.pointOn(solid.body) else null)
}

internal fun EdgeReference.unscopedBy(scope: String): EdgeReference =
    copy(first = FaceReference(first.value.removePrefix(scope)), second = FaceReference(second.value.removePrefix(scope)))
