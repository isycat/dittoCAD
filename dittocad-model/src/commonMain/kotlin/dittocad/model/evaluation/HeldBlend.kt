package dittocad.model.evaluation

import dittocad.exchange.archive.PackedText
import dittocad.exchange.step.ImportedSolid
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.blend.BlendCorner
import dittocad.kernel.blend.UprightRim
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Chamfers
import dittocad.kernel.construct.FullRounds
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.facesReadAsRound
import dittocad.kernel.construct.grownInPlace
import dittocad.kernel.construct.removeAlone
import dittocad.kernel.construct.resizedAtTrims
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.keptOrCarried
import dittocad.kernel.topology.latestResult
import dittocad.kernel.topology.latestResultOrNull
import dittocad.kernel.topology.over
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import kotlin.math.abs

/**
 * A blend of a file's solid a row holds ([heldBlendsOf]): its [faces] on the body, and the size the file made it,
 * [size], a chamfer's [second] distance, and the faces either side of it, [sides]. It is [apart] where the row holds only
 * some fillets of a chain the file made as one, and other rows the rest ([FilletRun]): it is sized without them.
 */
internal class HeldBlend(
    val faces: Set<FaceName>,
    val size: Double,
    val second: Double,
    val sides: Pair<Set<FaceName>, Set<FaceName>>,
    val apart: Boolean = false,
    val corner: BlendCorner? = null,
) {
    /** Whether it lies between [a] and [b], one on each side: a corner's round beside both, between two others, does not. */
    fun lies(a: FaceName, b: FaceName): Boolean = (a in sides.first && b in sides.second) || (b in sides.first && a in sides.second)

    /** A cut read from its other side has the same distances in reverse order. */
    fun difference(first: Double, other: Double, along: FaceReference?): Double =
        if (along != null && sides.second.any { baseOf(it) == along }) {
            maxOf(abs(size - other), abs(second - first))
        } else {
            maxOf(abs(size - first), abs(second - other))
        }

    /** Each of its faces on [body] with a face of each side beside it, the two it blends there. */
    fun besides(body: Body): List<Pair<FaceName, Pair<FaceName, FaceName>>> = faces.mapNotNull { name ->
        val beside = body.faceCalled(name)?.let { face -> body.facesBeside(face).map { it.name } }.orEmpty()
        val first = beside.firstOrNull { it in sides.first } ?: sides.first.firstOrNull()
        val second = beside.firstOrNull { it in sides.second } ?: sides.second.firstOrNull()
        if (first == null || second == null) null else name to (first to second)
    }
}

/**
 * This blend of [filed], a file's solid named under [scope] on its part, as [body] has it now: the faces of [body] that
 * answer to its faces' names and are shaped as the file's are, between the faces that answer to its sides' names. Null
 * where no face of [body] is the blend's any more, or none is left beside it. One side may be used up, as by another
 * fillet made larger across it.
 */
private fun HeldBlend.followedOnto(body: Body, scope: String, filed: Body, tolerance: Tolerance): HeldBlend? {
    val now = { names: Set<FaceName> -> names.flatMapTo(LinkedHashSet()) { body.facesAnswering(FaceName(scope + it.value)) } }
    val own = faces.flatMapTo(LinkedHashSet()) { name ->
        val was = filed.faceCalled(name) ?: return@flatMapTo emptyList()
        body.facesAnswering(FaceName(scope + name.value)).filter { it.surface.shapedAs(was.surface, tolerance) }
    }
    if (own.isEmpty()) return null
    val (first, second) = now(sides.first) to now(sides.second)
    if (first.isEmpty() && second.isEmpty()) return null
    val name = { those: Set<Face> -> those.mapTo(LinkedHashSet()) { it.name } }
    // A side used up is named as the file has it.
    val beside = { side: Set<Face>, names: Set<FaceName> -> name(side).ifEmpty { names.scopedBy(scope) } }
    val walls = beside(first, sides.first) to beside(second, sides.second)
    return HeldBlend(name(own), size, this.second, walls, apart, corner)
}

/** These faces of a file's solid named as its part names them, under [scope]. */
private fun Set<FaceName>.scopedBy(scope: String): Set<FaceName> = mapTo(LinkedHashSet()) { FaceName(scope + it.value) }

/** Whether this surface has the shape of [other] wherever each stands: its kind, and its radii or slope within [tolerance]. */
private fun Surface.shapedAs(other: Surface, tolerance: Tolerance): Boolean = when (this) {
    is Plane -> other is Plane
    is Cylinder -> other is Cylinder && abs(radius - other.radius) <= tolerance.linear
    is Sphere -> other is Sphere && abs(radius - other.radius) <= tolerance.linear
    is Torus -> other is Torus && abs(major - other.major) <= tolerance.linear && abs(minor - other.minor) <= tolerance.linear
    is Cone -> other is Cone && abs(slope - other.slope) <= tolerance.angular
    else -> this::class == other::class
}

/** Whether this is the surface a ball of radius [size] rolls along an edge or a circle, or stands in a corner with. */
private fun Surface.isRolledAt(size: Double, tolerance: Tolerance): Boolean = when (this) {
    is Cylinder -> abs(radius - size) <= tolerance.linear
    is Torus -> abs(minor - size) <= tolerance.linear
    is Sphere -> abs(radius - size) <= tolerance.linear
    is Pipe -> !varies && abs(radius - size) <= tolerance.linear
    else -> false
}

/** A solid a part's file holds, as the file has it, its faces named on the part under [scope]. */
internal data class FileSolid(val scope: String, val solid: ImportedSolid)

/**
 * The solids the files hold that [row] names faces of, as each file has them ([solidsOf]), a file that cannot be read
 * holding none: each found by the name its faces are scoped under, the element that reads the file, never by going
 * through the part.
 */
internal fun Part.fileSolidsNamedBy(row: BlendFeature, solidsOf: (PackedText) -> List<ImportedSolid>): List<FileSolid> =
    row.edgesNamed.flatMapTo(LinkedHashSet()) { listOf(it.first.value, it.second.value) }
        .mapNotNullTo(LinkedHashSet()) { name -> name.substringBefore(SCOPE_END, "").takeIf(String::isNotEmpty) }
        .flatMap { id -> featureOrNull(FeatureId(id))?.let { fileSolidsOf(it, solidsOf) }.orEmpty() }

private fun fileSolidsOf(feature: Feature, solidsOf: (PackedText) -> List<ImportedSolid>): List<FileSolid> {
    val read = feature.definition as? ImportedFeature
    if (read == null || !read.fromFile) return emptyList()
    return runCatching { solidsOf(read.step) }.getOrDefault(emptyList()).map { FileSolid("${feature.id.value}$SCOPE_END", it) }
}

/** What ends the scope a file's faces are named under on its part: the element's name, then this. */
private const val SCOPE_END = "/"

/** The scope [face] is named under where it is one of a file's; null where it is none's. */
internal fun scopeOf(face: String): String? = face.substringBefore(SCOPE_END, "").takeIf(String::isNotEmpty)?.let { "$it$SCOPE_END" }

/**
 * A row of a part's blends at its [size]: the rows of one part naming the same two faces share the blends between them
 * ([heldBlendsOf]). One not [applied] makes nothing, and its blends stand as the file has them.
 */
internal data class SizedRow(val definition: BlendFeature, val size: Double, val applied: Boolean = true)

/**
 * The blends of [body] that [definition] holds: where two faces an edge of it names meet across faces that lie between
 * them, beside both, a fillet's round or a chamfer's cut of the row's kind, as a file's solid has its blends
 * ([withBlendsAsFeatures]), whether or not the two also meet in an edge past where the blend ends. Read from those faces
 * and their neighbours alone, never the whole solid. Two faces a file blends in two places, at two sizes, are named by
 * the row of each: the rows of the part naming them, [rows] in the part's order with this one among them, each hold
 * the blend of their own size ([shared]). A blend of any of the faces [own] is this row's whatever its edges say: a file
 * states so, and one an edit gave another size need not reach the point its edge is named near any more.
 */
internal fun heldBlendsOf(
    definition: BlendFeature,
    body: Body,
    tolerance: Tolerance,
    rows: SizedRows = SizedRows.NONE,
    own: Set<FaceName> = emptySet(),
): List<HeldBlend> {
    val beside = { face: Face -> body.facesBeside(face) }
    // Read at the resolution the body's file is read at, as its blends were found when it was opened
    // ([withBlendsAsFeatures]): what was read of its faces then is what is asked now, and is not read again.
    val fine = tolerance.over(body)
    definition.heldRim(body, fine)?.let { return listOf(it) }
    val heldAt = blendReader(definition.shape, body, fine)
    return definition.edgesNamed.flatMap { edge ->
        val (a, b) = FaceName(edge.first.value) to FaceName(edge.second.value)
        val (first, second) = body.facesCalled(a) to body.facesCalled(b)
        // The two faces may meet as well elsewhere, past where the file's blend ends: that edge the file left sharp.
        if (first.isEmpty() || second.isEmpty()) return@flatMap emptyList()
        // A blend lies between them where it is beside both, though in pieces each beside only one, as a file's round
        // split along its length.
        val (nearFirst, nearSecond) = first.flatMapTo(LinkedHashSet(), beside) to second.flatMapTo(LinkedHashSet(), beside)
        val (byFirst, bySecond) = nearFirst.mapTo(LinkedHashSet()) { it.name } to nearSecond.mapTo(LinkedHashSet()) { it.name }
        val blends = (nearFirst + nearSecond).mapNotNull { face ->
            heldAt(face)?.takeIf { held ->
                held.lies(a, b) && held.faces.any(byFirst::contains) && held.faces.any(bySecond::contains)
            }
        }.distinctBy { it.faces }
        val chains = blends.map { ChainPieces(it, body) { piecesOf(it, body, fine) } }
        val stated = chains.filter { chain -> chain.blend.faces.any(own::contains) }
        if (stated.isNotEmpty()) {
            stated.mapNotNull { it.heldBy(definition, rows.of(definition.shape)) }
        } else {
            definition.ownAmong(chains, edge, maxOf(TOUCHING, body.fit), rows)
        }
    }.distinctBy { it.faces }
}

private fun BlendFeature.heldRim(body: Body, tolerance: Tolerance): HeldBlend? {
    val cap = capNamed() ?: return null
    val end = body.faceCalled(FaceName(cap.value)) ?: return null
    val rim = UprightRim.read(body, end, tolerance) ?: return null
    val walls = edgesNamed.mapTo(LinkedHashSet()) { FaceName(if (it.first == cap) it.second.value else it.first.value) }
    if (rim.fillet != (shape == BlendShape.FILLET) || rim.sides != walls) return null
    return HeldBlend(rim.faces, rim.size, rim.second, setOf(rim.cap) to rim.sides, corner = rim.corner)
}

/** The one face every edge this names lies on, of two edges or more and none told by a point near it. */
private fun BlendFeature.capNamed(): FaceReference? {
    val named = edgesNamed
    val seed = named.firstOrNull()?.takeIf { named.size > 1 && named.all { it.near == null } } ?: return null
    return listOf(seed.first, seed.second).singleOrNull { face -> named.all { it.first == face || it.second == face } }
}

private data class RemovedRim(val cap: FaceName, val faces: Set<FaceName>, val walls: Set<FaceName>, val tolerance: Tolerance)

private fun HeldBlend.takeRimOff(body: Body, tolerance: Tolerance): Outcome<Body>? {
    if (corner == null) return null
    val cap = sides.first.singleOrNull()?.let(body::faceCalled) ?: return null
    val fine = tolerance.over(body)
    return body.latestResultOrNull(RemovedRim(cap.name, faces, sides.second, fine)) {
        val rim = UprightRim.read(body, cap, fine) ?: return@latestResultOrNull null
        if (rim.faces != faces || rim.sides != sides.second || rim.corner != corner) return@latestResultOrNull null
        rim.removed(body, fine)?.let { Outcome.Done(it) }
    }
}

/** The fillets of the chain [blend] of [body]; none for a chamfer. */
private fun piecesOf(blend: HeldBlend, body: Body, tolerance: Tolerance): List<BlendPiece> =
    blend.faces.mapNotNull { name -> Rounds.roundOf(body, name, tolerance)?.let { BlendPiece(it.face, it.sides) } }

/**
 * Those of [chains], all between the two faces [edge] names, that are this row's: all of them, unless other [rows] of its
 * part name the two faces too, when each row holds the blend of its own size ([shared]), sizes within [near] the same. A
 * single blend is shared out too: a row picked later on an edge between the two faces does not take the file's. An edge
 * that says which blend it means, near a point on it, holds that one, and no other row does. Of a chain whose fillets
 * several rows name between them, a row holds its own ([ChainPieces.heldBy]).
 */
private fun BlendFeature.ownAmong(chains: List<ChainPieces>, edge: EdgeReference, near: Double, rows: SizedRows): List<HeldBlend> {
    if (chains.isEmpty()) return emptyList()
    val alike = rows.of(shape)
    val (a, b) = FaceName(edge.first.value) to FaceName(edge.second.value)
    val named = chains.filter { chain -> edge.near != null && chain.isPinnedBy(edge) }
    if (named.isNotEmpty()) return named.mapNotNull { it.heldBy(this, alike) }
    val sized = alike.naming(listOf(a to b))
    val pinned = { row: BlendFeature -> chains.any { chain -> row.edgesNamed.any { it.joins(a, b) && chain.isPinnedBy(it) } } }
    val left = chains.filterNot { chain -> sized.any { row -> chain.isPinnedWholeBy(row.definition, a, b) } }
    val naming = sized.filterNot { row -> pinned(row.definition) }
    val own = naming.indexOfFirst { it.definition == this }.takeIf { it >= 0 } ?: naming.indexOfFirst { it.definition.edges == edges }
    val held = left.map { it.blend }
    val mine = if (naming.size < 2 || own < 0) held else shared(held, naming, near)[own].orEmpty()
    return left.filter { it.blend in mine }.mapNotNull { it.heldBy(this, alike) }
}

/**
 * The blends [definition] holds on [filed], a file's solid, between the two faces its [edge] names, as the file states
 * them: read locally from those two faces and their neighbours alone ([blendsBetween]), kept with the solid by the pair
 * of faces asked. No unrelated face of the solid is read.
 */
private fun statedBlendsOf(
    definition: BlendFeature,
    edge: EdgeReference,
    filed: Body,
    tolerance: Tolerance,
    rows: SizedRows,
): List<HeldBlend> {
    val (a, b) = FaceName(edge.first.value) to FaceName(edge.second.value)
    val pair = if (a.value <= b.value) a to b else b to a
    val found = filed.keptOrCarried(StatedBetween(definition.shape, pair.first, pair.second, tolerance)) {
        blendsBetween(filed, definition.shape, a, b, tolerance.over(filed))
    }
    val between = found.map { blend ->
        val sides = blend.sides.flatMapTo(LinkedHashSet()) { it.first } to blend.sides.flatMapTo(LinkedHashSet()) { it.second }
        ChainPieces(HeldBlend(blend.faces, blend.size, blend.second, sides, corner = blend.corner), filed) { blend.pieces }
    }
    return definition.ownAmong(between, edge, maxOf(TOUCHING, filed.fit), rows)
}

/** The key the blends a file's solid states between two faces ([statedBlendsOf]) are kept with on it by. */
private data class StatedBetween(val shape: BlendShape, val first: FaceName, val second: FaceName, val tolerance: Tolerance)

/** Whether this edge is named by the faces [a] and [b], either way round. */
internal fun EdgeReference.joins(a: FaceName, b: FaceName): Boolean =
    (first.value == a.value && second.value == b.value) || (first.value == b.value && second.value == a.value)

/**
 * [blends] between two faces, each given to one of the [rows] naming them: first one to each row of its size, within
 * [near]; those left, in the order of their sizes, to the rows given none in the order of theirs, so a row resized keeps
 * its own; any left still to the row nearest its size.
 */
private fun shared(blends: List<HeldBlend>, rows: List<SizedRow>, near: Double): Map<Int, List<HeldBlend>> {
    val given = LinkedHashMap<Int, MutableList<HeldBlend>>()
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

/** Reading one row's edges measures each chamfer chain once, whichever of its stretches lies beside each edge. */
private fun blendReader(shape: BlendShape, body: Body, tolerance: Tolerance): (Face) -> HeldBlend? {
    if (shape == BlendShape.FILLET) {
        return { face ->
            if (!canBeRoundFace(face)) {
                null
            } else {
                Rounds.roundOf(body, face.name, tolerance)?.let { round ->
                    HeldBlend(round.chain + round.face, round.radius, round.radius, round.sides)
                }
            }
        }
    }
    val cuts = LinkedHashMap<FaceName, HeldBlend?>()
    return { face ->
        if (face.name !in cuts) {
            val held = Chamfers.at(body, face.name, tolerance)?.let { chain ->
                val (first, second) = chain.first().distances
                val supports = chain.flatMapTo(LinkedHashSet()) { it.first } to chain.flatMapTo(LinkedHashSet()) { it.second }
                HeldBlend(chain.flatMapTo(LinkedHashSet()) { it.faces }, first, second, supports)
            }
            cuts[face.name] = held
            held?.faces?.forEach { cuts[it] = held }
        }
        cuts[face.name]
    }
}

/**
 * The blends a row, [definition], holds on each volume it is asked of ([heldBlendsOf]), read once for the row however
 * often its evaluation asks: each read from the faces the row names, never the whole volume.
 */
internal class HeldBlends(
    private val definition: BlendFeature,
    private val tolerance: Tolerance,
    private val rows: SizedRows = SizedRows.NONE,
    private val files: () -> List<FileSolid> = ::emptyList,
) {
    private val read = LinkedHashMap<Body, List<HeldBlend>>()

    /**
     * The blends the row holds on [body], among the [rows] of its part: of the body it stands moved from where a rigid
     * move made it ([Body.standing]), since a blend's faces and sizes move with it. A file's solid placed in many parts
     * is read once, its placed copies' surfaces never moved for it.
     */
    fun of(body: Body): List<HeldBlend> = readOn(body.standing ?: body)

    /** The blends the row holds on [file]'s solid as the file states them ([statedBlendsOf]), named as the file names them. */
    private fun stated(file: FileSolid): List<HeldBlend> {
        val own = definition.unscoped(file.scope)
        return own.edges.flatMap { statedBlendsOf(own, it, file.solid.body, tolerance, rows.under(file.scope)) }.distinctBy { it.faces }
    }

    /** The faces of [body] that answer to those of the blends the row holds on its part's files, as the files state them. */
    private fun statedOn(body: Body): Set<FaceName> = files().flatMapTo(LinkedHashSet()) { file ->
        stated(file).flatMap { blend -> blend.faces.scopedBy(file.scope).flatMap { body.facesAnswering(it) } }.map { it.name }
    }

    /** A sharp edge reads its two sides. A file's held blend may survive with neither side still named. */
    fun facesRead(): Set<FaceName> {
        val sides = definition.edgesNamed.flatMapTo(LinkedHashSet()) { listOf(FaceName(it.first.value), FaceName(it.second.value)) }
        return files().flatMapTo(sides) { file -> stated(file).flatMap { it.faces.scopedBy(file.scope) } }
    }

    /** What tells the run of each fillet the row holds of a file's solid. */
    fun runs(): FilletRuns = FilletRuns(definition, rows.map { it.definition }.filter { it.edges != definition.edges }, files(), ::stated)

    /** The blends the row held on [was] whose own faces still stand on [body], which a resize made from it. */
    fun stillOn(body: Body, was: Body): List<HeldBlend> =
        if (body === was) emptyList() else of(was).filter { blend -> blend.faces.any { body.facesAnswering(it).isNotEmpty() } }

    private fun readOn(body: Body): List<HeldBlend> = read.getOrPut(body) {
        // What a file states of the row's blends is followed, never measured again; only an edge it states no blend
        // on, or whose blend did not come through an edit whole, is measured on the body as it stands.
        val followed = followedOn(body)
        if (followed.whole) return@getOrPut followed.blends
        val known = followed.blends.flatMapTo(LinkedHashSet()) { it.faces }
        followed.blends + measuredOn(body).filter { measured -> measured.faces.none(known::contains) }
    }

    private fun measuredOn(body: Body): List<HeldBlend> {
        // A fillet's are read from the faces the row names, those beside them and those each round's reading looked
        // at: kept for a body a move made from this one where it made none of them anew ([Body.keptOrCarried]).
        if (definition.shape != BlendShape.FILLET) return heldBlendsOf(definition, body, tolerance, rows, statedOn(body))
        return body.keptOrCarried(HeldOn(definition, tolerance, rows)) {
            val held = heldBlendsOf(definition, body, tolerance, rows, statedOn(body))
            val names = definition.edgesNamed.flatMap { listOf(FaceName(it.first.value), FaceName(it.second.value)) }
            val near = names.flatMap(body::facesCalled).flatMapTo(LinkedHashSet()) { body.facesBeside(it) + it }
            val read = near.flatMapTo(LinkedHashSet(near)) { facesReadAsRound(it) }
            held to read
        }
    }

    /**
     * The blends the row holds on the solids its part's [files] hold, as each file states them ([statedBlendsOf]),
     * followed onto [body] by the names its faces answer to: a blend the file states stays the row's while faces of
     * [body] descend from the blend's own and keep their shape, whatever an edit since renamed, cut or made anew beside
     * them. It is followed, not measured again, so a hole cut into a face beside it, or a seam a join made anew, does not
     * lose it. [Followed.whole] where every edge the row names has such a blend.
     */
    private fun followedOn(body: Body): Followed {
        val edges = definition.edgesNamed
        val blends = ArrayList<HeldBlend>()
        val found = LinkedHashSet<EdgeReference>()
        files().forEach { (scope, solid) ->
            val own = definition.unscoped(scope)
            if (own.edges.isEmpty()) return@forEach
            val scoped = { face: FaceReference -> FaceReference(scope + face.value) }
            own.edges.forEach { edge ->
                val here = statedBlendsOf(own, edge, solid.body, tolerance, rows.under(scope))
                    .mapNotNull { it.followedOnto(body, scope, solid.body, tolerance) ?: it.madeWithAnother(body, scope) }
                if (here.isNotEmpty()) found += edge.copy(first = scoped(edge.first), second = scoped(edge.second))
                blends += here
            }
        }
        return Followed(blends.distinctBy { it.faces }, edges.isNotEmpty() && edges.all { it in found })
    }

    /** This fillet a file states, where [body] has its faces at the row's own size: made so with another row's ([withThoseItReaches]). */
    private fun HeldBlend.madeWithAnother(body: Body, scope: String): HeldBlend? {
        val size = rows.firstOrNull { it.definition == definition }?.size ?: return null
        val own = faces.scopedBy(scope).flatMapTo(LinkedHashSet()) { body.facesAnswering(it) }
        if (own.isEmpty() || own.any { !it.surface.isRolledAt(size, tolerance) }) return null
        val named = own.mapTo(LinkedHashSet()) { it.name }
        return HeldBlend(named, size, size, sides.first.scopedBy(scope) to sides.second.scopedBy(scope), apart, corner)
    }

    /** The row's blends a file states that came through to a body ([followedOn]), and whether every edge it names has one. */
    private class Followed(val blends: List<HeldBlend>, val whole: Boolean)

    /**
     * The faces, named on the part, of the blends the row holds on the solids its part's [files] hold, as each file has
     * them, that the file made at [size] and [second]: those the row asks at the file's own size, wherever an edit since
     * has moved their faces.
     */
    private fun filedAt(size: Double, second: Double): Set<FaceName> = files().flatMapTo(LinkedHashSet()) { file ->
        val near = maxOf(TOUCHING, file.solid.body.fit)
        stated(file)
            .filter { it.corner == null || it.corner == definition.corner }
            .filter { abs(it.size - size) <= near && abs(it.second - second) <= near }
            .flatMap { blend -> blend.faces.map { FaceName(file.scope + it.value) } }
    }

    /**
     * Whether the row holds blends on a solid its part's [files] hold, as the file has it, that [body] was read from: a
     * volume whose faces are named under that solid's scope. A delete of the solid's faces may have taken them off
     * since; the row's edges there are still the file's, sharp where the delete left them.
     */
    fun heldOnFile(body: Body): Boolean = files().any { file ->
        body.faces.any { it.name.value.startsWith(file.scope) } && heldOn(file)
    }

    /** Whether the row holds blends on any solid its part's [files] hold, as the file has it. */
    fun heldOnAnyFile(): Boolean = files().any(::heldOn)

    private fun heldOn(file: FileSolid): Boolean = heldBySolid.getOrPut(file) {
        val own = definition.unscoped(file.scope)
        if (own.edges.isEmpty()) return@getOrPut false
        val unscoped = rows.under(file.scope)
        own.edges.any { edge -> statedBlendsOf(own, edge, file.solid.body, tolerance, unscoped).isNotEmpty() } ||
            HeldBlends(own, tolerance, unscoped).of(file.solid.body).isNotEmpty()
    }

    private val heldBySolid = LinkedHashMap<FileSolid, Boolean>()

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
    fun offWhereResized(body: Body, size: Double, second: Double, moved: MovedLip? = null): Outcome<Body> {
        // An edit may take off the file's loosest edge: its blends' sizes are still only as exact as the file has them.
        val near by lazy { maxOf(TOUCHING, body.fit, files().maxOfOrNull { it.solid.body.fit } ?: 0.0) }
        val differing = of(body).filter { blend ->
            if (blend.corner != null && blend.corner != definition.corner) return@filter true
            val off = blend.difference(size, second, definition.along)
            off > maxOf(TOUCHING, body.fit) && off > near
        }
        val isFull = { blend: HeldBlend ->
            definition.shape == BlendShape.FILLET && blend.faces.any { FullRounds.isFull(body, it, tolerance) }
        }
        val filed by lazy { filedAt(size, second) }
        val resized = differing.filterNot { blend ->
            moved?.follows(definition, blend, near, filed) { name -> body.faceCalled(name)?.origins.orEmpty() } == true ||
                (isFull(blend) && filed.containsAll(blend.faces))
        }
        if (resized.isEmpty()) return Outcome.Done(body)
        resized.singleOrNull()?.takeRimOff(body, tolerance)?.let { return it }
        // A full round has no radius apart from its walls: they move with it, the wall it rounds twice its radius thick.
        val (full, rest) = resized.partition(isFull)
        return if (full.isNotEmpty()) {
            fullResized(body, full, rest.isNotEmpty(), size, second)
        } else {
            withThoseItReaches(body, rest, size)?.let { Outcome.Done(it) } ?: resizeRest(body, rest, size)
        }
    }

    /**
     * Each of the volumes [was] made by [make] of what [on] holds of it, the file's blends off it; or, where that is refused,
     * with the fillets the row holds made larger to [size] where they lie, and the faces of those with what they lie between.
     */
    fun madeOrGrown(
        was: Map<BodyId, Body>,
        on: Map<BodyId, Body>,
        size: Double,
        make: (BodyId, Body) -> Body,
    ): Pair<Map<BodyId, Body>, Map<FaceName, Pair<FaceName, FaceName>>> {
        val besides = LinkedHashMap<FaceName, Pair<FaceName, FaceName>>()
        val made = was.mapValues { (id, body) ->
            val off = on.getValue(id)
            try {
                make(id, off)
            } catch (refused: FeatureFailure) {
                val larger = (if (off === body) null else grown(body, size)) ?: throw refused
                larger.also { besides += of(it).flatMap { blend -> blend.besides(it) } }
            }
        }
        return made to besides
    }

    /** [body] with the file's fillets the row holds made larger where they lie, to [size] ([Rounds.grownInPlace]); null where they are not. */
    private fun grown(body: Body, size: Double): Body? {
        val near = maxOf(TOUCHING, body.fit)
        val smaller = of(body).filter { abs(it.size - size) > near }.flatMapTo(LinkedHashSet()) { it.faces }
        val sized = definition.shape == BlendShape.FILLET && smaller.isNotEmpty()
        return if (sized) Rounds.grownInPlace(body, smaller, size, tolerance) else null
    }

    /**
     * [body] with the fillets [rest] made [size] together with those of other rows also to be made that size, where
     * [rest] alone at that size uses up the face between: the two run into each other there, so neither can be made
     * after the other. Null where [rest] uses up no other row's face, or they cannot be made together.
     */
    private fun withThoseItReaches(body: Body, rest: List<HeldBlend>, size: Double): Body? {
        if (definition.shape != BlendShape.FILLET || !(size.isFinite() && size > 0.0)) return null
        val own = rest.flatMapTo(LinkedHashSet()) { it.faces }
        val others = othersBeside(body, rest, size)
        val alone = if (others.isEmpty()) null else (resizeApart(body, own, size) as? Outcome.Done)?.value
        val stands = { side: Set<FaceName> -> alone == null || side.any { alone.facesAnswering(it).isNotEmpty() } }
        val reached = others.filterNot { stands(it.sides.first) && stands(it.sides.second) }
        return if (reached.isEmpty()) null else (resizeApart(body, own + reached.flatMap { it.faces }, size) as? Outcome.Done)?.value
    }

    /** The fillets of [body] other rows hold beside a face [rest] lie beside too, which those rows ask at [size] and the file has at another. */
    private fun othersBeside(body: Body, rest: List<HeldBlend>, size: Double): List<HeldBlend> {
        val near = maxOf(TOUCHING, body.fit)
        val beside = rest.flatMapTo(LinkedHashSet()) { it.sides.first + it.sides.second }
        return rows
            .filter { it.applied && it.definition.shape == BlendShape.FILLET && it.definition != definition && abs(it.size - size) <= near }
            .flatMap { HeldBlends(it.definition, tolerance, rows, files).of(body) }
            .filter { blend -> abs(blend.size - size) > near && (blend.sides.first + blend.sides.second).any { it in beside } }
    }

    private fun resizeRest(body: Body, rest: List<HeldBlend>, size: Double): Outcome<Body> {
        val faces = rest.flatMapTo(LinkedHashSet()) { it.faces }
        if (rest.any { it.apart }) return resizeApart(body, faces, size)
        val validSize = definition.shape == BlendShape.FILLET && size.isFinite() && size > 0.0
        val whole = resizeWhole(body, faces, size, validSize)
        val smoothEnd = whole is Outcome.Done && validSize && endsSmoothlyOnUnblended(definition, body, whole.value, tolerance)
        return if ((whole is Outcome.Done && !smoothEnd) || rest.size <= 1) whole else resizeEach(body, rest, size, whole)
    }

    /** [body] with the fillets [faces], of a chain other rows hold the rest of, made [size]: those stay as they are. */
    private fun resizeApart(body: Body, faces: Set<FaceName>, size: Double): Outcome<Body> =
        body.latestResult(ResizedUnder(faces.toList(), size, tolerance)) {
            if (size > 0.0) Rounds.resize(body, faces, size, tolerance, alone = true) else Rounds.removeAlone(body, faces, tolerance)
        }

    private fun resizeWhole(body: Body, faces: Set<FaceName>, size: Double, validSize: Boolean): Outcome<Body> {
        val trimmed = if (definition.shape == BlendShape.FILLET) Rounds.resizedAtTrims(body, faces, size, tolerance) else null
        if (trimmed != null) return Outcome.Done(trimmed)
        val ordered = faces.toList()
        val direct = {
            body.latestResult(ResizedUnder(ordered, size, tolerance)) {
                Rounds.resize(body, faces, size, tolerance, alone = true)
            }
        }
        if (validSize && Rounds.withLater(body, faces, tolerance).isNotEmpty()) return direct()
        val off = body.latestResult(TakenOff(definition.shape, ordered, tolerance)) {
            takenOff(definition.shape, body, faces, tolerance)
        }
        return if (validSize && needsDirectResize(definition, body, faces, off, tolerance)) {
            direct().takeIf { it is Outcome.Done && of(it.value).isNotEmpty() } ?: off
        } else {
            off
        }
    }

    private fun resizeEach(body: Body, rest: List<HeldBlend>, size: Double, fallback: Outcome<Body>): Outcome<Body> {
        val key = ResizedEach(definition.shape, definition.edgesNamed, rest.map { it.faces.toList() }, size, tolerance)
        val validSize = definition.shape == BlendShape.FILLET && size.isFinite() && size > 0.0
        return body.latestResultOrNull(key) {
            val done = rest.fold<HeldBlend, Body?>(body) { current, blend ->
                current?.let { at ->
                    val present = presentFaces(body, at, blend.faces, tolerance)
                    if (present.isEmpty()) at else (resizeGroup(at, present, size, validSize) as? Outcome.Done)?.value
                }
            }?.takeIf { BodyCheck.wholeSince(it, listOf(body), tolerance) }
            done?.let { Outcome.Done(it) }
        } ?: fallback
    }

    private fun resizeGroup(current: Body, present: Set<FaceName>, size: Double, validSize: Boolean): Outcome<Body> {
        val direct = { Rounds.resize(current, present, size, tolerance, alone = true) }
        if (validSize && Rounds.withLater(current, present, tolerance).isNotEmpty()) {
            return direct().orElse { takenOff(definition.shape, current, present, tolerance) }
        }
        val off = takenOff(definition.shape, current, present, tolerance)
        return if (validSize && needsDirectResize(definition, current, present, off, tolerance)) {
            direct().takeIf { it is Outcome.Done } ?: off
        } else {
            off
        }
    }

    /**
     * [body] with the full rounds [full] made [size], their walls moved with them; where the row holds blends besides,
     * [more], those taken off on what that made where they too are resized.
     */
    private fun fullResized(body: Body, full: List<HeldBlend>, more: Boolean, size: Double, second: Double): Outcome<Body> {
        val faces = full.flatMapTo(LinkedHashSet()) { it.faces }
        val walled = body.latestResult(FullAt(faces.toList(), size, tolerance)) {
            Rounds.resize(body, faces, size, tolerance)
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
    private data class FullAt(val faces: List<FaceName>, val size: Double, val tolerance: Tolerance)

    /** The key the fillets [faces] made at [size] under the blends laid over them are kept with on a body by. */
    private data class ResizedUnder(val faces: List<FaceName>, val size: Double, val tolerance: Tolerance)

    /** The key the blends [faces] of [shape] taken off a body are kept with on it by. */
    private data class TakenOff(val shape: BlendShape, val faces: List<FaceName>, val tolerance: Tolerance)

    private data class ResizedEach(
        val shape: BlendShape,
        val edges: List<EdgeReference>,
        val groups: List<List<FaceName>>,
        val size: Double,
        val tolerance: Tolerance,
    )
}

/** The faces on [current] answering to [names] on [origin] that still keep the same surface shape. */
private fun presentFaces(origin: Body, current: Body, names: Set<FaceName>, tolerance: Tolerance): Set<FaceName> =
    names.flatMapTo(LinkedHashSet()) { name ->
        val was = origin.faceCalled(name)
        current.facesAnswering(name).filter { was == null || it.surface.shapedAs(was.surface, tolerance) }.map { it.name }
    }

/** [body] with each blend group in [groups] of [shape] taken off one by one; null where there is only one group or any fails. */
private fun takenOffEach(shape: BlendShape, body: Body, groups: List<HeldBlend>, tolerance: Tolerance): Outcome<Body>? {
    if (groups.size <= 1) return null
    val done = groups.fold<HeldBlend, Body?>(body) { current, blend ->
        current?.let { at ->
            val present = presentFaces(body, at, blend.faces, tolerance)
            if (present.isEmpty()) at else (takenOff(shape, at, present, tolerance) as? Outcome.Done)?.value
        }
    }?.takeIf { BodyCheck.wholeSince(it, listOf(body), tolerance) }
    return done?.let { Outcome.Done(it) }
}

/** [body] with the blends of [shape] on [faces] taken off, sharp where they were. */
private fun takenOff(shape: BlendShape, body: Body, faces: Set<FaceName>, tolerance: Tolerance): Outcome<Body> = when (shape) {
    BlendShape.FILLET -> Rounds.remove(body, faces, tolerance)
    BlendShape.CHAMFER -> Heals.deleteFaces(body, faces, tolerance)
}

/**
 * Whether resizing [definition] on [body] needs [Rounds.resize] directly rather than re-blending [off]: where taking
 * the blend off failed, left no sharp edge between the faces it lay between or one that falls short of a fillet
 * ([fallShort]), or where a sharp edge it exposed runs smoothly into an unblended edge that a fresh fillet cannot end on.
 */
private fun needsDirectResize(
    definition: BlendFeature,
    body: Body,
    faces: Set<FaceName>,
    off: Outcome<Body>,
    tolerance: Tolerance,
): Boolean = when (off) {
    is Outcome.Failed -> true
    is Outcome.Done ->
        exposedEdges(definition, body, off.value, tolerance).let { it.isEmpty() || fallShort(it, body, faces, tolerance) } ||
            endsSmoothlyOnUnblended(definition, body, off.value, tolerance)
}

/**
 * Whether the sharp edges [exposed] where the fillets [faces] of [was] were taken off fall short of one of them: none
 * passes the middle of one of its rails, as where its two faces meet outside the solid but for a stub of edge.
 */
private fun fallShort(exposed: Set<Edge>, was: Body, faces: Set<FaceName>, tolerance: Tolerance): Boolean = faces.any { face ->
    Rounds.roundOf(was, face, tolerance)?.rails.orEmpty().any { rail ->
        val along = rail.endVertex.position - rail.startVertex.position
        val reach = tolerance.linear * along.length
        val passes = { edge: Edge ->
            val sides = listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position).map { (it - rail.midpoint) dot along }
            sides.min() <= reach && sides.max() >= -reach
        }
        along.length > tolerance.linear && exposed.none(passes)
    }
}

/** The edges [definition] names that [sharp], a body with its blends taken off, has and [was], the body with them, had not. */
private fun exposedEdges(definition: BlendFeature, was: Body, sharp: Body, tolerance: Tolerance): Set<Edge> {
    val edgesOn = { solid: Body ->
        definition.edgesNamed.flatMapTo(LinkedHashSet()) { ref ->
            val byFirst = solid.facesCalled(FaceName(ref.first.value)).flatMapTo(LinkedHashSet()) { it.edges }
            solid.facesCalled(FaceName(ref.second.value)).flatMap { it.edges }.filter { it in byFirst }
        }
    }
    val prior = edgesOn(was).map { it.midpoint }
    return edgesOn(sharp).filterTo(LinkedHashSet()) { edge -> prior.none { it.distanceTo(edge.midpoint) <= tolerance.linear } }
}

private fun endsSmoothlyOnUnblended(definition: BlendFeature, was: Body, sharp: Body, tolerance: Tolerance): Boolean {
    val worked = tolerance.over(sharp)
    val blending = exposedEdges(definition, was, sharp, tolerance)
    return blending.any { edge ->
        val faces = sharp.facesOn(edge)
        listOf(edge.startVertex, edge.endVertex).any { vertex ->
            val away = tangentLeaving(edge, vertex) ?: return@any false
            sharp.edgesEnding(vertex).any { other ->
                other !== edge && other !in blending && sharp.facesOn(other).any { it in faces } &&
                    tangentLeaving(other, vertex)?.let { (away cross it).length <= worked.angular } == true
            }
        }
    }
}

private fun tangentLeaving(edge: Edge, vertex: Vertex): Vec3? {
    val atStart = vertex === edge.startVertex
    val raw = edge.curve.derivative(if (atStart) edge.start else edge.end)
    val sign = if (atStart == (edge.end >= edge.start)) 1.0 else -1.0
    return (raw * sign).takeIf { it.length > 0.0 }?.normalized()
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
            val groups = heldBlendsOf(unscoped, file.body, tolerance, SizedRows(rows.map { it.row }))
            val held = groups.flatMapTo(LinkedHashSet()) { it.faces }
            if (held.isEmpty()) return@fold at
            val alone = if (groups.any { it.apart }) Rounds.removeAlone(file.body, held, tolerance) else null
            val rim = groups.singleOrNull()?.takeRimOff(file.body, tolerance)
            val off = (rim ?: alone ?: takenOff(row.shape, file.body, held, tolerance))
                .orElse { takenOffEach(row.shape, file.body, groups, tolerance) }
                .orElse {
                    part.withNeighboursOff(row, scope, file.body, held, tolerance)?.let { bare ->
                        takenOff(row.shape, bare, held, tolerance)
                            .orElse { takenOffEach(row.shape, bare, groups, tolerance) }
                    }
                }
            when (off) {
                is Outcome.Failed -> Outcome.Failed(off.failure.scoped(scope))
                is Outcome.Done -> {
                    val kept = off.value.faces.mapTo(LinkedHashSet()) { it.name }
                    val bare = StepSolid(file.name, off.value, file.colour, file.faceColours.filterKeys { it in kept }, file.accuracy)
                    Outcome.Done(
                        part.updating(solid.id) {
                            it.copy(definition = read.copy(step = PackedText.of(StepExport.writeOne(bare))))
                        },
                    )
                }
            }
        }

/** A row of this part as [row], its edges of the solid under [scope] named on the solid itself, at its size. */
private class Unscoped(val original: BlendFeature, val row: SizedRow)

/** This part's blend rows whose sizes are numbers, each with its edges of the solid under [scope] named on it ([heldBlendsOf]). */
private fun Part.sizedRows(scope: String): List<Unscoped> = blendRows { measuredLength(it, "size", emptyMap()) }.map { row ->
    Unscoped(row.definition, row.copy(definition = row.definition.unscoped(scope)))
}

/**
 * Whether each of [rows] is a blend row that only holds blends of [body], a file's solid named under [scope], at the size
 * the file made them: it has changed nothing, and stands for what the file is read as.
 */
internal fun Part.standAsFiled(rows: Set<FeatureId>, scope: String, body: Body): Boolean =
    features.filter { it.id in rows }.all { feature ->
        val near = maxOf(TOUCHING, body.fit)
        val row = copy(features = listOf(feature)).sizedRows(scope).singleOrNull()?.row ?: return@all false
        val held = heldBlendsOf(row.definition, body, Tolerance.DEFAULT)
        held.isNotEmpty() && held.all { sizeOf(it.size, near) == row.size && (it.corner == null || it.corner == row.definition.corner) }
    }

/** This part's blend rows, each at its size as [length] reads it; a row whose size reads as none is left out. */
internal fun Part.blendRows(length: (String) -> Double): List<SizedRow> = blendPlaces.mapNotNull { place ->
    val feature = features[place]
    val row = feature.definition as BlendFeature
    runCatching { length(row.size) }.getOrNull()?.let { size -> SizedRow(row, size, applied = !feature.suppressed) }
}

/**
 * [body] with the blends other rows of this part hold that touch [faces], the blend [row] holds, taken off first, sharp
 * where they were: their rows make them again on the edges that leaves, as on any sharp edge. A blend another ends on
 * is taken off as a person would, the one ending on it first. Null where there is none, or one cannot be taken off.
 * Only the faces beside [faces] are looked at.
 */
private fun Part.withNeighboursOff(row: BlendFeature, scope: String, body: Body, faces: Set<FaceName>, tolerance: Tolerance): Body? {
    val byName = body.faces.associateBy { it.name }
    val beside = faces.flatMapTo(LinkedHashSet()) { name -> byName[name]?.let(body::facesBeside).orEmpty().map { it.name } } - faces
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
