package dittocad.model.evaluation

import dittocad.exchange.archive.PackedText
import dittocad.exchange.step.ImportedSolid
import dittocad.kernel.Tasks
import dittocad.kernel.blend.BlendCorner
import dittocad.kernel.blend.UprightRim
import dittocad.kernel.construct.Chamfers
import dittocad.kernel.construct.Round
import dittocad.kernel.construct.Rounds
import dittocad.kernel.diagnostics.DroppedException
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.over
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.Document
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.round

/**
 * A part whose solid read from a file holds its fillets and chamfers as Fillet and Chamfer rows (Model: closed kinds,
 * kinds the part already has): [part], with [rows] those rows, and [left] why any could not be read.
 */
class BlendsAsFeatures(val part: Part, val rows: List<FeatureId>, val left: List<String> = emptyList())

/**
 * This part with every fillet and chamfer of [feature], a solid read from a file, a Fillet or Chamfer row after it, as
 * one made here is (Model: things), read from the file's own faces: each chain of linked fillets of one radius a Fillet
 * of its own on the edges between the faces it lies between, each chamfer a Chamfer of its distances, one laid over
 * another after that one. The solid is stored as the file gives it: a row holds the blend the file has where its edges' two faces
 * meet across it ([heldBlendsOf]), so it makes nothing anew at the file's size, and the work of taking a blend off or
 * making it again is done only when the row is edited or deleted. Reading the blends takes one pass over the solid's
 * faces. Null where the feature is no single solid read from a file, or it has no blend.
 */
fun Part.withBlendsAsFeatures(feature: FeatureId, evaluator: Evaluator = Evaluator()): BlendsAsFeatures? =
    blendsRead(feature) { step -> evaluator.files.of(this, step, leave = true) }?.let { withRows(it) }

/**
 * This part with those fillets of [body], the solid [feature] reads from its file as it now is, that run through [faces] a
 * Fillet each, as [withBlendsAsFeatures] makes them: on those faces alone, as the rest of the file's are held already.
 */
internal fun Part.withFilletsOn(feature: FeatureId, body: Body, faces: Set<FaceName>): Part {
    val original = featureOrNull(feature) ?: return this
    val near = maxOf(TOUCHING, body.fit)
    val blends = blendsOf(body, Tolerance.DEFAULT.over(body)).first
    val rows = blends.mapNotNull { blend ->
        if (blend.corner != null) return@mapNotNull blend.takeIf { it.shape == BlendShape.FILLET && it.faces.any(faces::contains) }
        val pieces = blend.pieces.filter { it.face in faces }
        Blend(
            pieces.mapTo(LinkedHashSet()) {
                it.face
            },
            pieces.map { it.sides },
            blend.shape,
            blend.size,
            pieces = pieces,
        ).takeIf { pieces.isNotEmpty() }
    }
    return withRows(ReadBlends(original, body, near, rows, emptyList()), blends)?.part ?: this
}

/** What [blendsRead] reads of a solid read from a file: the feature that reads it, how near its file makes it, its blends, and why any could not be. */
private class ReadBlends(val original: Feature, val body: Body, val near: Double, val blends: List<Blend>, val unread: List<String>)

/**
 * The blends of [feature], a solid read from a file, as [solidsOf] gives the solids of its file; null where the feature
 * is no single solid read from a file. Reads this part and the solid only, so solids are read side by side.
 */
private fun Part.blendsRead(feature: FeatureId, solidsOf: (PackedText) -> List<ImportedSolid>?): ReadBlends? {
    val original = featureOrNull(feature) ?: return null
    // A solid with faces moved or rotated is made as the file gives it, then moved: its blends stay as the file has them.
    val moved = original.faceLocations.isNotEmpty() || original.faceRotations.isNotEmpty()
    val read = (original.definition as? ImportedFeature)?.takeIf { it.fromFile && it.placing != null && !moved } ?: return null
    val solid = runCatching { solidsOf(read.step) }.getOrNull()?.singleOrNull() ?: return null
    val (blends, unread) = blendsOf(solid.body, Tolerance.DEFAULT.over(solid.body))
    return ReadBlends(original, solid.body, maxOf(TOUCHING, solid.body.fit), blends, unread)
}

/** This part with [read]'s blends rows after its feature, told apart from [all] its solid has; null where it has none, and none could not be read. */
private fun Part.withRows(read: ReadBlends, all: List<Blend> = read.blends): BlendsAsFeatures? {
    val original = read.original
    val scope = "${original.id.value}/"
    val naming = PiecesNaming(read.body, all)
    val (part, rows) = rowsOf(underFirst(read.blends), read.near).fold(this to emptyList<FeatureId>()) { (at, rows), row ->
        val name = freeName(row.first().shape.title, at.features.map { it.name })
        val (next, id) = at.adding(name, featureOf(row, scope, read.near, naming), original.priority, original.element)
        next.updating(id) { it.standingAs(original) } to rows + id
    }
    return if (rows.isEmpty() && read.unread.isEmpty()) null else BlendsAsFeatures(part, rows, read.unread)
}

/** A [document] with its files' fillets and chamfers made rows, and [told], each that could not be read and why. */
class BlendsFound(val document: Document, val told: List<String>)

/**
 * This document, read from a file, with the fillets and chamfers of every solid its parts read from a file Fillet and
 * Chamfer rows ([withBlendsAsFeatures]), as part of reading it: once, before it is handed on, so the document changes
 * after only as its user changes it. The files are read once, side by side, into [evaluator], which keeps them for
 * evaluating the document ([Evaluator.lendFiles]): reading the rows reads no file again. Each solid's blends are read
 * by [tasks] beside every other's, of any part; the work is one pass over each solid's faces.
 */
fun Document.withBlendsAsFeatures(evaluator: Evaluator, tasks: Tasks = Tasks.ONE_BY_ONE): BlendsFound {
    evaluator.readAhead(this)
    val solids = parts.flatMap { part ->
        part.features.filter { (it.definition as? ImportedFeature)?.fromFile == true }.map { part to it }
    }
    val read = tasks.all(solids.map { (part, solid) -> { part.blendsRead(solid.id) { step -> evaluator.files.kept(part, step) } } })
    val byPart = solids.zip(read).groupBy({ it.first.first.id }, { (held, blends) -> held.second to blends })
    val found = parts.map { part ->
        byPart[part.id].orEmpty().fold(part to emptyList<String>()) { (at, told), (solid, blends) ->
            val lifted = blends?.let { at.withRows(it) }
            (lifted?.part ?: at) to told + lifted?.left.orEmpty().map { "${solid.name}: $it" }
        }
    }
    return BlendsFound(copy(parts = found.map { it.first }), found.flatMap { it.second })
}

/**
 * One blend of a solid as one feature makes it: a chain of linked fillets of one radius, or a chamfer, its [faces], the
 * two [sides] each of its pieces lies between, its [shape] and its [size], a chamfer's [second] distance along the
 * second side of each piece. A chain's fillets are its [pieces], a ball where they meet none of them.
 */
internal class Blend(
    val faces: Set<FaceName>,
    val sides: List<Pair<Set<FaceName>, Set<FaceName>>>,
    val shape: BlendShape,
    val size: Double,
    val second: Double = size,
    val pieces: List<BlendPiece> = emptyList(),
    val corner: BlendCorner? = null,
) {
    val sideFaces: Set<FaceName> = sides.flatMapTo(LinkedHashSet()) { it.first + it.second }

    /**
     * Whether it rounds or cuts an edge of [under], so was made after it: it has a face of that one for a side, while
     * that one, made when the edge was not there, has none of its faces for a side.
     */
    fun liesOver(under: Blend): Boolean = sideFaces.any { it in under.faces } && faces.none { it in under.sideFaces }
}

/**
 * The blends of [body]: its chains of fillets, and its chamfers; with why either could not be read, where it could not.
 * One pass over its faces.
 */
internal fun blendsOf(body: Body, tolerance: Tolerance): Pair<List<Blend>, List<String>> {
    val rounds = readOf { Rounds.withSwept(body, tolerance) }
    val cuts = readOf { Chamfers.of(body, tolerance) }
    val measured = rounds.getOrNull().orEmpty()
    val found = readOf { body.uprightRims(measured, tolerance) }
    val rims = found.getOrNull().orEmpty()
    val claimed = rims.flatMapTo(LinkedHashSet()) { it.faces + it.cap }
    val fillets = measured.groupBy { it.chain + it.face }.filterKeys { faces -> faces.none(claimed::contains) }.map { (faces, chain) ->
        Blend(faces, chain.map { it.sides }, BlendShape.FILLET, chain.first().radius, pieces = chain.map { BlendPiece(it.face, it.sides) })
    }
    val chamfers = cuts.getOrNull().orEmpty().filterNot { cut -> cut.any { it.faces.any(claimed::contains) } }.map { cut ->
        val (first, second) = cut.first().distances
        Blend(cut.flatMapTo(LinkedHashSet()) { it.faces }, cut.map { it.first to it.second }, BlendShape.CHAMFER, first, second)
    }
    val unread = listOfNotNull(
        rounds.exceptionOrNull()?.let { "its fillets stay as the file has them: the engine failed (${it.message})" },
        found.exceptionOrNull()?.let { "its rim corners could not be read: " + it.message },
        cuts.exceptionOrNull()?.let { "its chamfers stay as the file has them: the engine failed (${it.message})" },
    )
    val lifted = rims.map { rim ->
        val shape = if (rim.fillet) BlendShape.FILLET else BlendShape.CHAMFER
        Blend(rim.faces, listOf(setOf(rim.cap) to rim.sides), shape, rim.size, rim.second, corner = rim.corner)
    }
    return fillets + chamfers + lifted to unread
}

/** What [read] reads, or why it could not. Work dropped on the way is no failure to read: it stays dropped. */
private fun <T> readOf(read: () -> T): Result<T> = runCatching(read).onFailure { if (it is DroppedException) throw it }

private fun Body.uprightRims(rounds: List<Round>, tolerance: Tolerance): List<UprightRim> {
    val caps = LinkedHashSet<Face>()
    val beyond = LinkedHashMap<Face, Set<Face>>()
    rounds.forEach { round ->
        val wall = faceCalled(round.face) ?: return@forEach
        val tube = wall.surface as? Cylinder ?: return@forEach
        val patches = wall.edges.filter { it.curve is Circle }.flatMap(::facesOn).filter {
            it.surface is Cone || it.surface is Torus || it.surface is BSplineSurface
        }
        val cap = { face: Face -> (face.surface as? Plane)?.let { (it.frame.z cross tube.frame.z).length <= tolerance.angular } == true }
        val neighbours = patches.flatMap(::facesBeside)
        neighbours.filterTo(caps, cap)
        neighbours.filter { it !== wall && !cap(it) && (it.surface is Plane || it.surface is Cylinder) }.forEach { strip ->
            beyond.getOrPut(strip) { facesBeside(strip) }.filterTo(caps, cap)
        }
    }
    return caps.mapNotNull { UprightRim.read(this, it, tolerance) }
}

/**
 * [blends] ordered so that each comes after every blend it lies over, as they were put on: each placed once all it lies
 * over are, by a count of those left under each, so the order costs the links between them, not the blends cubed.
 */
private fun underFirst(blends: List<Blend>): List<Blend> {
    val bySide = LinkedHashMap<FaceName, MutableList<Blend>>()
    blends.forEach { blend -> blend.sideFaces.forEach { bySide.getOrPut(it) { ArrayList() } += blend } }
    // Each blend's blends lying over it: those with one of its faces for a side.
    val over = blends.associateWith { under ->
        under.faces.flatMap { bySide[it].orEmpty() }.filter { it !== under && it.liesOver(under) }.distinct()
    }
    val waiting = LinkedHashMap<Blend, Int>()
    over.values.forEach { above -> above.forEach { waiting[it] = (waiting[it] ?: 0) + 1 } }
    val ready = ArrayDeque(blends.filter { (waiting[it] ?: 0) == 0 })
    val order = ArrayList<Blend>(blends.size)
    while (ready.isNotEmpty()) {
        val next = ready.removeFirst()
        order += next
        over.getValue(next).forEach { above ->
            val left = waiting.getValue(above) - 1
            waiting[above] = left
            if (left == 0) ready += above
        }
    }
    // Blends laid over each other both ways round, as no file makes, go after the rest in the order they were read.
    return order + blends.filter { it !in order.toCollection(LinkedHashSet()) }
}

/**
 * [blends] as the rows that make them, in the order they go on. A chain of fillets running smoothly on into each other
 * is a row of its own, so a radius set in it changes that run and no other fillet the file made the same size. Chamfers
 * of one size one after another, none laid over another of them, are one row, as the edges a person picks at once.
 */
private fun rowsOf(blends: List<Blend>, near: Double): List<List<Blend>> = blends.fold(ArrayList<MutableList<Blend>>()) { rows, blend ->
    val last = rows.lastOrNull()?.takeIf { row ->
        val first = row.first()
        if (first.corner != null || blend.corner != null) return@takeIf false
        val same = first.shape == BlendShape.CHAMFER && blend.shape == BlendShape.CHAMFER &&
            sizeOf(first.size, near) == sizeOf(blend.size, near) && sizeOf(first.second, near) == sizeOf(blend.second, near)
        if (!same) return@takeIf false
        val even = sizeOf(first.size, near) == sizeOf(first.second, near)
        val sameSide = first.sides.first().first == blend.sides.first().first
        (even || sameSide) && row.none { blend.liesOver(it) }
    }
    if (last == null) rows += mutableListOf(blend) else last += blend
    rows
}

/**
 * How the fillets among [blends] of [body] name the edges they round: by their two faces, and where another chain rounds
 * an edge between the same two, by a point on the fillet too, so each chain's Fillet holds its own and no other.
 */
private class PiecesNaming(private val body: Body, blends: List<Blend>) {
    private val chains: Map<Set<FaceName>, Int> = blends
        .flatMap { blend -> blend.pieces.flatMap { piece -> piece.sides.pairs().map { (a, b) -> setOf(a, b) } }.distinct() }
        .groupingBy { it }.eachCount()

    fun edgesOf(blend: Blend, scope: String): List<EdgeReference> {
        val reference = { face: FaceName -> FaceReference(scope + face.value) }
        if (blend.pieces.isEmpty()) return blend.sides.flatMap { it.pairs() }.map { (a, b) -> EdgeReference(reference(a), reference(b)) }
        return blend.pieces.flatMap { piece ->
            piece.sides.pairs().map { (a, b) ->
                val near = if ((chains[setOf(a, b)] ?: 0) > 1) piece.pointOn(body) else null
                EdgeReference(reference(a), reference(b), near)
            }
        }
    }
}

/** A Fillet or Chamfer of [row]'s shape and size on every edge between a face on one side of one of its pieces and one on the other, its faces under [scope]. */
private fun featureOf(row: List<Blend>, scope: String, near: Double, naming: PiecesNaming): BlendFeature {
    val reference = { face: FaceName -> FaceReference(scope + face.value) }
    val edges = row.flatMap { naming.edgesOf(it, scope) }.distinct()
    val blend = row.first()
    val size = "${plainNumber(sizeOf(blend.size, near))} mm"
    val uneven = blend.shape == BlendShape.CHAMFER && sizeOf(blend.second, near) != sizeOf(blend.size, near)
    // A chamfer of two distances keeps its first along the first side of its first piece.
    return BlendFeature(
        edges,
        size,
        blend.shape,
        second = if (uneven) "${plainNumber(sizeOf(blend.second, near))} mm" else "",
        along = if (uneven) blend.sides.first().first.firstOrNull()?.let(reference) else null,
        corner = blend.corner ?: BlendCorner.TOOL_ACCURATE,
    )
}

/** What a feature of this shape is called, as one made here is. */
private val BlendShape.title: String get() = word.replaceFirstChar { it.uppercase() }

/** [radius] as the shortest decimal within [near] of it: the radius the file was drawn with. */
internal fun sizeOf(radius: Double, near: Double): Double = (0..MOST_PLACES).asSequence().map { places ->
    TEN.pow(places).let { scale -> round(radius * scale) / scale }
}.firstOrNull { abs(it - radius) <= near } ?: radius

/** The first of [base], "[base] 2", "[base] 3" and on that none of [taken] is. */
internal fun freeName(base: String, taken: Collection<String>): String {
    val names = taken.toCollection(LinkedHashSet())
    return generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base $it" }.first { it !in names }
}

private const val MOST_PLACES = 9
private const val TEN = 10.0
