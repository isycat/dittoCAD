package dittocad.model.evaluation

import dittocad.exchange.step.ImportedSolid
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Chamfers
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Rounds
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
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
 * A part whose solid read from a file now holds its fillets and chamfers as Fillet and Chamfer features (Model: closed
 * kinds, kinds the part already has): [part], with [rows] the blends made features, and [kept] the faces of blends left
 * on the solid, which a Fillet or Chamfer does not make again exactly.
 */
class BlendsAsFeatures(val part: Part, val rows: List<FeatureId>, val kept: List<FaceName>, val left: List<String> = emptyList())

/**
 * This part with the fillets and chamfers of [feature], a solid read from a file, made Fillet and Chamfer features, as
 * one made here is (Model: things): the solid stored as it stands with them taken off, sharp where each was, its faces
 * keeping the file's names, and each chain of linked fillets of one radius a Fillet after it, rounding the edges the
 * chain rounded, each chamfer of one distance a Chamfer cutting the edge it cut, one laid over another after that one.
 * A blend becomes a feature only where the feature makes the solid again exactly, every face where the file's lay and
 * its volume the same; any other stays on the solid, with every blend under it. Every face another feature reads is
 * renamed to the face now lying where it lay. Null where the feature is no single solid read from a file, or no blend
 * of it becomes a feature. [evaluator] makes each, keeping the file it reads.
 */
fun Part.withBlendsAsFeatures(feature: FeatureId, evaluator: Evaluator = Evaluator()): BlendsAsFeatures? {
    val original = featureOrNull(feature) ?: return null
    // A solid with faces moved or rotated is made as the file gives it, then moved: its blends stay as the file has them.
    val moved = original.faceLocations.isNotEmpty() || original.faceRotations.isNotEmpty()
    val read = (original.definition as? ImportedFeature)?.takeIf { it.fromFile && it.placing != null && !moved }
    val solid = read?.let { runCatching { evaluator.solidsOf(this, it.step) }.getOrNull()?.singleOrNull() }
    val whole = solid?.let { evaluator.ownBodyOf(original, this) }
    return whole?.let {
        val lifted = tried { Lifting(this, original, solid, it, evaluator).lifted() }
        lifted.failed?.let { why ->
            BlendsAsFeatures(this, emptyList(), emptyList(), listOf("its fillets and chamfers stay as the file has them: $why"))
        }
            ?: lifted.value
    }
}

/** What some work gave, [value], or why the kernel failed it, [failed]. */
private class Tried<T>(val value: T?, val failed: String?)

/**
 * What [work] gives, or why where the kernel throws reading or remaking a file's geometry rather than saying why: what
 * it was asked about then stays on the solid as the file has it, said so, and the file opens as read.
 */
private inline fun <T> tried(work: () -> T?): Tried<T> = runCatching(work).fold({ Tried(it, null) }) { failed ->
    // Only the kernel's own errors are told and gone past: running out of memory or stack is no answer about the file.
    if (failed !is RuntimeException) throw failed
    Tried(null, "the engine failed (${failed.message ?: failed::class.simpleName})")
}

/**
 * One blend of a solid as one feature makes it: a chain of linked fillets of one radius, or a chamfer of one distance,
 * its [faces], the two [sides] each of its pieces lies between, its [shape] and its [size].
 */
private class Blend(
    val faces: Set<FaceName>,
    val sides: List<Pair<Set<FaceName>, Set<FaceName>>>,
    val shape: BlendShape,
    val size: Double,
) {
    val sideFaces: Set<FaceName> = sides.flatMapTo(HashSet()) { it.first + it.second }

    /**
     * Whether it rounds or cuts an edge of [under], so was made after it: it has a face of that one for a side, while
     * that one, made when the edge was not there, has none of its faces for a side.
     */
    fun liesOver(under: Blend): Boolean = sideFaces.any { it in under.faces } && faces.none { it in under.sideFaces }

    /** [body] with it off, sharp where it was. */
    fun off(body: Body, tolerance: Tolerance): Body? = when (shape) {
        BlendShape.FILLET -> Rounds.remove(body, faces, tolerance)
        BlendShape.CHAMFER -> Heals.deleteFaces(body, faces, tolerance)
    }.let { (it as? Outcome.Done)?.value }

    /** [sharp] with it put back at [size] on the edges between its sides. */
    fun on(sharp: Body, size: Double, tolerance: Tolerance): Body? {
        val edges = sides.flatMap { (first, second) -> first.flatMap { a -> second.flatMap { b -> Blends.edgesBetween(sharp, a, b) } } }
        val made = edges.distinct().takeIf { it.isNotEmpty() }?.let {
            when (shape) {
                BlendShape.FILLET -> Blends.fillet(sharp, it, size, PUT_BACK, tolerance)
                BlendShape.CHAMFER -> Blends.chamfer(sharp, it, size, PUT_BACK, tolerance)
            }
        }
        return (made as? Outcome.Done)?.value
    }
}

/**
 * The blends of [body]: its chains of fillets, and its chamfers cut the one distance back on either side; with why
 * either could not be read, where it could not.
 */
private fun blendsOf(body: Body, near: Double, tolerance: Tolerance): Pair<List<Blend>, List<String>> {
    val rounds = tried { Rounds.withSwept(body, tolerance) }
    val cuts = tried { Chamfers.of(body, tolerance) }
    val fillets = rounds.value.orEmpty().groupBy { it.chain + it.face }.map { (faces, chain) ->
        Blend(faces, chain.map { it.sides }, BlendShape.FILLET, chain.first().radius)
    }
    val chamfers = cuts.value.orEmpty().filter { cut ->
        cut.all { abs(it.distances.first - it.distances.second) <= near }
    }.map { cut ->
        Blend(cut.flatMapTo(HashSet()) { it.faces }, cut.map { it.first to it.second }, BlendShape.CHAMFER, cut.first().distances.first)
    }
    val unread = listOfNotNull(
        rounds.failed?.let { "its fillets stay as the file has them: $it" },
        cuts.failed?.let { "its chamfers stay as the file has them: $it" },
    )
    return fillets + chamfers to unread
}

/**
 * [body] with [blend] off, where it of its size on the edges it blended makes [body] again: every face where one lay,
 * and the same volume; else null.
 */
private fun peeled(body: Body, blend: Blend, near: Double, tolerance: Tolerance): Tried<Body> = tried {
    val sharp = blend.off(body, tolerance)
    val again = sharp?.let { blend.on(it, sizeOf(blend.size, near), tolerance) }
    sharp.takeIf { again != null && sameSolid(body, again, near) }
}

/**
 * Whether [made] is [read] again: each face of either lying where a face of the other lies ([facesMatched]), and each
 * corner of either on an edge of the other. Faces lying where the other's lie and meeting at the same corners bound the
 * same solid, told without integrating its volume, which over a file's fitted faces takes seconds. A corner is asked to
 * lie on an edge, not at a corner, as a file may split an edge where nothing meets, or seat a closed edge's one corner
 * anywhere round it.
 */
private fun sameSolid(read: Body, made: Body, near: Double): Boolean = cornersOn(read, made, near) && cornersOn(made, read, near) &&
    facesMatched(read, made, near).values.none { it == null } && facesMatched(made, read, near).values.none { it == null }

/**
 * For each face of [read], the face of [made] that lies where it does, within [near]; null for one none does. The face
 * of its own name is asked first, on its surface where one of its edges runs. Any other lies where it does on the same
 * surface and holding a point inside it, or, as a file writes a fillet as a fitted patch where one made here is a torus,
 * holding each of the points inside it a face is first asked about ([interiorPoints]).
 */
private fun facesMatched(read: Body, made: Body, near: Double): Map<FaceName, FaceName?> {
    val tolerance = Tolerance(linear = near, angular = near / maxOf((read.bounds.max - read.bounds.min).length, 1.0))
    val named = made.faces.groupBy { it.name }
    return read.faces.associate { face ->
        val at = face.edges.firstOrNull()?.midpoint
        val own = named[face.name].orEmpty().firstOrNull { other ->
            other.surface === face.surface || (at != null && other.surface.coincidesWith(face.surface, tolerance, at))
        }
        face.name to (own ?: elsewhere(face, made, tolerance))?.name
    }
}

/** The face of [made] lying where [face] lies, not of its name: on its surface, or holding the points inside it. */
private fun elsewhere(face: Face, made: Body, tolerance: Tolerance): Face? {
    val inside = face.interiorPoints().take(POINTS_ASKED).takeIf { it.isNotEmpty() } ?: return null
    val holds = { other: Face, p: Vec3 -> other.bounds.contains(p, tolerance.linear) && other.locate(p, tolerance) != Containment.OUTSIDE }
    return made.faces.firstOrNull { other ->
        other.surface.coincidesWith(face.surface, tolerance, inside.first()) &&
            holds(other, inside.first())
    }
        ?: made.faces.firstOrNull { other ->
            inside.all { p -> abs(other.surface.signedDistance(p)) <= tolerance.linear && holds(other, p) }
        }
}

/** Whether each corner of [each] lies within [near] of an edge of [of]. */
private fun cornersOn(each: Body, of: Body, near: Double): Boolean = each.vertices.all { corner ->
    of.edges.any { edge -> edge.bounds.contains(corner.position, near) && edge.distanceTo(corner.position) <= near }
}

/** How far [p] lies from [this] edge, within its ends. */
private fun Edge.distanceTo(p: Vec3): Double {
    val period = curve.period
    val found = curve.parameter(p).let { t -> if (period == null) t else start + (t - start).mod(period) }
    val along = curve.point(found.coerceIn(minOf(start, end), maxOf(start, end))).distanceTo(p)
    return minOf(along, startVertex.position.distanceTo(p), endVertex.position.distanceTo(p))
}

/** The solid [solid] of [original], its own volume [whole] as read, with what of its blends a feature makes again made features. */
private class Lifting(val part: Part, val original: Feature, val solid: ImportedSolid, val whole: Body, val evaluator: Evaluator) {
    private val scope = "${original.id.value}/"
    private val near = maxOf(TOUCHING, whole.fit)
    private val tolerance = Tolerance.DEFAULT.over(solid.body)

    /**
     * The part with the solid's blends features where they can be, the faces of those left on it, and why each the
     * engine failed on, or whose sharp solid a file cannot hold, stays; null where nothing comes off and nothing failed.
     */
    fun lifted(): BlendsAsFeatures? {
        val (found, unread) = blendsOf(solid.body, near, tolerance)
        val blends = underFirst(found)
        val (steps, failed) = peeling(solid.body, blends.asReversed(), blends.asReversed(), emptyList(), emptyMap())
        // The most that come off, in the order they came off, whose sharp solid a file holds: the rest stay on the solid.
        val written = steps.indices.reversed().firstNotNullOfOrNull { last -> written(steps[last].second)?.let { last + 1 to it } }
        val off = steps.take(written?.first ?: 0).map { it.first }
        val unwritable = steps.drop(off.size).map { (blend, _) -> blend to "taken off, the solid left is one a STEP file cannot hold" }
        val left =
            unread + (failed.filterKeys { it !in off } + unwritable).map { (blend, why) -> "${told(blend)} stays as the file has it: $why" }
        // Each goes back on in the order they came off, last first, so each feature makes what its put-back made.
        val made = written?.let { (_, step) -> built(step, off.asReversed()) }
        val kept = blends.filter { it !in off }.flatMap { it.faces }.distinct().map { FaceName(scope + it.value) }
        return made?.let { (part, rows) -> BlendsAsFeatures(part, rows, kept, left) }
            ?: left.takeIf { it.isNotEmpty() }?.let { BlendsAsFeatures(part, emptyList(), kept, it) }
    }

    /** [blend] as a user reads it: what it is and the faces of the file it is. */
    private fun told(blend: Blend): String = "the ${blend.shape.word} ${blend.faces.joinToString { it.value }}"

    /**
     * [body] with what of [tried], latest first, comes off, each once every blend over it is off and only where a feature
     * puts it back, after [steps], each blend that came off with the solid it left; then again with what is left beside
     * one that came off, which may come off now its neighbour is gone, until nothing more does. With them, why the
     * engine failed each it failed on, [failed] those it failed on before.
     */
    private tailrec fun peeling(
        body: Body,
        tried: List<Blend>,
        left: List<Blend>,
        steps: List<Pair<Blend, Body>>,
        failed: Map<Blend, String>,
    ): Pair<List<Pair<Blend, Body>>, Map<Blend, String>> {
        val (now, failing) = tried.fold(emptyList<Pair<Blend, Body>>() to failed) { (now, failing), blend ->
            val blocked = left.any { other -> other !== blend && now.none { it.first === other } && other.liesOver(blend) }
            val peeled = if (blocked) null else peeled(now.lastOrNull()?.second ?: body, blend, near, tolerance)
            peeled?.value?.let { now + (blend to it) to failing } ?: (now to (peeled?.failed?.let { failing + (blend to it) } ?: failing))
        }
        if (now.isEmpty()) return steps to failing
        val rest = left.filter { blend -> now.none { it.first === blend } }
        val freed = now.flatMapTo(HashSet()) { (blend, _) -> blend.faces.flatMap { beside[it].orEmpty() } }
        val next = rest.filter { blend -> (blend.faces + blend.sideFaces).any { it in freed } }
        return peeling(now.last().second, next, rest, steps + now, failing)
    }

    /** A STEP file of the solid as [sharp], its faces keeping their names; null where an edge of it is one a file cannot hold. */
    private fun written(sharp: Body): String? {
        val kept = sharp.faces.mapTo(HashSet()) { it.name }
        val solids = listOf(StepSolid(solid.name, sharp, solid.colour, solid.faceColours.filterKeys { it in kept }))
        return try {
            StepExport.write(solid.name, solids, "")
        } catch (_: IllegalStateException) {
            null
        }
    }

    /** The faces of the solid as read that share an edge with each. */
    private val beside: Map<FaceName, Set<FaceName>> by lazy {
        val byEdge = solid.body.faces.flatMap { face -> face.edges.map { it to face.name } }.groupBy({ it.first }, { it.second })
        solid.body.faces.associate { face -> face.name to face.edges.flatMapTo(HashSet()) { byEdge[it].orEmpty() } }
    }

    /**
     * The part with the solid stored as [step], [blends] off it, and [blends], in the order they go on, features after
     * it, with those features; null where it does not make the solid again.
     */
    private fun built(step: String, blends: List<Blend>): Pair<Part, List<FeatureId>>? {
        val start = part.updating(original.id) { it.copy(definition = (it.definition as ImportedFeature).copy(step = step)) }
        // Each row blends the faces lying where its sides lay as the features before it leave them.
        val (built, rows) = rowsOf(blends).fold(start to emptyList<FeatureId>()) { (at, rows), row ->
            val names = if (rows.isEmpty()) emptyMap() else namesOn(at, rows) ?: return null
            val name = freeName(row.first().shape.title, at.features.map { it.name })
            val (next, id) = at.adding(name, featureOf(row, names) ?: return null, original.priority, original.element)
            next.updating(id) { it.standingAs(original) } to rows + id
        }
        val made = evaluator.ownBodyOf(built.feature(original.id), built, rows.map(built::feature))?.takeIf { sameSolid(whole, it, near) }
        return made?.let {
            val names = facesMatched(whole, it, near)
            val renamed = names.entries.filter { (from, to) -> from != to }.associate { (from, to) -> from.value to checkNotNull(to).value }
            (if (renamed.isEmpty()) built else built.renamingFaces(original.id, renamed)) to rows
        }?.takeIf { (renamed, rows) -> readsNoBlend(built, renamed, rows) }
    }

    /**
     * Whether no feature of [before] but the solid and its new features [rows] reads a face [after] renamed: one that
     * read a blend of the file would read a face of a feature, which is not what it was made on, so the blends stay.
     */
    private fun readsNoBlend(before: Part, after: Part, rows: List<FeatureId>): Boolean = before.features.all { feature ->
        feature.id == original.id || feature.id in rows || after.featureOrNull(feature.id) == feature
    }

    /**
     * [blends] as the features that make them, in the order they go on: blends of one shape and size one after another,
     * none laid over another of them, are one feature, as the edges a person picks at once.
     */
    private fun rowsOf(blends: List<Blend>): List<List<Blend>> = blends.fold(emptyList<List<Blend>>()) { rows, blend ->
        val last = rows.lastOrNull()?.takeIf { row ->
            val same = row.first().shape == blend.shape && sizeOf(row.first().size, near) == sizeOf(blend.size, near)
            same && row.none { blend.liesOver(it) }
        }
        if (last == null) rows + listOf(listOf(blend)) else rows.dropLast(1) + listOf(last + blend)
    }

    /**
     * The name each face of the solid as read has on [at] with the features [rows] on it, where it lies there: a face
     * of the blends yet to come lies nowhere. Null where [at] makes no volume.
     */
    private fun namesOn(at: Part, rows: List<FeatureId>): Map<FaceName, FaceName>? {
        val made = evaluator.ownBodyOf(at.feature(original.id), at, rows.map(at::feature)) ?: return null
        return facesMatched(whole, made, near).mapNotNull { (read, there) -> there?.let { read to it } }.toMap()
    }

    /** A Fillet or Chamfer of [row]'s shape and size on every edge between a face on one side of one of its pieces and one on the other. */
    private fun featureOf(row: List<Blend>, names: Map<FaceName, FaceName>): BlendFeature? {
        val reference = { face: FaceName -> FaceReference(names[FaceName(scope + face.value)]?.value ?: (scope + face.value)) }
        val edges = row.flatMap { blend ->
            blend.sides.flatMap { (first, second) -> first.flatMap { a -> second.map { b -> EdgeReference(reference(a), reference(b)) } } }
        }.distinct()
        val blend = row.first()
        return edges.takeIf { it.isNotEmpty() }?.let { BlendFeature(it, "${plainNumber(sizeOf(blend.size, near))} mm", blend.shape) }
    }
}

/** [blends] ordered so that each comes after every blend it lies over, as they were put on. */
private fun underFirst(blends: List<Blend>): List<Blend> = generateSequence(emptyList<Blend>() to blends) { (done, left) ->
    left.takeIf { it.isNotEmpty() }?.let {
        val next = left.firstOrNull { blend -> left.none { other -> other !== blend && blend.liesOver(other) } } ?: left.first()
        done + next to left.filter { it !== next }
    }
}.last().first

/** What a feature of this shape is called, as one made here is. */
private val BlendShape.title: String get() = word.replaceFirstChar { it.uppercase() }

/** [radius] as the shortest decimal within [near] of it: the radius the file was drawn with. */
private fun sizeOf(radius: Double, near: Double): Double = (0..MOST_PLACES).asSequence().map { places ->
    TEN.pow(places).let { scale -> round(radius * scale) / scale }
}.firstOrNull { abs(it - radius) <= near } ?: radius

/** The first of [base], "[base] 2", "[base] 3" and on that none of [taken] is. */
private fun freeName(base: String, taken: Collection<String>): String =
    generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base $it" }.first { it !in taken }

private const val MOST_PLACES = 9
private const val TEN = 10.0

// How many points inside a face are asked to lie on another written another way: the middles and thirds of its chords.
private const val POINTS_ASKED = 9

// The name of a blend put back to check it, never kept.
private const val PUT_BACK = "put back"

/** A [document] with its files' fillets and chamfers made features where they can be, and [told], each left and why. */
class BlendsFound(val document: Document, val told: List<String>)

/**
 * This document with the fillets and chamfers of every solid its parts read from a file made Fillet and Chamfer
 * features where one makes them again exactly ([withBlendsAsFeatures]), as a file is imported, the same document where
 * none is; and for the user, each that stays on its solid because the engine failed on it, by the solid's name.
 */
fun Document.withBlendsAsFeatures(): BlendsFound {
    val found = parts.map { part ->
        val evaluator = Evaluator()
        part.features.filter {
            (it.definition as? ImportedFeature)?.fromFile == true
        }.fold(part to emptyList<String>()) { (at, told), solid ->
            val lifted = at.withBlendsAsFeatures(solid.id, evaluator)
            (lifted?.part ?: at) to told + lifted?.left.orEmpty().map { "${solid.name}: $it" }
        }
    }
    val parts = found.map { it.first }
    val document = if (parts.zip(this.parts).all { (now, was) -> now === was }) this else copy(parts = parts)
    return BlendsFound(document, found.flatMap { it.second })
}
