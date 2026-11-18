package dittocad.model.evaluation

import dittocad.code.Checked
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.constraints.AngleLimit
import dittocad.constraints.Assembly
import dittocad.constraints.AssemblySolver
import dittocad.constraints.LinearLimit
import dittocad.constraints.Motion
import dittocad.constraints.Placement
import dittocad.constraints.Reference
import dittocad.constraints.Relation
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.Joint
import dittocad.model.document.JointKind
import dittocad.model.document.PartFace
import dittocad.model.document.PartId
import dittocad.model.document.PartPlace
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
)

/** A drag of [part] by its point [grabbed], in its own coordinates, toward [target] in the document's. */
data class Pull(val part: PartId, val grabbed: Vec3, val target: Vec3)

/** What the parts are made of as they are now: each one's bodies, and where each of its elements' origins stands in it. */
private class Made(val bodiesOf: (PartId) -> Collection<Body>, val originOf: (PartId, ElementId?) -> Vec3)

/** Where origins stand with nothing said of them: each at its part's own. */
private val NO_ORIGINS: (PartId, ElementId?) -> Vec3 = { _, _ -> Vec3.ZERO }

/**
 * Places a document's parts so its joints hold. No part is fixed by being first: every part moves (report 654); placing
 * the joints alone, the parts held move as little as they need, the first of them kept as it stands.
 */
object Joining {
    /**
     * [document]'s parts placed so its joints hold, starting from where they are placed now: each part's faces are its
     * bodies' as [bodiesOf] gives them, in its own coordinates, and a size is written with [parameters]. A joint that
     * cannot be made, a face gone or of the wrong kind, says why and holds nothing; where the joints cannot all hold
     * together, those that clash say so and the parts stay where they are.
     */
    fun placed(
        document: Document,
        bodiesOf: (PartId) -> Collection<Body>,
        parameters: Map<String, Quantity>,
        originOf: (PartId, ElementId?) -> Vec3 = NO_ORIGINS,
    ): Joined {
        val made = Made(bodiesOf, originOf)
        val start = startOf(document)
        val problems = mutableMapOf<Int, Problem>()
        val relations = relationsOf(document, made, parameters, problems, start)
        // Stops hold nothing where the parts stand; only whether they can be made is told here.
        stopsOf(document, made, parameters, problems, start)
        if (relations.isEmpty()) return Joined(start, problems, 0)
        val assembly = Assembly(start.mapKeys { Placed(it.key.value) }, groundedOf(document, relations, null), relations.map { it.second })
        return when (val placement = AssemblySolver(TOLERANCE).place(assembly)) {
            is Placement.Solved -> Joined(
                placement.placements.mapKeys { PartId(it.key.value) },
                problems,
                placement.freedom,
                placement.motions.mapKeys { PartId(it.key.value) },
                relations.filter { it.second in placement.redundant }.map { it.first }.toSet(),
            )
            is Placement.Conflict -> {
                val clashing = relations.filter { it.second in placement.conflicting }.map { it.first }
                val names = clashing.map { document.joints[it].name }
                clashing.forEach { index ->
                    val others = names.filter { it != document.joints[index].name }.ifEmpty { listOf("the others") }
                    problems[index] = Problem(
                        "${document.joints[index].name} cannot hold together with ${wordList(others)}: " +
                            "no place of the parts satisfies them all",
                        remedy = "change or remove one of ${wordList(names)}",
                    )
                }
                Joined(start, problems, 0)
            }
        }
    }

    /**
     * Where [document]'s parts go as [pull]'s part is dragged, its point grabbed, in its own coordinates, taken as near
     * the target as its joints let it, every joint then holding: a part no joint holds goes straight there; null for the
     * where the joints cannot hold. The parts [holding] names stay where they are.
     */
    fun dragged(
        document: Document,
        bodiesOf: (PartId) -> Collection<Body>,
        parameters: Map<String, Quantity>,
        pull: Pull,
        originOf: (PartId, ElementId?) -> Vec3 = NO_ORIGINS,
        holding: Set<PartId> = emptySet(),
    ): Map<PartId, Transform>? {
        val made = Made(bodiesOf, originOf)
        val (part, grabbed, target) = pull
        val start = startOf(document)
        val relations = relationsOf(document, made, parameters, mutableMapOf(), start)
        val held = relations.any { (_, relation) -> relation.references.any { it.part.value == part.value } }
        if (!held) {
            val at = start.getValue(part)
            return start + (part to (Transform.translation(target - at.point(grabbed)) after at))
        }
        val (turns, slides) = stopsOf(document, made, parameters, mutableMapOf(), start)
        val assembly = Assembly(
            start.mapKeys { Placed(it.key.value) },
            groundedOf(document, relations, part) + holding.map { Placed(it.value) },
            relations.map { it.second },
            turns,
            slides,
        )
        val placement = AssemblySolver(TOLERANCE).drag(assembly, Placed(part.value), grabbed, target)
        return (placement as? Placement.Solved)?.placements?.mapKeys { PartId(it.key.value) }
    }

    /** [words] as said: "a", "a and b", "a, b and c". */
    private fun wordList(words: List<String>): String =
        if (words.size <= 1) words.joinToString() else words.dropLast(1).joinToString(", ") + " and " + words.last()

    private fun startOf(document: Document) = document.parts.associate { part -> part.id to placementOf(document, part.id) }

    /** The relations [document]'s joints hold, by their place among them; why each that holds nothing does not, into [problems]. */
    private fun relationsOf(
        document: Document,
        made: Made,
        parameters: Map<String, Quantity>,
        problems: MutableMap<Int, Problem>,
        placements: Map<PartId, Transform>,
    ): List<Pair<Int, Relation>> = document.joints.flatMapIndexed { index, joint ->
        if (joint.holds.stops && joint.at == null) return@flatMapIndexed emptyList()
        try {
            if (joint.holds.limits) {
                val at = joint.at?.let { valueOf(joint, it, parameters) }
                Hinging.relationsOf(joint, endsOf(joint, made), placements, at).map { index to it }
            } else {
                listOf(index to relationOf(joint, made, parameters, placements))
            }
        } catch (refused: Refused) {
            emptyList<Pair<Int, Relation>>().also { problems[index] = refused.problem }
        }
    }

    /**
     * The stops [document]'s joints set, as the parts stand at [placements]: how far apart two faces may turn, and how far
     * a face may lie from a flat face; why each that sets none does not, into [problems].
     */
    private fun stopsOf(
        document: Document,
        made: Made,
        parameters: Map<String, Quantity>,
        problems: MutableMap<Int, Problem>,
        placements: Map<PartId, Transform>,
    ): Pair<List<AngleLimit>, List<LinearLimit>> {
        val turns = mutableListOf<AngleLimit>()
        val slides = mutableListOf<LinearLimit>()
        document.joints.forEachIndexed { index, joint ->
            if (joint.holds.limits && joint.value != joint.upTo && joint.at == null) {
                try {
                    val (low, high) = listOf(joint.value, joint.upTo).map { valueOf(joint, it, parameters) }.sorted()
                    Hinging.limitOf(joint, endsOf(joint, made), placements, low, high)?.let {
                        if (it is AngleLimit) turns += it else slides += it as LinearLimit
                    }
                } catch (refused: Refused) {
                    problems[index] = refused.problem
                }
            }
            if (!joint.holds.stops || joint.at != null) return@forEachIndexed
            try {
                val (a, b) = endsOf(joint, made)
                val near = valueOf(joint, joint.value, parameters)
                val far = valueOf(joint, joint.upTo, parameters)
                val (low, high) = minOf(near, far) to maxOf(near, far)
                if (joint.holds == JointKind.SLIDE_STOPS) {
                    val plane = a as? Reference.PlaneFace ?: refused(joint, "its first face is not flat, to measure from", FLAT)
                    slides += LinearLimit(plane, pointOf(b), low, high)
                } else {
                    val one = axisOf(a) ?: refused(joint, NO_AXIS, FLAT)
                    val other = axisOf(b) ?: refused(joint, NO_AXIS, FLAT)
                    turns += AngleLimit(one, other, low, high, aboutOf(one, other, placements))
                }
            } catch (refused: Refused) {
                problems[index] = refused.problem
            }
        }
        return turns to slides
    }

    /** The way [one] and [other] turn apart as the parts stand at [placements]: square to both. */
    private fun aboutOf(one: Reference.Axis, other: Reference.Axis, placements: Map<PartId, Transform>): Vec3 {
        val a = one.placed(placements[PartId(one.part.value)] ?: Transform.IDENTITY).direction
        val b = other.placed(placements[PartId(other.part.value)] ?: Transform.IDENTITY).direction
        return (a cross b).takeIf { it.length > ALONG }?.normalized() ?: a.anyPerpendicular()
    }

    private fun pointOf(reference: Reference): Reference.Point = when (reference) {
        is Reference.Point -> reference
        is Reference.PlaneFace -> Reference.Point(reference.part, reference.origin)
        is Reference.Axis -> Reference.Point(reference.part, reference.origin)
    }

    /**
     * The parts that stay where they are while the joints are solved: every part but [moving], which goes as its joints
     * let it; with nothing moved, those no joint holds and the first part one does, as it stands now, for the others to
     * be placed from.
     */
    private fun groundedOf(document: Document, relations: List<Pair<Int, Relation>>, moving: PartId?): Set<Placed> {
        val all = document.parts.map { Placed(it.id.value) }
        if (moving != null) return all.filter { it.value != moving.value }.toSet()
        val joined = relations.flatMap { (_, relation) -> relation.references.map { it.part } }.toSet()
        return all.filter { it !in joined || it == all.firstOrNull { held -> held in joined } }.toSet()
    }

    /** Where [part] is placed in [document]: as its place says, else where its own features put it. */
    fun placementOf(document: Document, part: PartId): Transform = document.placesByPart[part]?.let(::transformOf) ?: Transform.IDENTITY

    /** [placement] written as a place of [part]. */
    fun placeOf(part: PartId, placement: Transform): PartPlace {
        val (origin, x, y) = listOf(placement.translation, placement.direction(Vec3.X), placement.direction(Vec3.Y))
        return PartPlace(part, listOf(origin.x, origin.y, origin.z), listOf(x.x, x.y, x.z), listOf(y.x, y.y, y.z))
    }

    /** [document] with each part placed as [placements] says. */
    fun placing(document: Document, placements: Map<PartId, Transform>): Document {
        val moved = placements
        // Copies of a pattern follow their sources.
        return document.copy(places = document.places.filterNot { it.part in moved } + moved.map { (part, at) -> placeOf(part, at) })
            .placingPatterns()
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

    /** What [joint] holds, as a relation between its parts' faces; [Refused] where it cannot be made. */
    private fun relationOf(joint: Joint, made: Made, parameters: Map<String, Quantity>, placements: Map<PartId, Transform>): Relation {
        val (a, b) = endsOf(joint, made)
        return when (joint.holds) {
            JointKind.TANGENT -> tangent(joint, a, b, made)
            JointKind.SLIDE_STOPS, JointKind.TURN_STOPS -> driven(joint, a, b, valueOf(joint, checkNotNull(joint.at), parameters))
            // Held as they stand: the second where it is from the first.
            JointKind.FIXED -> {
                val (one, other) = listOf(joint.a.part, joint.b.part).map { placements[it] ?: Transform.IDENTITY }
                // Two origins held as one, their axes running the same way; else held as they stand.
                val relative = if (a is Reference.Point && b is Reference.Point && listOf(joint.a, joint.b).all { it.isOrigin }) {
                    Transform.translation(a.position - b.position)
                } else {
                    one.inverse() after other
                }
                Relation.Fixed(Reference.Point(a.part, Vec3.ZERO), Reference.Point(b.part, Vec3.ZERO), relative)
            }
            else -> heldBy(joint, a, b, if (joint.holds.sized) valueOf(joint, joint.value, parameters) else 0.0)
        }
    }

    /** Stops [joint] held at [value]: the second end that far from the first's plane, or turned that far from it. */
    private fun driven(joint: Joint, a: Reference, b: Reference, value: Double): Relation = if (joint.holds == JointKind.SLIDE_STOPS) {
        val plane = a as? Reference.PlaneFace ?: refused(joint, "its first face is not flat, to measure from", FLAT)
        Relation.Offset(plane, pointOf(b), value)
    } else {
        Relation.Angle(axisOf(a) ?: refused(joint, NO_AXIS, FLAT), axisOf(b) ?: refused(joint, NO_AXIS, FLAT), value)
    }

    /** A round face of one end resting on the flat face of the other, either way round. */
    private fun tangent(joint: Joint, a: Reference, b: Reference, made: Made): Relation {
        val (flat, round, end) = when {
            a is Reference.PlaneFace && b is Reference.Axis -> Triple(a, b, joint.b)
            b is Reference.PlaneFace && a is Reference.Axis -> Triple(b, a, joint.a)
            else -> refused(
                joint,
                "it rests a round face on a flat one, and its faces are not one of each",
                "pick a flat face and a round one",
            )
        }
        val radius = (faceOf(end, made)?.surface as? Cylinder)?.radius ?: refused(joint, NOT_ROUND, ROUND)
        return Relation.Tangent(flat, round, radius)
    }

    /** The references [joint]'s two faces offer, each on its own part; [Refused] where they are of one part or not there. */
    private fun endsOf(joint: Joint, made: Made): Pair<Reference, Reference> {
        if (joint.a.part == joint.b.part) refused(joint, "its two faces are of one part", "join faces of two parts")
        val (a, b) = listOf(joint.a, joint.b).mapIndexed { index, end ->
            if (end.isOrigin) return@mapIndexed originReference(joint, end, made, index == 1)
            faceOf(end, made)?.let { Reference.of(Placed(end.part.value), it) }
                ?: refused(joint, "the face ${end.face} of ${end.part} is not there", "join faces the parts have")
        }
        return a to b
    }

    /**
     * The origin [end] names as [joint] holds it: its plane, square to the part's Z, for a mate, the second end's facing
     * down so the two lie as one; its Z axis for joints that hold axes; the point itself for a stop's far end.
     */
    private fun originReference(joint: Joint, end: PartFace, made: Made, second: Boolean): Reference {
        val part = Placed(end.part.value)
        val at = made.originOf(end.part, end.originOf)
        return when (joint.holds) {
            JointKind.MATE, JointKind.DISTANCE -> Reference.PlaneFace(part, at, if (second) -Vec3.Z else Vec3.Z)
            JointKind.SLIDE_STOPS -> if (second) Reference.Point(part, at) else Reference.PlaneFace(part, at, Vec3.Z)
            JointKind.FIXED, JointKind.BALL -> Reference.Point(part, at)
            JointKind.TANGENT -> refused(joint, "an origin has no round face to rest", "rest a round face on a flat one")
            else -> Reference.Axis(part, at, Vec3.Z)
        }
    }

    /** The relation [joint] holds between references [a] and [b], at [value] where it holds to one. */
    private fun heldBy(joint: Joint, a: Reference, b: Reference, value: Double): Relation = when (joint.holds) {
        JointKind.MATE, JointKind.DISTANCE ->
            if (a is Reference.PlaneFace && b is Reference.PlaneFace) Relation.Mate(a, b, value) else refused(joint, NOT_FLAT, FLAT)
        JointKind.CONCENTRIC ->
            if (a is Reference.Axis && b is Reference.Axis) Relation.Concentric(a, b) else refused(joint, NOT_ROUND, ROUND)
        JointKind.BALL -> if (a is Reference.Point && b is Reference.Point) {
            Relation.Coincident(a, b)
        } else {
            refused(joint, "it holds two balls at one centre, and a face of it is not a ball", "join ball faces, or origins")
        }
        JointKind.SLIDE_STOPS, JointKind.TURN_STOPS, JointKind.TANGENT, JointKind.FIXED, JointKind.HINGE, JointKind.SLIDER ->
            error("${joint.holds.word} is held apart, not here")
        JointKind.PERPENDICULAR -> {
            val one = axisOf(a) ?: refused(joint, NO_AXIS, FLAT)
            val other = axisOf(b) ?: refused(joint, NO_AXIS, FLAT)
            Relation.Angle(one, other, kotlin.math.PI / 2)
        }
        JointKind.PARALLEL, JointKind.ANGLE -> {
            val one = axisOf(a) ?: refused(joint, NO_AXIS, FLAT)
            val other = axisOf(b) ?: refused(joint, NO_AXIS, FLAT)
            if (joint.holds == JointKind.PARALLEL) Relation.Parallel(one, other) else Relation.Angle(one, other, value)
        }
    }

    internal fun refused(joint: Joint, why: String, fix: String): Nothing = throw Refused(Problem("${joint.name}: $why", remedy = fix))

    internal fun axisOf(reference: Reference): Reference.Axis? = when (reference) {
        is Reference.Axis -> reference
        is Reference.PlaneFace -> Reference.Axis(reference.part, reference.origin, reference.normal)
        is Reference.Point -> null
    }

    private fun faceOf(end: PartFace, made: Made): Face? {
        val name = FaceName(end.face.value)
        return made.bodiesOf(end.part).firstNotNullOfOrNull { body -> body.faces.firstOrNull { it.name == name || name in it.origins } }
    }

    /** The size [written] gives [joint], in millimetres or radians; [Refused] where it gives none of its kind. */
    private fun valueOf(joint: Joint, written: String, parameters: Map<String, Quantity>): Double =
        (evaluateExpression(written, parameters) as? Checked.Accepted)?.value
            ?.takeIf { it.dimension == dimensionOf(joint.holds) && it.value.isFinite() }?.value
            ?: refused(joint, "'$written' is no ${dimensionOf(joint.holds)}", "write a size")

    private fun dimensionOf(kind: JointKind) = if (kind.length) Dimension.LENGTH else Dimension.ANGLE

    private const val TOLERANCE = 1e-9
    private const val NOT_FLAT = "it holds flat faces against each other, and a face of it is not flat"
    private const val FLAT = "join flat faces"
    private const val NOT_ROUND = "it holds round faces on one axis, and a face of it is not round"
    private const val ROUND = "join round faces"
    private const val ALONG = 1e-9
    private const val NO_AXIS = "a face of it has no plane or axis to run along"
}
