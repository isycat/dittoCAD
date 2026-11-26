package dittocad.model.evaluation

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.ChamferMoves
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Rounds
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.over
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import kotlin.math.abs

/**
 * A blend of a file's solid a row holds ([heldBlendsOf]): its [faces] on the body, and the size the file made it,
 * [size], a chamfer's [second] distance, and the faces either side of it, [sides].
 */
internal class HeldBlend(val faces: Set<FaceName>, val size: Double, val second: Double, val sides: Pair<Set<FaceName>, Set<FaceName>>) {
    /** Whether it lies between [a] and [b], one on each side: a corner's round beside both, between two others, does not. */
    fun lies(a: FaceName, b: FaceName): Boolean = (a in sides.first && b in sides.second) || (b in sides.first && a in sides.second)
}

/**
 * The blends of [body] that [definition] holds: where two faces an edge of it names meet across faces that lie between
 * them, beside both, a fillet's round or a chamfer's cut of the row's kind, as a file's solid has its blends
 * ([withBlendsAsFeatures]), whether or not the two also meet in an edge past where the blend ends. Read from those faces
 * and their neighbours alone, never the whole solid.
 */
internal fun heldBlendsOf(definition: BlendFeature, body: Body, tolerance: Tolerance): List<HeldBlend> {
    val beside = { face: Face -> body.facesBeside(face) }
    return definition.edgesNamed.flatMap { edge ->
        val (a, b) = FaceName(edge.first.value) to FaceName(edge.second.value)
        val (first, second) = body.facesCalled(a) to body.facesCalled(b)
        // The two faces may meet as well elsewhere, past where the file's blend ends: that edge the file left sharp.
        if (first.isEmpty() || second.isEmpty()) return@flatMap emptyList()
        val between = first.flatMapTo(HashSet(), beside).intersect(second.flatMapTo(HashSet(), beside))
        between.mapNotNull { face -> heldAt(definition.shape, body, face, tolerance)?.takeIf { it.lies(a, b) } }
    }.distinctBy { it.faces }
}

/** The blend of the row's [shape] whose face is [face], with the size the file made it; null where it is no such blend. */
private fun heldAt(shape: BlendShape, body: Body, face: Face, tolerance: Tolerance): HeldBlend? = when (shape) {
    BlendShape.FILLET -> Rounds.roundOf(body, face.name, tolerance)?.let { round ->
        HeldBlend(round.chain + round.face, round.radius, round.radius, round.sides)
    }
    BlendShape.CHAMFER -> ChamferMoves.chamferOf(body, face.name, tolerance)?.let { cut ->
        HeldBlend(cut.faces, cut.distances.first, cut.distances.second, cut.first to cut.second)
    }
}

/**
 * The blends a row, [definition], holds on each volume it is asked of ([heldBlendsOf]), read once for the row however
 * often its evaluation asks: each read from the faces the row names, never the whole volume.
 */
internal class HeldBlends(private val definition: BlendFeature, private val tolerance: Tolerance) {
    private val read = HashMap<Body, List<HeldBlend>>()

    /** The blends the row holds on [body]. */
    fun of(body: Body): List<HeldBlend> = read.getOrPut(body) { heldBlendsOf(definition, body, tolerance) }

    /**
     * [body] with the blends the row holds that it makes at another [size] and [second] than the file did taken off,
     * sharp again there, so the row makes them anew at its own size as it makes one on a sharp edge; [body] itself where
     * none differs. A size within the solid's fit of the file's is the file's.
     */
    fun offWhereResized(body: Body, size: Double, second: Double): Outcome<Body> {
        val near = maxOf(TOUCHING, body.fit)
        val resized = of(body).filter { abs(it.size - size) > near || abs(it.second - second) > near }
        if (resized.isEmpty()) return Outcome.Done(body)
        return takenOff(definition.shape, body, resized.flatMapTo(HashSet()) { it.faces }, tolerance)
    }
}

/** [body] with the blends of [shape] on [faces] taken off, sharp where they were. */
private fun takenOff(shape: BlendShape, body: Body, faces: Set<FaceName>, tolerance: Tolerance): Outcome<Body> = when (shape) {
    BlendShape.FILLET -> Rounds.remove(body, faces, tolerance)
    BlendShape.CHAMFER -> Heals.deleteFaces(body, faces, tolerance)
}

/**
 * This part with the blends the rows [gone] hold on solids read from files ([heldBlendsOf]) taken off those solids as
 * the files are stored, sharp where they were, so deleting a blend's row deletes the blend, as deleting one made here
 * does; the rows themselves stay, for the delete to take. The work is done here, once, as the rows are deleted, and only
 * on the faces each row names. Where it cannot be done, the part as it was and why, on the row that could not.
 */
fun Part.withHeldBlendsOff(gone: Set<FeatureId>, evaluator: Evaluator = Evaluator()): Pair<Part, Problem?> {
    val rows = features.filter { it.id in gone && it.definition is BlendFeature }
    var at = this
    for (row in rows) {
        when (val off = at.withOff(row.definition as BlendFeature, evaluator)) {
            is Outcome.Done -> at = off.value
            is Outcome.Failed -> return this to problemOf(off.failure).copy(feature = row.id)
        }
    }
    return at to null
}

/** Whether deleting the rows [gone] has blends of a file's solid to take off ([withHeldBlendsOff]): a blend among them, and a solid read from a file. */
fun Part.holdsFileBlends(gone: Set<FeatureId>): Boolean = features.any { it.id in gone && it.definition is BlendFeature } &&
    features.any { (it.definition as? ImportedFeature)?.fromFile == true }

/** This part with the blends [row] holds taken off each solid read from a file, that file written again without them. */
private fun Part.withOff(row: BlendFeature, evaluator: Evaluator): Outcome<Part> =
    features.filter { (it.definition as? ImportedFeature)?.let { read -> read.fromFile && read.placing != null } == true }
        .fold<Feature, Outcome<Part>>(Outcome.Done(this)) { at, solid ->
            val part = (at as? Outcome.Done)?.value ?: return@fold at
            val read = solid.definition as ImportedFeature
            val scope = "${solid.id.value}/"
            val own = row.edgesNamed.filter { it.first.value.startsWith(scope) && it.second.value.startsWith(scope) }
            if (own.isEmpty()) return@fold at
            val file = runCatching { evaluator.solidsOf(part, read.step) }.getOrNull()?.singleOrNull() ?: return@fold at
            val tolerance = Tolerance.DEFAULT.over(file.body)
            val held = heldBlendsOf(row.unscoped(scope), file.body, tolerance).flatMapTo(HashSet()) { it.faces }
            if (held.isEmpty()) return@fold at
            val off = takenOff(row.shape, file.body, held, tolerance).orElse {
                part.withNeighboursOff(row, scope, file.body, held, tolerance)?.let { bare -> takenOff(row.shape, bare, held, tolerance) }
            }
            when (off) {
                is Outcome.Failed -> Outcome.Failed(off.failure.scoped(scope))
                is Outcome.Done -> {
                    val kept = off.value.faces.mapTo(HashSet()) { it.name }
                    val solids =
                        listOf(StepSolid(file.name, off.value, file.colour, file.faceColours.filterKeys { it in kept }, file.accuracy))
                    Outcome.Done(
                        part.updating(solid.id) {
                            it.copy(definition = read.copy(step = StepExport.write(file.name, solids, "")))
                        },
                    )
                }
            }
        }

/** This row with only its edges on the solid under [scope], named as the solid names its faces. */
private fun BlendFeature.unscoped(scope: String): BlendFeature {
    val unscope = { face: FaceReference -> FaceReference(face.value.removePrefix(scope)) }
    val own = edgesNamed.filter { it.first.value.startsWith(scope) && it.second.value.startsWith(scope) }
    return copy(edges = own.map { EdgeReference(unscope(it.first), unscope(it.second)) }, chains = emptyList())
}

/**
 * [body] with the blends other rows of this part hold that touch [faces], the blend [row] holds, taken off first, sharp
 * where they were: their rows make them again on the edges that leaves, as on any sharp edge. A blend another ends on
 * is taken off as a person would, the one ending on it first. Null where there is none, or one cannot be taken off.
 * Only the faces beside [faces] are looked at.
 */
private fun Part.withNeighboursOff(row: BlendFeature, scope: String, body: Body, faces: Set<FaceName>, tolerance: Tolerance): Body? {
    val byName = body.faces.associateBy { it.name }
    val beside = faces.flatMapTo(HashSet()) { name -> byName[name]?.let(body::facesBeside).orEmpty().map { it.name } } - faces
    if (beside.isEmpty()) return null
    val touching = features.mapNotNull { it.definition as? BlendFeature }.filter { it != row }.flatMap { other ->
        heldBlendsOf(other.unscoped(scope), body, tolerance).filter { held -> held.faces.any { it in beside } }.map {
            other.shape to
                it.faces
        }
    }
    if (touching.isEmpty()) return null
    return touching.fold<Pair<BlendShape, Set<FaceName>>, Body?>(body) { at, (shape, held) ->
        at?.let { (takenOff(shape, it, held, tolerance) as? Outcome.Done)?.value }
    }
}

/** This outcome where it is done; else what [instead] gives, where that is done; else this failure. */
private fun Outcome<Body>.orElse(instead: () -> Outcome<Body>?): Outcome<Body> =
    if (this is Outcome.Failed) instead()?.takeIf { it is Outcome.Done } ?: this else this

/** This failure about a file's solid with its faces named as the part names them, under [scope]. */
private fun Failure.scoped(scope: String): Failure = copy(faces = faces.map { FaceName(scope + it.value) })
