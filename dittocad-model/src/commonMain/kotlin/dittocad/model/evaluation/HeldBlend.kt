package dittocad.model.evaluation

import dittocad.exchange.archive.PackedText
import dittocad.exchange.step.ImportedSolid
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.ChamferMoves
import dittocad.kernel.construct.FullRounds
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.facesReadAsRound
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.keptOrCarried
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

    /** Each of its faces on [body] with a face of each side beside it, the two it blends there. */
    fun besides(body: Body): List<Pair<FaceName, Pair<FaceName, FaceName>>> = faces.mapNotNull { name ->
        val beside = body.faceCalled(name)?.let { face -> body.facesBeside(face).map { it.name } }.orEmpty()
        val first = beside.firstOrNull { it in sides.first } ?: sides.first.firstOrNull()
        val second = beside.firstOrNull { it in sides.second } ?: sides.second.firstOrNull()
        if (first == null || second == null) null else name to (first to second)
    }
}

/** A solid a part's file holds, as the file has it, its faces named on the part under [scope]. */
internal data class FileSolid(val scope: String, val solid: ImportedSolid)

/** The solids this part's files hold, as each file has them ([solidsOf]); a file that cannot be read holds none. */
internal fun Part.fileSolids(solidsOf: (PackedText) -> List<ImportedSolid>): List<FileSolid> = features.flatMap { feature ->
    val read = feature.definition as? ImportedFeature
    if (read == null || !read.fromFile) return@flatMap emptyList()
    runCatching { solidsOf(read.step) }.getOrDefault(emptyList()).map { FileSolid("${feature.id.value}/", it) }
}

/**
 * A row of a part's blends at its [size]: the rows of one part naming the same two faces share the blends between them
 * ([heldBlendsOf]).
 */
internal data class SizedRow(val definition: BlendFeature, val size: Double)

/**
 * The blends of [body] that [definition] holds: where two faces an edge of it names meet across faces that lie between
 * them, beside both, a fillet's round or a chamfer's cut of the row's kind, as a file's solid has its blends
 * ([withBlendsAsFeatures]), whether or not the two also meet in an edge past where the blend ends. Read from those faces
 * and their neighbours alone, never the whole solid. Two faces a file blends in two places, at two sizes, are named by
 * the row of each: the rows of the part naming them, [rows] in the part's order with this one among them, each hold
 * the blend of their own size ([shared]).
 */
internal fun heldBlendsOf(definition: BlendFeature, body: Body, tolerance: Tolerance, rows: List<SizedRow> = emptyList()): List<HeldBlend> {
    val beside = { face: Face -> body.facesBeside(face) }
    // Read at the resolution the body's file is read at, as its blends were found when it was opened
    // ([withBlendsAsFeatures]): what was read of its faces then is what is asked now, and is not read again.
    val fine = tolerance.over(body)
    return definition.edgesNamed.flatMap { edge ->
        val (a, b) = FaceName(edge.first.value) to FaceName(edge.second.value)
        val (first, second) = body.facesCalled(a) to body.facesCalled(b)
        // The two faces may meet as well elsewhere, past where the file's blend ends: that edge the file left sharp.
        if (first.isEmpty() || second.isEmpty()) return@flatMap emptyList()
        // A blend lies between them where it is beside both, though in pieces each beside only one, as a file's round
        // split along its length.
        val (nearFirst, nearSecond) = first.flatMapTo(HashSet(), beside) to second.flatMapTo(HashSet(), beside)
        val (byFirst, bySecond) = nearFirst.mapTo(HashSet()) { it.name } to nearSecond.mapTo(HashSet()) { it.name }
        val blends = (nearFirst + nearSecond).mapNotNull { face ->
            heldAt(definition.shape, body, face, fine)?.takeIf { held ->
                held.lies(a, b) && held.faces.any(byFirst::contains) && held.faces.any(bySecond::contains)
            }
        }.distinctBy { it.faces }
        val naming = rows.filter { row -> row.definition.shape == definition.shape && row.definition.edgesNamed.any { it.joins(a, b) } }
        val own = naming.indexOfFirst { it.definition == definition }.takeIf { it >= 0 }
            ?: naming.indexOfFirst { it.definition.edges == definition.edges }
        if (blends.size < 2 || naming.size < 2 || own < 0) blends else shared(blends, naming, maxOf(TOUCHING, body.fit))[own].orEmpty()
    }.distinctBy { it.faces }
}

/** Whether this edge is named by the faces [a] and [b], either way round. */
private fun EdgeReference.joins(a: FaceName, b: FaceName): Boolean =
    (first.value == a.value && second.value == b.value) || (first.value == b.value && second.value == a.value)

/**
 * [blends] between two faces, each given to one of the [rows] naming them: first one to each row of its size, within
 * [near]; those left, in the order of their sizes, to the rows given none in the order of theirs, so a row resized keeps
 * its own; any left still to the row nearest its size.
 */
private fun shared(blends: List<HeldBlend>, rows: List<SizedRow>, near: Double): Map<Int, List<HeldBlend>> {
    val given = HashMap<Int, MutableList<HeldBlend>>()
    val left = blends.filterNot { blend ->
        val row = rows.indices.firstOrNull { it !in given && abs(rows[it].size - blend.size) <= near }
        if (row != null) given[row] = mutableListOf(blend)
        row != null
    }
    val free = rows.indices.filter { it !in given }.sortedBy { rows[it].size }
    val sorted = left.sortedBy { it.size }
    sorted.zip(free).forEach { (blend, row) -> given[row] = mutableListOf(blend) }
    sorted.drop(free.size).forEach { blend ->
        val row = rows.indices.minBy { abs(rows[it].size - blend.size) }
        given.getOrPut(row) { ArrayList() } += blend
    }
    return given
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
internal class HeldBlends(
    private val definition: BlendFeature,
    private val tolerance: Tolerance,
    private val rows: List<SizedRow> = emptyList(),
    private val files: () -> List<FileSolid> = ::emptyList,
) {
    private val read = HashMap<Body, List<HeldBlend>>()

    /**
     * The blends the row holds on [body], among the [rows] of its part: of the body it stands moved from where a rigid
     * move made it ([Body.standing]), since a blend's faces and sizes move with it. A file's solid placed in many parts
     * is read once, its placed copies' surfaces never moved for it.
     */
    fun of(body: Body): List<HeldBlend> = readOn(body.standing ?: body)

    private fun readOn(body: Body): List<HeldBlend> = read.getOrPut(body) {
        // A fillet's are read from the faces the row names, those beside them and those each round's reading looked
        // at: kept for a body a move made from this one where it made none of them anew ([Body.keptOrCarried]).
        if (definition.shape != BlendShape.FILLET) return@getOrPut heldBlendsOf(definition, body, tolerance, rows)
        body.keptOrCarried(HeldOn(definition, tolerance, rows)) {
            val held = heldBlendsOf(definition, body, tolerance, rows)
            val names = definition.edgesNamed.flatMap { listOf(FaceName(it.first.value), FaceName(it.second.value)) }
            val near = names.flatMap(body::facesCalled).flatMapTo(HashSet()) { body.facesBeside(it) + it }
            val read = near.flatMapTo(HashSet(near)) { facesReadAsRound(it) }
            held to read
        }
    }

    /**
     * The faces, named on the part, of the blends the row holds on the solids its part's [files] hold, as each file has
     * them, that the file made at [size] and [second]: those the row asks at the file's own size, wherever an edit since
     * has moved their faces.
     */
    private fun filedAt(size: Double, second: Double): Set<FaceName> = files().flatMapTo(HashSet()) { (scope, solid) ->
        val own = definition.unscoped(scope)
        if (own.edges.isEmpty()) return@flatMapTo emptyList()
        val near = maxOf(TOUCHING, solid.body.fit)
        HeldBlends(own, tolerance, rows.map { SizedRow(it.definition.unscoped(scope), it.size) }).of(solid.body)
            .filter { abs(it.size - size) <= near && abs(it.second - second) <= near }
            .flatMap { blend -> blend.faces.map { FaceName(scope + it.value) } }
    }

    /**
     * Whether the row holds blends on a solid its part's [files] hold, as the file has it, that [body] was read from: a
     * volume whose faces are named under that solid's scope. A delete of the solid's faces may have taken them off
     * since; the row's edges there are still the file's, sharp where the delete left them.
     */
    fun heldOnFile(body: Body): Boolean = files().any { (scope, solid) ->
        body.faces.any { it.name.value.startsWith(scope) } && heldByScope.getOrPut(scope) {
            val own = definition.unscoped(scope)
            own.edges.isNotEmpty() &&
                HeldBlends(own, tolerance, rows.map { SizedRow(it.definition.unscoped(scope), it.size) }).of(solid.body).isNotEmpty()
        }
    }

    private val heldByScope = HashMap<String, Boolean>()

    /** The key a row's blends are kept with on a body by. */
    private data class HeldOn(val definition: BlendFeature, val tolerance: Tolerance, val rows: List<SizedRow>)

    /**
     * [body] with the blends the row holds that it makes at another [size] and [second] than the file did taken off,
     * sharp again there, so the row makes them anew at its own size as it makes one on a sharp edge; [body] itself where
     * none differs. A size within the solid's fit of the file's is the file's. Fillets that blends laid after them lie
     * over are made at [size] there and then, those over them coming off and going back over them, so the row holds
     * them as it holds the file's own.
     *
     * A full round has no radius apart from its walls. Where the row asks the size the file made it at, as the solids
     * of its [files] have it ([filedAt]), it follows its walls wherever they were moved, as a wall dragged lands where it
     * was dragged; only a size set in the row moves the walls.
     */
    fun offWhereResized(body: Body, size: Double, second: Double): Outcome<Body> {
        val near = maxOf(TOUCHING, body.fit)
        val differing = of(body).filter { abs(it.size - size) > near || abs(it.second - second) > near }
        val isFull = { blend: HeldBlend ->
            definition.shape == BlendShape.FILLET && blend.faces.any { FullRounds.isFull(body, it, tolerance) }
        }
        val filed by lazy { filedAt(size, second) }
        val resized = differing.filterNot { blend -> isFull(blend) && filed.containsAll(blend.faces) }
        if (resized.isEmpty()) return Outcome.Done(body)
        // A full round has no radius apart from its walls: they move with it, the wall it rounds twice its radius thick.
        val (full, rest) = resized.partition(isFull)
        if (full.isNotEmpty()) return fullResized(body, full, rest.isNotEmpty(), size, second)
        // What comes off is the same whatever size the row asks: kept with the body, a search for the size that fits,
        // trying one size after another, takes it off once. Every face is read, so no body made from this one holds it.
        val faces = rest.flatMapTo(HashSet()) { it.faces }
        return if (definition.shape == BlendShape.FILLET && Rounds.withLater(body, faces, tolerance).isNotEmpty()) {
            body.keptOrCarried(ResizedUnder(faces, size, tolerance)) {
                Rounds.resize(body, faces, size, tolerance, alone = true) to
                    body.faces.toSet()
            }
        } else {
            body.keptOrCarried(TakenOff(definition.shape, faces, tolerance)) {
                takenOff(definition.shape, body, faces, tolerance) to body.faces.toSet()
            }
        }
    }

    /**
     * [body] with the full rounds [full] made [size], their walls moved with them; where the row holds blends besides,
     * [more], those taken off on what that made where they too are resized.
     */
    private fun fullResized(body: Body, full: List<HeldBlend>, more: Boolean, size: Double, second: Double): Outcome<Body> {
        val faces = full.flatMapTo(HashSet()) { it.faces }
        val walled = body.keptOrCarried(FullAt(faces, size, tolerance)) {
            Rounds.resize(body, faces, size, tolerance) to body.faces.toSet()
        }
        return if (more &&
            walled is Outcome.Done
        ) {
            HeldBlends(definition, tolerance, rows, files).offWhereResized(walled.value, size, second)
        } else {
            walled
        }
    }

    /** The key the full rounds [faces] made at [size], their walls moved with them, are kept with on a body by. */
    private data class FullAt(val faces: Set<FaceName>, val size: Double, val tolerance: Tolerance)

    /** The key the fillets [faces] made at [size] under the blends laid over them are kept with on a body by. */
    private data class ResizedUnder(val faces: Set<FaceName>, val size: Double, val tolerance: Tolerance)

    /** The key the blends [faces] of [shape] taken off a body are kept with on it by. */
    private data class TakenOff(val shape: BlendShape, val faces: Set<FaceName>, val tolerance: Tolerance)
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
            val file = runCatching { evaluator.files.of(part, read.step) }.getOrNull()?.singleOrNull() ?: return@fold at
            val tolerance = Tolerance.DEFAULT.over(file.body)
            val rows = sizedRows(scope)
            val unscoped = rows.firstOrNull { it.original == row }?.row?.definition ?: row.unscoped(scope)
            val held = heldBlendsOf(unscoped, file.body, tolerance, rows.map { it.row }).flatMapTo(HashSet()) { it.faces }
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
                            it.copy(definition = read.copy(step = PackedText.of(StepExport.write(file.name, solids, ""))))
                        },
                    )
                }
            }
        }

/** A row of this part as [row], its edges of the solid under [scope] named on the solid itself, at its size. */
private class Unscoped(val original: BlendFeature, val row: SizedRow)

/** This part's blend rows whose sizes are numbers, each with its edges of the solid under [scope] named on it ([heldBlendsOf]). */
private fun Part.sizedRows(scope: String): List<Unscoped> = blendRows { measuredLength(it, "size", emptyMap()) }.map { row ->
    Unscoped(row.definition, SizedRow(row.definition.unscoped(scope), row.size))
}

/** This part's blend rows, each at its size as [length] reads it; a row whose size reads as none is left out. */
internal fun Part.blendRows(length: (String) -> Double): List<SizedRow> = features.mapNotNull { feature ->
    val row = feature.definition as? BlendFeature
    row?.let { runCatching { length(it.size) }.getOrNull() }?.let { size -> SizedRow(row, size) }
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
