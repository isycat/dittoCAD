package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.interiorPoints
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** How far a piece runs along its section's normal from the plane its section lies in; only a cut runs without end. */
sealed interface PieceReach {
    /** [depth] along the normal. */
    data class Depth(val depth: Double) : PieceReach

    /** On along the normal, without end. */
    data object Onward : PieceReach

    /** On both ways, without end. */
    data object Through : PieceReach
}

/** A piece cut out of a base or, where [adds], standing out of it. */
sealed interface FeaturePiece {
    val adds: Boolean
}

/**
 * A piece extruded: the [loops] its walls cut in the plane through [origin] with x axis [x] and normal [normal],
 * carried as far as [reach] says, what lies inside them taken away or added.
 */
class PieceSection(
    val origin: Vec3,
    val x: Vec3,
    val normal: Vec3,
    val loops: List<ProfileLoop.Path>,
    val reach: PieceReach,
    override val adds: Boolean,
) : FeaturePiece

/**
 * A piece turned: [section] turned a whole turn. Cut away, as a drilled hole with its point is, the section is carried
 * out past the solid where the piece opens onto its outside; standing out, as a domed pin does, it closes on the flat
 * face it stands on. A pin standing on a face not square to its axis, as on a shaft's side, runs into what it stands on
 * to a whole millimetre along its axis past where its wall meets it deepest; [exact] runs it to that point itself.
 */
class TurnedPiece(val section: TurnedSection, override val adds: Boolean, val exact: TurnedSection = section) : FeaturePiece

/** What a solid is made from before its cuts: a whole turn of a half section, or prisms stacked one on another. */
sealed interface BaseSection {
    class Turned(val section: TurnedSection) : BaseSection

    class Stacked(val slabs: List<PrismSection>) : BaseSection
}

/** A solid as features make it: its [base], then each of [pieces] cut out of it or added to it. */
class Decomposition(val base: BaseSection, val pieces: List<FeaturePiece>) {
    /**
     * How much its sketches draw: a line or an arc each, a whole circle one. Of two readings that make a solid, the one
     * drawing less is how a person draws it: a block and a pocket cut in it, not slabs with a window in one.
     */
    val drawn: Int
        get() {
            val loops = when (base) {
                is BaseSection.Turned -> listOf(base.section.loop)
                is BaseSection.Stacked -> base.slabs.flatMap { it.loops }
            } + pieces.flatMap { piece ->
                when (piece) {
                    is PieceSection -> piece.loops
                    is TurnedPiece -> listOf(piece.section.loop)
                }
            }
            return loops.sumOf { loop -> if (loop.isCircle) 1 else loop.segments.size }
        }
}

/** Whether this loop is a whole circle, drawn as two halves about one centre. */
private val ProfileLoop.Path.isCircle: Boolean
    get() = segments.size == 2 && segments.all { it is Segment.ArcTo } &&
        (segments[0] as Segment.ArcTo).centre == (segments[1] as Segment.ArcTo).centre

/**
 * Finds the features a solid is made of where no one feature makes it: prisms stacked along one way, or a turned or
 * stacked base with holes, pockets, slots and flats cut into it, each along a way of its own.
 */
object Decompositions {
    /**
     * [body] as prisms stacked along one way, else as a base and cuts: the faces that are not of a base turned about an
     * axis, or running along a way, are taken out ([Heals.deleteFaces]), what is left is the base, and each group of
     * those faces that meet is a cut, its walls all along one way, its floor, if it has one, square to it. Every reading
     * found, the likeliest first, each later one found only when asked, for whoever builds them to take the first that
     * makes the solid again: turned bases first, of each kind the one drawing least first. Refused, saying why, where no
     * base and pieces make it.
     */
    fun of(body: Body, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Sequence<Decomposition>> {
        val stacked = PrismSections.stacked(body, tolerance)
        val slabs = (stacked as? Outcome.Done)?.let { Decomposition(BaseSection.Stacked(it.value), emptyList()) }
        // Slabs stacked are the reading a base along a way and pieces must draw more plainly to be taken over.
        val tried = basesAndPieces(body, tolerance, prismOnly = slabs != null)
        val (turned, along) = tried.partition { it.first }.toList().map { kind -> lazy { ranked(kind.map { it.second }) } }
        val first = turned.value.firstOrNull() ?: along.value.firstOrNull()
        val found = if (turned.value.isEmpty()) along.value.asSequence() else turned.value.asSequence() + sequence { yieldAll(along.value) }
        return when {
            slabs == null && first == null -> tried.firstOrNull()?.second?.value?.let { it as Outcome.Failed } ?: stacked as Outcome.Failed
            slabs == null -> Outcome.Done(found)
            first != null && first.drawn < slabs.drawn -> Outcome.Done(sequenceOf(first) + sequenceOf(slabs) + found.drop(1))
            else -> Outcome.Done(sequenceOf(slabs) + found)
        }
    }

    /** Of [readings], those that make the solid, the ones drawing least first, the first tried of those alike first. */
    private fun ranked(readings: List<Lazy<Outcome<Decomposition>>>): List<Decomposition> =
        readings.mapNotNull { (it.value as? Outcome.Done<Decomposition>)?.value }.sortedBy { it.drawn }

    /**
     * Each reading of [body] as a base and pieces, whether its base is turned and how it turns out, found when asked, in
     * the order they are tried; only bases running along a way where [prismOnly].
     */
    private fun basesAndPieces(body: Body, tolerance: Tolerance, prismOnly: Boolean): List<Pair<Boolean, Lazy<Outcome<Decomposition>>>> {
        val linear = maxOf(tolerance.linear, body.fit * TurnedSections.LOOSENESS)
        val angular = linear / sizeOf(body)
        val cuttable = body.faces.filter { it.surface.let { s -> s is Plane || s is Cylinder || s is Cone || s is Sphere } }
            .mapTo(LinkedHashSet()) { it.name }
        return basesOf(body, linear, angular)
            .filter { !prismOnly || !it.turned }
            .flatMap { base -> base.leftOver(body).map { base to it } }
            // A cut's faces are flat, round or conical walls, flat floors and balls: where any left over is not, that base is not tried.
            .filter { (_, over) -> over.isNotEmpty() && over.size < body.faces.size && over.all { it in cuttable } }
            .distinctBy { (base, over) -> base.turned to over }
            // A turned base first, as a turned part is read: a shaft with a lug is a revolve and a boss, not slabs.
            .sortedWith(compareBy({ (base, _) -> !base.turned }, { (_, over) -> over.size }))
            .map { (base, over) ->
                base.turned to
                    lazy { outcomeOf { Decomposing(body, tolerance, linear, angular).decomposed(base, over) } }
            }
    }

    /** The bases [body] could be made from: turned about the axis of each of its round faces, or running along each way. */
    private fun basesOf(body: Body, linear: Double, angular: Double): List<Base> {
        val axes = body.faces.mapNotNull { face ->
            when (val surface = face.surface) {
                is Cylinder -> surface.frame.origin to surface.frame.z
                is Cone -> surface.frame.origin to surface.frame.z
                is Torus -> surface.frame.origin to surface.frame.z
                else -> null
            }
        }.fold(emptyList<TurnedAbout>()) { kept, (origin, axis) ->
            val about = TurnedAbout(origin, axis.normalized(), linear, angular)
            if (kept.any { it.isAxis(origin, axis) }) kept else kept + about
        }
        return axes + PrismSections.waysOf(body, angular).map { RunningAlong(it, linear, angular) }
    }
}

/** [body] read as a base and cuts, [linear] and [angular] how near points and ways are one. */
private class Decomposing(
    private val body: Body,
    private val tolerance: Tolerance,
    private val linear: Double,
    private val angular: Double,
) {
    /**
     * [body] as [base] with each group of [over]'s faces that meet a piece cut into it or standing out of it: which, as
     * taking that group's faces out leaves more of the solid or less.
     */
    fun decomposed(base: Base, over: Set<FaceName>): Decomposition {
        val groups = groupsOf(over)
        val healed = Heals.deleteFaces(body, over, tolerance).orFail()
        val volume = body.properties.volume
        val withouts = groups.map { group ->
            if (groups.size == 1) healed else Heals.deleteFaces(body, group.mapTo(LinkedHashSet()) { it.name }, tolerance).orFail()
        }
        val pieces = groups.zip(withouts) { group, without -> piecesOf(group, without) }.flatten()
        return Decomposition(base.of(healed, tolerance), pieces)
    }

    /**
     * The pieces [group] makes, [without] the solid with the group's faces taken out: one extruded along one way, else,
     * cut, one turned about an axis, else slots cut across one another, each along its own way.
     */
    private fun piecesOf(group: List<Face>, without: Body): List<FeaturePiece> {
        val adds = without.properties.volume < body.properties.volume
        val extruded = outcomeOf { PieceOf(body, group, adds, linear, angular).section() }
        if (extruded is Outcome.Done) return listOf(extruded.value)
        val axes = TurnedPieceOf(body, group, adds, linear).axes()
        val turned = axes.asSequence().map { outcomeOf { it() } }.firstOrNull { it is Outcome.Done }
        if (turned != null) return listOf(turned.orFail())
        val crossing = if (adds) null else outcomeOf { CrossingSlots(body, group, without, tolerance, linear, angular).pieces() }
        return (crossing as? Outcome.Done)?.value ?: listOf(extruded.orFail())
    }

    /**
     * [over]'s faces in groups, each of those that meet along an edge or lie on one round surface, as the pieces of a
     * chamfer ring a hexagon's corners leave do: one turn of a cutter makes them all.
     */
    private fun groupsOf(over: Set<FaceName>): List<List<Face>> {
        val faces = body.facesCalledAny(over)
        val besides = faces.flatMap { face -> face.edges.map { it to face } }.groupBy({ it.first }, { it.second })
        val near = tolerance.copy(linear = linear, angular = angular)
        val pointOf = { face: Face ->
            face.edges.firstOrNull()?.startVertex?.position
                ?: face.interiorPoints().firstOrNull()
                ?: face.surface.point(Vec2(0.0, 0.0))
        }
        val alike = { face: Face ->
            faces.filter { other ->
                other !== face && face.surface !is Plane &&
                    face.surface.coincidesWith(other.surface, near, pointOf(other))
            }
        }
        return faces.fold(emptyList()) { groups, face ->
            if (groups.any { face in it }) {
                groups
            } else {
                groups + listOf(
                    generateSequence(setOf(face)) { found ->
                        (found + found.flatMap { it.edges }.flatMap { besides[it].orEmpty() } + found.flatMap(alike))
                            .takeIf { it.size > found.size }
                    }.last().toList(),
                )
            }
        }
    }
}

/**
 * Slots cut across one another, as a screw's cross recess is: of the flat faces of [faces], each pair of walls facing
 * one another across a slot, square to one way, is a slot running between them, its section where the cut [without]
 * leaves over lies midway between the two. Two pairs at least, or it is no crossing.
 */
private class CrossingSlots(
    private val body: Body,
    private val faces: List<Face>,
    private val without: Body,
    private val tolerance: Tolerance,
    private val linear: Double,
    private val angular: Double,
) {
    fun pieces(): List<PieceSection> {
        if (faces.any { it.surface !is Plane }) notCrossing("a face of the cut is not flat")
        val pairs = wallPairs()
        if (pairs.size < 2) notCrossing("the cut's walls do not face one another across two slots or more")
        val cutter = Booleans.subtract(without, body, tolerance).orFail()
        return pairs.map { (way, from, to) -> slotOf(cutter, way, from, to) }
    }

    /** Each way two flat faces of the cut lie square to, at exactly two heights along it: the way and the two heights. */
    private fun wallPairs(): List<Triple<Vec3, Double, Double>> {
        val normals = faces.map { (it.surface as Plane).frame }
        val ways = normals.map { it.z }.fold(emptyList<Vec3>()) { kept, way ->
            if (kept.any { (it cross way).length <= angular }) kept else kept + way.normalized()
        }
        return ways.mapNotNull { way ->
            val heights = normals.filter { (it.z cross way).length <= angular }.map { it.origin dot way }
                .fold(emptyList<Double>()) { kept, h -> if (kept.any { abs(it - h) <= linear }) kept else kept + h }
            heights.takeIf { it.size == 2 }?.let { Triple(way, it.min(), it.max()) }
        }
    }

    /** The slot between the heights [from] and [to] along [way]: what [cutter] holds midway, carried from one to the other. */
    private fun slotOf(cutter: Body, way: Vec3, from: Double, to: Double): PieceSection {
        val x = alignedSquareTo(way, body.faces, angular, listOf(Vec3.X, Vec3.Y, Vec3.Z))
        val frame = Frame(way * from, x, way cross x)
        val mid = Splits.byPlane(cutter, way * ((from + to) / 2), way, MID, tolerance).orFail()
        val section = mid.front.flatMap { it.faces }.filter { it.name.value == "$MID.cut" }
        if (section.isEmpty()) notCrossing("a slot holds nothing midway between its walls")
        val loops = section.flatMap { face -> Prisms.profileOf(face, frame, tolerance).loops.map { it.asPath() } }
        if (loops.any { loop -> loop.segments.any { it is Segment.CurveTo } }) notCrossing("a slot's section is not lines and arcs")
        return PieceSection(frame.origin, x, way, loops, PieceReach.Depth(to - from), adds = false)
    }

    private fun notCrossing(why: String): Nothing = fail(FailureKind.INVALID_INPUT, why, faces = faces.map { it.name })

    private companion object {
        const val MID = "slot"
    }
}

/** A base a solid could be made from, and which of its faces a base of that kind leaves over. */
private sealed interface Base {
    val turned: Boolean

    /** The sets of [body]'s faces left over, each a way of reading which faces are the base's, the likeliest first. */
    fun leftOver(body: Body): List<Set<FaceName>>

    /** The base [healed] is, the faces left over taken out of it. */
    fun of(healed: Body, tolerance: Tolerance): BaseSection
}

/** A base turned about the axis through [origin] along [axis]. */
private class TurnedAbout(private val origin: Vec3, private val axis: Vec3, private val linear: Double, private val angular: Double) :
    Base {
    override val turned = true

    private fun onAxis(p: Vec3) = ((p - origin) cross axis).length <= linear

    fun isAxis(at: Vec3, way: Vec3) = (way cross axis).length <= angular * way.length && onAxis(at)

    private fun turnsAbout(face: Face): Boolean = when (val surface = face.surface) {
        is Cylinder -> isAxis(surface.frame.origin, surface.frame.z)
        is Cone -> isAxis(surface.frame.origin, surface.frame.z)
        is Torus -> isAxis(surface.frame.origin, surface.frame.z)
        is Sphere -> onAxis(surface.frame.origin)
        is Plane -> (surface.frame.z cross axis).length <= angular
        else -> false
    }

    // A flat face through the axis: a side of a solid turned part of a turn.
    private fun isSide(face: Face): Boolean =
        (face.surface as? Plane)?.frame?.let { abs(it.z dot axis) <= angular && abs((origin - it.origin) dot it.z) <= linear } == true

    /**
     * The faces that turn about no axis, then also every flat face square to it that one of those bounds and a curve
     * not round the axis bounds too, as the shoulder a flat milled into a step leaves, or that no ring bounds at all, as a
     * socket's floor: a turned solid's flat faces are bounded by rings about its axis only. Each read twice: flat faces through the axis left over, and kept as the
     * sides of a base turned part of a turn.
     */
    override fun leftOver(body: Body): List<Set<FaceName>> {
        val beside = body.faces.flatMap { face -> face.edges.map { it to face } }.groupBy({ it.first }, { it.second })
        val readings = listOf(body.faces.filterNot(::turnsAbout), body.faces.filterNot { turnsAbout(it) || isSide(it) })
        return readings.flatMap { seeds ->
            val bySeed = { edge: Edge -> beside[edge].orEmpty().any { it in seeds } }
            val shoulders = body.faces.filter { face ->
                val loops = face.loops.map { loop -> loop.coedges.map { it.edge } }
                face.surface is Plane && face !in seeds && !isSide(face) && (
                    loops.any { edges -> !edges.all(::isRing) && !edges.all(bySeed) && edges.any(bySeed) } ||
                        // A floor no ring bounds, as a hexagon socket's, is the floor of a cut, not a face of the turned base.
                        (loops.none { edges -> edges.all(::isRing) } && face.edges.any(bySeed))
                    )
            }
            listOf(seeds, seeds + shoulders)
        }.map { faces -> faces.mapTo(LinkedHashSet()) { it.name } }.distinct()
    }

    private fun isRing(edge: Edge): Boolean = edge.samples(RING_SAMPLES).map { p ->
        val along = (p - origin) dot axis
        along to (p - origin - axis * along).length
    }.let { all -> all.all { abs(it.first - all.first().first) <= linear && abs(it.second - all.first().second) <= linear } }

    override fun of(healed: Body, tolerance: Tolerance): BaseSection = BaseSection.Turned(TurnedSections.of(healed, tolerance).orFail())

    private companion object {
        const val RING_SAMPLES = 8
    }
}

/** A base of prisms stacked along [way]. */
private class RunningAlong(private val way: Vec3, private val linear: Double, private val angular: Double) : Base {
    override val turned = false

    /**
     * The faces that run neither along the way nor square to it; then also those of what stands between its lowest and
     * highest ends, as a pocket in a side does: flat ends between those two, and walls that do not run all the way.
     */
    override fun leftOver(body: Body): List<Set<FaceName>> {
        val across = Across(way, squareTo(way), Vec3.ZERO, linear, angular)
        val (fitting, others) = body.faces.partition { across.isEnd(it) || across.isWall(it) }
        val heights = body.faces.filter(across::isEnd).map { across.height((it.surface as Plane).frame.origin) }
        val (low, high) = (heights.minOrNull() ?: 0.0) to (heights.maxOrNull() ?: 0.0)
        val between = fitting.filter { face ->
            if (across.isEnd(face)) {
                across.height((face.surface as Plane).frame.origin).let { it > low + linear && it < high - linear }
            } else {
                across.heights(face).let { it.start > low + linear || it.endInclusive < high - linear }
            }
        }
        return listOf(others, others + between).map { faces -> faces.mapTo(LinkedHashSet()) { it.name } }.distinct()
    }

    override fun of(healed: Body, tolerance: Tolerance): BaseSection =
        BaseSection.Stacked(PrismSections.stacked(healed, tolerance).orFail())
}

/**
 * The piece [faces] of [body] make, cut into it or, where [adds], standing out of it: walls along one way, and a floor
 * square to it or none, a piece standing out's floor its top.
 */
private class PieceOf(
    private val body: Body,
    private val faces: List<Face>,
    private val adds: Boolean,
    private val linear: Double,
    private val angular: Double,
) {
    fun section(): PieceSection {
        val tried = waysOf().asSequence().map { outcomeOf { along(it) } }
        return (tried.firstOrNull { it is Outcome.Done } ?: tried.firstOrNull())?.orFail() ?: fail(
            FailureKind.INVALID_INPUT,
            "faces of it that meet run along no one way, as a cut's or a boss's do",
            faces = faces.map { it.name },
        )
    }

    /** The ways the faces could run along: a round wall's axis, a flat face's normal, the line two flat faces meet on. */
    private fun waysOf(): List<Vec3> {
        val normals = faces.mapNotNull { (it.surface as? Plane)?.frame?.z }
        val meeting = normals.flatMap { a -> normals.map { b -> a cross b } }.filter { it.length > angular }
        return (faces.mapNotNull { (it.surface as? Cylinder)?.frame?.z } + normals + meeting)
            .fold(emptyList()) { kept, way ->
                if (kept.any { (it cross way).length <= angular * way.length }) {
                    kept
                } else {
                    kept +
                        way.normalized()
                }
            }
    }

    private fun along(way: Vec3): PieceSection {
        val probe = Across(way, alignedSquareTo(way, body.faces, angular, PREFERRED), Vec3.ZERO, linear, angular)
        val (floors, walls) = faces.partition(probe::isEnd)
        walls.forEach(probe::traceOf)
        val floorHeights = floors.map { probe.height((it.surface as Plane).frame.origin) }
        if (floorHeights.any { abs(it - floorHeights.first()) > linear }) {
            fail(FailureKind.INVALID_INPUT, "the floors of a cut into it lie at more than one height", faces = floors.map { it.name })
        }
        // The way out of the solid at the floor: into what a cut takes away, or away from the base at a boss's top.
        val out = floors.firstOrNull()?.let { floor ->
            val at = floor.interiorPoints().firstOrNull() ?: floor.surface.point(Vec2(0.0, 0.0))
            if (floor.normalAt(at) dot way > 0) way else way * -1.0
        }
        val outward = Across(out ?: way, probe.x, Vec3.ZERO, linear, angular)
        val floorAt = floors.firstOrNull()?.let { outward.height((it.surface as Plane).frame.origin) }
        val (reach, normal, at) = if (adds) bossReach(walls, outward, floorAt) else cutReach(walls, outward, floorAt)
        val across = Across(normal, probe.x, Vec3.ZERO, linear, angular)
        val loops = Outline(body, across, at, adds, linear, angular).loops(walls)
        return PieceSection(normal * at, across.x, normal, loops, reach, adds)
    }

    /**
     * How far a cut runs, its normal and where its plane lies along it: through, where it has no floor; from its rim to
     * its floor, where every wall reaches one height; else on from its floor.
     */
    private fun cutReach(walls: List<Face>, outward: Across, floorAt: Double?): Triple<PieceReach, Vec3, Double> {
        val tops = walls.map { outward.heights(it).endInclusive }
        return when {
            floorAt == null -> Triple(PieceReach.Through, outward.way, 0.0)
            tops.isNotEmpty() && tops.all { abs(it - tops.first()) <= linear } ->
                Triple(PieceReach.Depth(tops.first() - floorAt), outward.way * -1.0, -tops.first())
            else -> Triple(PieceReach.Onward, outward.way, floorAt)
        }
    }

    /** How far a boss runs from its top into the base, as far as the lowest its walls reach, its normal and its plane. */
    private fun bossReach(walls: List<Face>, outward: Across, topAt: Double?): Triple<PieceReach, Vec3, Double> {
        if (topAt == null || walls.isEmpty()) {
            fail(
                FailureKind.INVALID_INPUT,
                "a piece standing out of it has no flat top and walls along one way",
                faces = faces.map {
                    it.name
                },
            )
        }
        val foot = walls.minOf { outward.heights(it).start }
        return Triple(PieceReach.Depth(topAt - foot), outward.way * -1.0, -topAt)
    }

    private companion object {
        val PREFERRED = listOf(Vec3.X, Vec3.Y, Vec3.Z)
    }
}

/**
 * The piece [faces] of [body] make turned about an axis: cut, a hole with a drill's point or a ball end, a dimple; where
 * [adds], a pin standing out, domed or pointed.
 */
private class TurnedPieceOf(private val body: Body, private val faces: List<Face>, private val adds: Boolean, private val linear: Double) {
    private val inGroup = faces.mapTo(LinkedHashSet()) { it.name }

    // Where the group meets the rest of the solid.
    private val rims = body.faces.filterNot { it.name in inGroup }.flatMap { it.edges }.toSet()

    private val edges = faces.flatMap { it.edges }.toSet()

    /**
     * Each axis the cut could turn about, as making its section: a round or conical face's, else through a ball's
     * centre square to each flat face it meets.
     */
    fun axes(): List<() -> TurnedPiece> {
        val turning = faces.firstNotNullOfOrNull { face ->
            when (val surface = face.surface) {
                is Cylinder -> surface.frame.origin to surface.frame.z
                is Cone -> surface.frame.origin to surface.frame.z
                else -> null
            }
        }
        val ball = faces.firstNotNullOfOrNull { it.surface as? Sphere }
        val near = edges.flatMapTo(LinkedHashSet(), body::facesOn)
        val flats = body.faces.filter { it in near && it.name !in inGroup && it.surface is Plane }
        val found = turning?.let(::listOf) ?: ball?.let { centre -> flats.map { centre.frame.origin to (it.surface as Plane).frame.z } }
        return found.orEmpty().map { (at, way) -> { section(at, way.normalized()) } }
    }

    private fun section(at: Vec3, axis: Vec3): TurnedPiece {
        // On the axis, as near the part's origin as it passes, so the sketch reads plainly.
        val origin = at - axis * (at dot axis)
        val half = HalfPlane(origin, axis, squareTo(axis), linear, sizeOf(body))
        val corners = listOf(body.bounds.min, body.bounds.max).let { (lo, hi) ->
            listOf(lo.x, hi.x).flatMap { x -> listOf(lo.y, hi.y).flatMap { y -> listOf(lo.z, hi.z).map { z -> Vec3(x, y, z) } } }
        }
        val reach = corners.map { (it - origin) dot axis }
        val pieces = faces.map { half.pieceOf(it, rims) }
        val sectionOf = { loop: SectionLoop -> TurnedSection(origin, axis, half.across, loop.path, loop.faces) }
        if (!adds) {
            val past = corners.maxOf { ((it - origin) - axis * ((it - origin) dot axis)).length }.let { ceil(it) + 1.0 }
            val loop = half.runOutLoopOf(pieces, { way -> if (way > 0) ceil(reach.max()) + 1.0 else floor(reach.min()) - 1.0 }, past)
            return TurnedPiece(sectionOf(loop), adds)
        }
        val foot = footOf(origin, axis)
        val (whole, exact) = foot?.first to foot?.second
        val exactly = sectionOf(half.footLoopOf(pieces, exact))
        val wholly = whole?.let { (outcomeOf { sectionOf(half.footLoopOf(pieces, it)) } as? Outcome.Done)?.value } ?: exactly
        return TurnedPiece(wholly, adds, exactly)
    }

    /**
     * Where along [axis] from [origin] a pin's foot lies where its wall meets what it stands on on no ring: past where
     * they meet deepest, away from its tip, to a whole millimetre and exactly; null where it meets it on rings alone.
     */
    private fun footOf(origin: Vec3, axis: Vec3): Pair<Double, Double>? {
        val along = { p: Vec3 -> (p - origin) dot axis }
        val meeting = edges.filter { it in rims }.flatMap { it.samples(FOOT_SAMPLES) }.map(along)
        val all = edges.flatMap { it.samples(FOOT_SAMPLES) }.map(along)
        if (meeting.isEmpty() || meeting.max() - meeting.min() <= linear) return null
        // The tip is the end of the pin the faces where it meets the rest do not reach.
        val tipAbove = all.max() > meeting.max() + linear
        return if (tipAbove) {
            floor(meeting.min() + linear) to meeting.min()
        } else {
            ceil(meeting.max() - linear) to meeting.max()
        }
    }

    private companion object {
        const val FOOT_SAMPLES = 32
    }
}

/**
 * The outline of what a cut into [body] takes away, or a boss on it adds where [adds], in the plane [at] along
 * [across]'s way: loops its walls close, and
 * where its walls run out of the solid, as a flat's or a slot's that runs off an end, their lines carried on past the
 * solid and closed round outside it, what is taken away on the left of each wall seen from the way.
 */
private class Outline(
    private val body: Body,
    private val across: Across,
    private val at: Double,
    private val adds: Boolean,
    private val linear: Double,
    angular: Double,
) {
    private val sections = SectionLoops(linear, angular) { p -> across.point(p, at) }

    // A square round the solid, about a whole millimetre, a whole number of millimetres from it on each side.
    private val middle = across.flat((body.bounds.min + body.bounds.max) * HALF).let {
        Vec2(it.x.roundToInt().toDouble(), it.y.roundToInt().toDouble())
    }
    private val reach = ceil(sizeOf(body))

    fun loops(walls: List<Face>): List<ProfileLoop.Path> {
        if (walls.isEmpty()) return listOf(square())
        val pieces = sections.merged(walls.map { across.pieceOf(it, open = true) })
        val corners = sections.corners(pieces)
        corners.firstOrNull { it.second.size > 2 }?.let { (point, meeting) ->
            fail(
                FailureKind.INVALID_INPUT,
                "${meeting.size} faces of a cut into it meet at one corner",
                at = listOf(across.point(point, at)),
                faces = meeting.flatMap { pieces[it].faces },
            )
        }
        val runs = Runs(pieces, corners)
        val (open, closed) = runs.groups().partition { group -> group.any(runs::isOpen) }
        val chains = open.map { chainOf(runs.walked(it), pieces, walls) }
        val (islands, rims) = sections.loops(closed.flatten().map { pieces[it] }).partition { !adds && keepsInside(it, walls) }
        // Walls closing round what stays, as a hexagon milled on a round bar's end does, cut away what lies outside them.
        val round = listOf(square()).takeIf { islands.isNotEmpty() && rims.isEmpty() && chains.isEmpty() }.orEmpty()
        return rims.map { it.path } + islands.map { it.path } + round + closedRound(chains)
    }

    /** Whether the solid lies inside [loop], its walls among [walls] facing out of it, as round an island a cut leaves. */
    private fun keepsInside(loop: SectionLoop, walls: List<Face>): Boolean {
        val segment = loop.path.segments.first()
        val wall = walls.first { it.name in loop.faces.first() }
        val inside = wall.interiorPoints().first()
        val normal = wall.normalAt(inside).let { Vec2(it dot across.x, it dot across.y) }
        val way = when (segment) {
            is Segment.ArcTo -> (across.flat(inside) - segment.centre).let { out ->
                if (segment.counterclockwise) Vec2(-out.y, out.x) else Vec2(out.y, -out.x)
            }
            else -> segment.end - loop.path.start
        }
        // On a loop run counterclockwise its inside is on the left; a wall faces into what a cut takes away.
        return (Vec2(-way.y, way.x) dot normal > 0) != loop.path.isCounterclockwise
    }

    /**
     * How [pieces] join at [corners]. A line piece may run out of the solid at either end, where it has no end or its
     * end meets no other piece there: that end is open.
     */
    private class Runs(val pieces: List<SectionPiece>, val corners: List<Pair<Vec2, List<Int>>>) {
        private fun cornersOf(piece: Int) = corners.indices.filter { piece in corners[it].second }

        /** How many of [piece]'s ends are open. */
        fun opens(piece: Int): Int = when {
            pieces[piece].trace is Traced.Round && pieces[piece].ends.isEmpty() -> 0
            else -> (2 - pieces[piece].ends.size) + cornersOf(piece).count { corners[it].second.size == 1 }
        }

        fun isOpen(piece: Int) = opens(piece) > 0

        /** The indices of [pieces] in groups, each of those joined end to end. */
        fun groups(): List<Set<Int>> = pieces.indices.fold(emptyList()) { groups, piece ->
            if (groups.any { piece in it }) {
                groups
            } else {
                groups + listOf(
                    generateSequence(setOf(piece)) { found ->
                        (found + found.flatMap(::cornersOf).flatMap { corners[it].second }).takeIf { it.size > found.size }
                    }.last(),
                )
            }
        }

        /**
         * The walk along [group] from an open end of it to the other: its pieces in order, and the stations between
         * them, one more than the pieces, each a corner or null where the walk runs open there.
         */
        fun walked(group: Set<Int>): Pair<List<Int>, List<Int?>> {
            val first = group.first(::isOpen)
            // Where the walk leaves the first piece: a corner it shares with another, else its one end, else none.
            val shared = cornersOf(first).firstOrNull { corners[it].second.size == 2 }
            val explicitStart = cornersOf(first).firstOrNull { it != shared && corners[it].second.size == 1 }
            val steps = generateSequence(
                Triple(
                    first,
                    explicitStart,
                    shared ?: cornersOf(first).firstOrNull {
                        it != explicitStart
                    },
                ),
            ) { (piece, _, to) ->
                to?.let { corner -> corners[corner].second.singleOrNull { it != piece } }?.let { next ->
                    Triple(next, to, cornersOf(next).firstOrNull { it != to })
                }
            }.toList()
            if (steps.map { it.first }.toSet() != group) {
                fail(FailureKind.INVALID_INPUT, "the walls of a cut into it make no one run", faces = group.flatMap { pieces[it].faces })
            }
            return steps.map { it.first } to listOf(steps.first().second) + steps.map { it.third }
        }
    }

    /** A wall run out of the solid at both ends: from [start] through [segments] to [end], what is cut away on its left. */
    private class Chain(
        val start: Vec2,
        val leaving: Vec2,
        val segments: List<Segment>,
        val end: Vec2,
        val going: Vec2,
        val straight: Boolean,
    )

    private fun chainOf(walk: Pair<List<Int>, List<Int?>>, pieces: List<SectionPiece>, walls: List<Face>): Chain {
        val corners = sections.corners(pieces)
        val stations = { order: List<Int?> -> order.map { it?.let { corner -> placed(corners[corner], pieces) } } }
        val forward = walk.first to stations(walk.second)
        val backward = walk.first.asReversed() to stations(walk.second.asReversed())
        val (order, points) = if (cutOnLeft(
                forward.first.first(),
                forward.second[0],
                forward.second[1],
                pieces,
                walls,
            )
        ) {
            forward
        } else {
            backward
        }
        val lineOf = { piece: Int ->
            pieces[piece].trace as? Traced.Line ?: fail(
                FailureKind.INVALID_INPUT,
                "a round wall of a cut into it runs out of it",
                faces = pieces[piece].faces,
            )
        }
        val head = lineOf(order.first()).direction.let { way ->
            if (way dot heading(order.first(), points[0], points[1], pieces) >=
                0
            ) {
                way
            } else {
                way * -1.0
            }
        }
        val tail = lineOf(order.last()).direction.let { way ->
            if (way dot heading(order.last(), points[points.size - 2], points.last(), pieces) >= 0) way else way * -1.0
        }
        val known = points.filterNotNull()
        val segments = order.indices.mapNotNull { i ->
            val (from, to) = points[i] to points[i + 1]
            if (from != null && to != null) sections.segmentTo(pieces[order[i]], from, to) else null
        }
        val alone = lineOf(order.first()).nearest(middle)
        return Chain(known.firstOrNull() ?: alone, head, segments, known.lastOrNull() ?: alone, tail, known.isEmpty())
    }

    /** Where a corner of a cut's outline lies: where the traces meeting there cross, or, at an open end, on its trace. */
    private fun placed(corner: Pair<Vec2, List<Int>>, pieces: List<SectionPiece>): Vec2 = corner.second.let { meeting ->
        if (meeting.size ==
            1
        ) {
            pieces[meeting.single()].trace.nearest(corner.first)
        } else {
            sections.place(meeting.map { pieces[it].trace }, corner.first)
        }
    }

    /** The way [piece] runs from [from] to [to], either of them null where it runs open there, as far as its inner point says. */
    private fun heading(piece: Int, from: Vec2?, to: Vec2?, pieces: List<SectionPiece>): Vec2 {
        val inner = pieces[piece].inner
        return when {
            from != null && to != null -> to - from
            to != null -> to - inner
            from != null -> inner - from
            else -> (pieces[piece].trace as? Traced.Line)?.direction ?: Vec2(1.0, 0.0)
        }
    }

    /** Whether, run from [from] to [to], the wall [piece] stands for has what the cut takes away on its left. */
    private fun cutOnLeft(piece: Int, from: Vec2?, to: Vec2?, pieces: List<SectionPiece>, walls: List<Face>): Boolean {
        val wall = walls.first { it.name in pieces[piece].faces }
        val inside = wall.interiorPoints().first()
        val normal = wall.normalAt(inside).let { Vec2(it dot across.x, it dot across.y) }
        val trace = pieces[piece].trace
        val way = when {
            trace is Traced.Round && from != null && to != null -> {
                val arc = sections.segmentTo(pieces[piece], from, to) as Segment.ArcTo
                (across.flat(inside) - arc.centre).let { out -> if (arc.counterclockwise) Vec2(-out.y, out.x) else Vec2(out.y, -out.x) }
            }
            else -> heading(piece, from, to, pieces)
        }
        // A wall faces out of the solid: away from what a boss adds, into what a cut takes away.
        return (Vec2(-way.y, way.x) dot normal > 0) != adds
    }

    /** The loops [chains] close, each run on to the square round the solid and along it, about it the way that keeps the cut on the left. */
    private fun closedRound(chains: List<Chain>): List<ProfileLoop.Path> {
        val exits = chains.map { chain -> exit(chain.start, chain.leaving * -1.0) to exit(chain.end, chain.going) }
        return chains.indices.fold(emptyList<List<Int>>()) { loops, first ->
            if (loops.any { first in it }) {
                loops
            } else {
                loops + listOf(
                    generateSequence(first) { chain ->
                        val leftAt = perimeter(exits[chain].second)
                        val next = exits.indices.minBy { (perimeter(exits[it].first) - leftAt).mod(PERIMETER * reach) }
                        val passed = exits.indices.any { other ->
                            other != chain && (perimeter(exits[other].second) - leftAt).mod(PERIMETER * reach) <
                                (perimeter(exits[next].first) - leftAt).mod(PERIMETER * reach)
                        }
                        if (passed) fail(FailureKind.INVALID_INPUT, "walls of a cut into it cross where it runs out of the solid")
                        next.takeIf { it != first }
                    }.toList(),
                )
            }
        }.map { order ->
            val segments = order.flatMapIndexed { i, chain ->
                val next = order[(i + 1) % order.size]
                listOfNotNull(Segment.LineTo(chains[chain].start).takeUnless { chains[chain].straight }) + chains[chain].segments +
                    Segment.LineTo(exits[chain].second) +
                    cornersBetween(exits[chain].second, exits[next].first).map(Segment::LineTo) + Segment.LineTo(exits[next].first)
            }
            ProfileLoop.Path(exits[order.first()].first, segments)
        }
    }

    /** Where the line from [p] the way [way] leaves the square round the solid. */
    private fun exit(p: Vec2, way: Vec2): Vec2 {
        val reaches = listOf(way.x to (middle.x - p.x), way.y to (middle.y - p.y)).filter { it.first != 0.0 }.map { (along, off) ->
            (off + (if (along > 0) reach else -reach)) / along
        }
        return p + way * reaches.min()
    }

    /** How far round the square, from its corner least along y and most along x, [p] on it lies, turning about its middle the left way. */
    private fun perimeter(p: Vec2): Double {
        val (dx, dy) = (p - middle).let { it.x to it.y }
        val (right, top, left, bottom) = CORNERS.map { it.first * reach }
        return when {
            abs(dx - reach) <= linear && dy < reach -> right + dy + reach
            abs(dy - reach) <= linear -> top + (reach - dx)
            abs(dx + reach) <= linear -> left + (reach - dy)
            else -> bottom + (dx + reach)
        }
    }

    /** The square's corners passed going round it the left way from [from] to [to]. */
    private fun cornersBetween(from: Vec2, to: Vec2): List<Vec2> {
        val (start, gone) = perimeter(from) to (perimeter(to) - perimeter(from)).mod(PERIMETER * reach)
        return CORNERS.map { (round, corner) -> round * reach to middle + corner * reach }
            .sortedBy { (round, _) -> (round - start).mod(PERIMETER * reach) }
            .filter { (round, _) -> (round - start).mod(PERIMETER * reach) in linear..gone }
            .map { it.second }
    }

    private fun square(): ProfileLoop.Path =
        CORNERS.map { middle + it.second * reach }.let { corners -> ProfileLoop.Path(corners.last(), corners.map(Segment::LineTo)) }

    private companion object {
        const val HALF = 0.5
        const val PERIMETER = 8.0

        // The square's corners going round it the left way, each with how far round it lies, in half widths, from the
        // corner least along y and most along x; each also starts the side that runs on from it.
        val CORNERS = listOf(0.0 to Vec2(1.0, -1.0), 2.0 to Vec2(1.0, 1.0), 4.0 to Vec2(-1.0, 1.0), 6.0 to Vec2(-1.0, -1.0))
    }
}
