package dittocad.model.evaluation

import dittocad.code.units.Quantity
import dittocad.constraints.AngleLimit
import dittocad.constraints.Assembly
import dittocad.constraints.AssemblySolver
import dittocad.constraints.LinearLimit
import dittocad.constraints.Motion
import dittocad.constraints.Placement
import dittocad.constraints.Reference
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.Joint
import dittocad.model.document.PartId
import dittocad.model.document.PartPlace
import dittocad.model.document.placing
import dittocad.constraints.PartId as Placed

/**
 * Where a document's parts go so its joints hold: each part's [placements], the joints that cannot hold with why, by
 * their place among the document's joints, and how many ways the parts can still move ([freedom]) and how, where they hold.
 */
data class Joined(
    val placements: Map<PartId, Transform>,
    val problems: Map<Int, Problem>,
    val freedom: Int,
    /** How each part its joints leave free can still move, each way on its own; a part not here is held fast or free. */
    val motions: Map<PartId, List<Motion>> = emptyMap(),
    /** The joints, by their place among the document's, that the others already hold: they hold, and change nothing. */
    val redundant: Set<Int> = emptySet(),
) {
    /** The pieces the joints were placed in, each on its own, to place again only those of parts placed anew; null where they collide. */
    internal var pieces: JointPieces? = null

    /** Parts reached by the joints, including the rest of each rigid board they hold. */
    val reached: Set<PartId> get() = pieces?.reached ?: (placements as? JointPlaces)?.reached ?: placements.keys

    /** How many parts' places this placing set: every part's where all were placed, else those of the pieces placed again. */
    var partsPlaced: Int = placements.size
        internal set

    /** How many joints were gone over to carry the placing on past parts taken away: work, counted. */
    var jointsGoneOver: Int = 0
        internal set
}

/** A drag of [part] by its point [grabbed], in its own coordinates, toward [target] in the document's. */
data class Pull(val part: PartId, val grabbed: Vec3, val target: Vec3)

/**
 * What the parts are made of as they are now: each one's bodies, where each of its elements' origins stands in it, and
 * the sizes a joint may be written with.
 */
internal class Made(
    val bodiesOf: (PartId) -> Collection<Volume>,
    val originOf: (PartId, ElementId?) -> Vec3,
    val parameters: Map<String, Quantity>,
)

/** The stops joints set: how far apart two faces may turn, and how far a face may lie from a flat face. */
internal class Stops {
    val turns = mutableListOf<AngleLimit>()
    val slides = mutableListOf<LinearLimit>()
}

/** Where origins stand with nothing said of them: each at its part's own. */
internal val NO_ORIGINS: (PartId, ElementId?) -> Vec3 = { _, _ -> Vec3.ZERO }

/**
 * Places a document's parts so its joints hold. No part is fixed by being first: every part moves (report 654); placing
 * the joints alone, the parts held move as little as they need, the first of them kept as it stands.
 */
object Joining {
    /**
     * [document]'s parts placed so its joints hold, starting from where they are placed now: each part's faces are its
     * bodies' as [bodiesOf] gives them, in its own coordinates, and a size is written with [parameters]. A joint that
     * cannot be made, a face gone or of the wrong kind, says why and holds nothing; where the joints cannot all hold
     * together, those that collide say so and the parts stay where they are.
     */
    fun placed(
        document: Document,
        bodiesOf: (PartId) -> Collection<Volume>,
        parameters: Map<String, Quantity>,
        originOf: (PartId, ElementId?) -> Vec3 = NO_ORIGINS,
    ): Joined {
        val made = Made(bodiesOf, originOf, parameters)
        val start = JointPlaces(document, emptyMap())
        val problems = mutableMapOf<Int, Problem>()
        val holds = JointHolds(made, problems)
        val relations = holds.relationsOf(document, start)
        // Stops hold nothing where the parts stand; only whether they can be made is told here.
        holds.stopsOf(document, start)
        if (relations.isEmpty()) {
            return Joined(start, problems, 0).also {
                it.pieces = JointPieces.none(document)
                it.partsPlaced = 0
            }
        }
        JointPieces.placed(document, start, relations, problems)?.let { return it }
        val parts = relations.flatMap { (_, relation) -> relation.references.map { PartId(it.part.value) } }
        val all = document.boardRelations(parts) + relations.map { it.second }
        val reached = all.flatMapTo(linkedSetOf()) { relation -> relation.references.map { it.part } }
        val first = reached.minBy { document.partPlaces.getValue(PartId(it.value)) }
        val assembly = Assembly(reached.associateWith { start.getValue(PartId(it.value)) }, setOf(first), all)
        return when (val placement = AssemblySolver(TOLERANCE).place(assembly)) {
            is Placement.Solved -> Joined(
                JointPlaces(document, placement.placements.mapKeys { PartId(it.key.value) }),
                problems,
                placement.freedom,
                placement.motions.mapKeys { PartId(it.key.value) },
                relations.filter { it.second in placement.redundant }.map { it.first }.toSet(),
            ).also { it.partsPlaced = reached.size }
            is Placement.Conflict -> {
                val colliding = relations.filter { it.second in placement.conflicting }.map { it.first }
                val names = colliding.map { document.joints[it].name }
                colliding.forEach { index ->
                    val others = names.filter { it != document.joints[index].name }.ifEmpty { listOf("the others") }
                    problems[index] = Problem(
                        "${document.joints[index].name} cannot hold together with ${wordList(others)}: " +
                            "no place of the parts satisfies them all",
                        remedy = "change or remove one of ${wordList(names)}",
                    )
                }
                Joined(start, problems, 0).also { it.partsPlaced = 0 }
            }
        }
    }

    /**
     * [document]'s parts placed so its joints hold, as [placed] places them, [previous] being how they were placed in the
     * document this one is with only the parts [moved] placed elsewhere: the pieces of those parts placed again, every
     * other as [previous] placed it. Null where [previous] cannot be carried on so, when [placed] places them all.
     * Scales with the pieces of the parts moved.
     */
    fun placedAgain(
        document: Document,
        bodiesOf: (PartId) -> Collection<Volume>,
        parameters: Map<String, Quantity>,
        previous: Joined,
        moved: Set<PartId>,
        originOf: (PartId, ElementId?) -> Vec3 = NO_ORIGINS,
    ): Joined? = previous.pieces?.placedAgain(document, Made(bodiesOf, originOf, parameters), previous, moved)

    /**
     * [document]'s parts placed so its joints hold, as [placed] places them, [previous] being how they were placed in the
     * document this one is with only the parts [gone] taken away, and their joints with them: the pieces that held them
     * placed again, every other as [previous] placed it. Null where [previous] cannot be carried on so, when [placed]
     * places them all. Scales with the pieces of the parts taken away.
     */
    fun placedWithout(
        document: Document,
        bodiesOf: (PartId) -> Collection<Volume>,
        parameters: Map<String, Quantity>,
        previous: Joined,
        gone: Set<PartId>,
        originOf: (PartId, ElementId?) -> Vec3 = NO_ORIGINS,
    ): Joined? = previous.pieces?.placedWithout(document, Made(bodiesOf, originOf, parameters), previous, gone)

    /**
     * Where [pull]'s part and the parts its joints reach go as it is dragged, its point grabbed, in its own coordinates,
     * taken as near the target as its joints let it, every joint then holding: a part no joint holds goes straight there;
     * null where the joints cannot hold. Every part not given stays where it is. A drag of many steps keeps one [Dragging].
     */
    fun dragged(
        document: Document,
        bodiesOf: (PartId) -> Collection<Volume>,
        parameters: Map<String, Quantity>,
        pull: Pull,
        originOf: (PartId, ElementId?) -> Vec3 = NO_ORIGINS,
    ): Map<PartId, Transform>? = Dragging(document, bodiesOf, parameters, pull.part, originOf).step(document, pull)

    /** [words] as said: "a", "a and b", "a, b and c". */
    private fun wordList(words: List<String>): String =
        if (words.size <= 1) words.joinToString() else words.dropLast(1).joinToString(", ") + " and " + words.last()

    /** Where [part] is placed in [document]: as its place says, else where its own features put it. */
    fun placementOf(document: Document, part: PartId): Transform = document.placesByPart[part]?.let(::transformOf) ?: Transform.IDENTITY

    /** [placement] written as a place of [part]. */
    fun placeOf(part: PartId, placement: Transform): PartPlace {
        val (origin, x, y) = listOf(placement.translation, placement.direction(Vec3.X), placement.direction(Vec3.Y))
        return PartPlace(part, listOf(origin.x, origin.y, origin.z), listOf(x.x, x.y, x.z), listOf(y.x, y.y, y.z))
    }

    /**
     * [document] with each part placed as [placements] says, and every pattern's copies placed from their sources as they
     * then stand, in one change of the document's places ([Document.placing]).
     */
    fun placing(document: Document, placements: Map<PartId, Transform>): Document {
        val written = LinkedHashMap<PartId, PartPlace>()
        for ((part, at) in placements) written[part] = placeOf(part, at)
        // Copies of a pattern follow their sources, placed as they are written.
        val copies = document.patternPlaces { source -> written[source]?.let(::transformOf) ?: placementOf(document, source) }
        for (copy in copies) written[copy.part] = copy
        return document.placing(written.values)
    }

    private fun transformOf(place: PartPlace): Transform = transformOf(place.origin, place.x, place.y)

    /** The placement that puts an origin at [origin], its X along [x] and its Y along [y], each three numbers. */
    fun transformOf(origin: List<Double>, x: List<Double>, y: List<Double>): Transform {
        val (at, xAxis, yAxis) = listOf(origin, x, y).map { Vec3(it[0], it[1], it[2]) }
        val z = xAxis cross yAxis
        return Transform(Vec3(xAxis.x, yAxis.x, z.x), Vec3(xAxis.y, yAxis.y, z.y), Vec3(xAxis.z, yAxis.z, z.z), at)
    }

    /** Why a joint holds nothing, thrown where that is found. */
    internal class Refused(val problem: Problem) : Exception(problem.message)

    internal fun refused(joint: Joint, why: String, fix: String): Nothing = throw Refused(Problem("${joint.name}: $why", remedy = fix))

    internal fun axisOf(reference: Reference): Reference.Axis? = when (reference) {
        is Reference.Axis -> reference
        is Reference.PlaneFace -> Reference.Axis(reference.part, reference.origin, reference.normal)
        is Reference.Point -> null
    }

    internal const val TOLERANCE = 1e-9
}

/** Read placements by id. Only a reader asking for the whole map needs them in document order. */
internal class JointPlaces(document: Document, private val solved: Map<PartId, Transform>) : AbstractMap<PartId, Transform>() {
    private val indices = document.partPlaces
    private val places = document.placesByPart
    private val count = document.parts.size

    val reached: Set<PartId> get() = solved.keys

    override val size: Int get() = indices.size

    override fun containsKey(key: PartId): Boolean = key in indices

    override fun get(key: PartId): Transform? = when {
        key !in indices -> null
        else -> solved[key] ?: places[key]?.let { Joining.transformOf(it.origin, it.x, it.y) } ?: Transform.IDENTITY
    }

    override val entries: Set<Map.Entry<PartId, Transform>> by lazy {
        val order = arrayOfNulls<PartId>(count)
        indices.forEach { (part, at) -> order[at] = part }
        order.filterNotNull().associateWith { getValue(it) }.entries
    }
}
