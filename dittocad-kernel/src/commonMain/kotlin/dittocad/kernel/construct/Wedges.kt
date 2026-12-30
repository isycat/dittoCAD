package dittocad.kernel.construct

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.withFaces
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * A chain of fillets taken off by filling the space between it and the sharp edge it rounds, or cutting it away in an
 * inside corner: each straight fillet's wedge a prism between its axis, its rails and the corner, each ball's a box
 * between its centre and the corner of its three faces, with every hole that crosses the fillet cut through them again.
 * It holds where the fillet runs between planes, holes or pieces of a face cutting it as they will.
 */
internal object Wedges {
    fun removed(body: Body, rounds: List<Round>, tolerance: Tolerance): Body {
        val byName = body.faces.associateBy { it.name }
        val chain = rounds.flatMap { it.chain }.toSet()
        val convex = convexOf(rounds)
        val balls = chain.mapNotNull { byName[it] }.filter { it.surface is Sphere }
        val carried = CarriedRounds(body, tolerance)
        val pieces = rounds.map { round -> prismOf(round, byName, balls.map { (it.surface as Sphere).frame.origin }, carried) } +
            balls.map { ballOf(it, rounds, byName, convex, tolerance) }
        val crossing = if (convex) crossingHoles(body, rounds, null, tolerance, carried) else emptyList()
        val wedge = pieces.map { piece -> crossing.fold(piece) { cut, hole -> Booleans.subtract(cut, hole, tolerance).orFail() } }
        val made = wedge.fold(body) { made, piece ->
            (if (convex) Booleans.union(made, piece, tolerance) else Booleans.subtract(made, piece, tolerance)).orFail()
        }
        val left = made.facesCalledAny(chain)
        if (left.isNotEmpty()) unsupported(rounds, "the fillet's faces ${left.joinToString { it.name.value }} were left after filling it")
        val ended = made.faces.map { face -> endOf(face, rounds, byName) ?: face }
        val strays = ended.any { it.name.value.startsWith(PREFIX) }
        if (strays) unsupported(rounds, "filling the fillet left faces of its own where the solid had none")
        return Body(named(ended, body.faces.map { it.name }.filter { it !in chain }, emptyList()), null)
    }

    /**
     * [sharp] with the chain [rounds] of [was] put back at [radius] on the edges between the faces each rounds there: the
     * space between each fillet and its sharp edge cut away round an outside edge, or filled in an inside corner with
     * every hole that crossed it cut through again. Each face of the chain keeps the name it had in [was].
     */
    fun rounded(sharp: Body, was: Body, rounds: List<Round>, radius: Double, tolerance: Tolerance): Body {
        requireWedgeSides(sharp, was, rounds, ::unsupported)
        RoundWork.wedgePutTries++
        val convex = convexOf(rounds)
        val chain = rounds.flatMap { it.chain }.toSet()
        val byName = sharp.faces.flatMap { face -> face.origins.map { it to face } }.toMap()
        val holes = if (convex) emptyList() else crossingHoles(was, rounds, radius, tolerance, null)
        // Run on past the whole wedge, whose sides stand a radius from the edge, so no end of them lies on one of its faces.
        val bosses = if (convex) crossingBosses(was, rounds, radius * BOSS_REACH, tolerance) else emptyList()
        val wasByName = was.faces.associateBy { it.name }
        val corners = was.facesCalledAny(chain).filter { it.surface is Sphere }.map { ball ->
            cornerOf(ball, rounds, wasByName, convex).let { faces -> Corner(ball.name, faces, cornerPoint(faces, byName), radius) }
        }
        val holeFaces = if (convex) {
            emptySet()
        } else {
            crossing(was, rounds).filter { (_, hole) -> hole }.mapTo(LinkedHashSet()) { it.first.name }
        }
        val laid = rounds.flatMapTo(LinkedHashSet()) { it.sides.first + it.sides.second }
        val sharpSolid = Sharp(sharp, byName, tolerance, holeFaces, laid)
        // Pieces of one fillet that holes part it in round one edge: one wedge fills it. Each runs up to the cube of a
        // ball it ends at and no further: the two meet on the plane through the ball's middle across the fillet, where the
        // ball and the fillet's cylinder meet along one circle, and neither runs on beside the other, tangent to it.
        val pieces =
            rounds.distinctBy {
                it.sides
            }.map { filletOf(it, sharpSolid, wasByName[it.face]?.surface as? Torus, radius, corners) } +
                corners.map { corner -> ballPieceOf(corner, signOf(convex) * radius, tolerance) }
        val made = if (convex) {
            pieces.fold(sharp) { made, piece ->
                val kept = bosses.fold(piece.second) { cut, boss -> Booleans.subtract(cut, boss, tolerance).orFail() }
                Booleans.subtract(made, kept, tolerance).orFail()
            }
        } else {
            // All the material is joined on before any hole is cut through it again: each hole then crosses the corner
            // network whole, its fillets and balls meeting along their own edges, not one piece's faces beside another's.
            val joined = pieces.fold(sharp) { made, piece -> Booleans.union(made, piece.second, tolerance).orFail() }
            // The wedges as one solid, so that no face where two of them meet is cut by a hole as a face of its own.
            val wedges = pieces.drop(1).fold(pieces.first().first) { all, piece -> Booleans.union(all, piece.first, tolerance).orFail() }
            holes.fold(joined) { cut, hole ->
                val within = Booleans.intersect(wedges, hole, tolerance).orNull()?.takeIf { !it.isEmpty }
                within?.let { Booleans.subtract(cut, it, tolerance).orFail() } ?: cut
            }
        }
        // A name no face of [sharp] bears or answers to is gone with what was taken off. A face answering to a name it
        // does not bear takes it back only as what that face became, lying as it lay: the flat end a full round left
        // answers to the round's name, but is no round, and that round is gone.
        val gone = { name: FaceName ->
            val face = byName[name]?.takeIf { it.name != name }
            val was = wasByName[name]
            face != null && was != null && was.surface::class != face.surface::class
        }
        val renamed =
            namedBack(made.faces, was, rounds, was.faces.map { it.name }.filter { it !in chain && it in byName && !gone(it) }, tolerance)
        return Body(renamed, null)
    }

    /**
     * [blended], [sharp] with the chain [rounds] of [was] blended anew in an inside corner, with every round
     * hole that crossed the chain in [was] cut through again where the new fillet stands in it: a fillet blended anew
     * along an edge that ends on such a hole runs on into it, as the hole was cut through the fillet after it was made.
     * Round an outside edge a fillet takes off and leaves no material in a hole: [blended] as it is. A round of [was]'s
     * own, as a pocket's upright corner round a floor's round ends on, is no hole.
     */
    fun cutAgain(blended: Body, sharp: Body, was: Body, rounds: List<Round>, tolerance: Tolerance): Body {
        if (rounds.all { it.arc.convex }) return blended
        val fillets by lazy { Rounds.of(was, tolerance).flatMapTo(LinkedHashSet()) { it.chain } }
        // Only a hole a face of the new fillet goes into holds any of it: the faces [sharp] has no name for.
        val laid by lazy(LazyThreadSafetyMode.NONE) {
            blended.newNamesSince(sharp).flatMap { it.edges }.distinct().flatMap(::samples)
        }
        val walls = crossing(was, rounds, strict = false).filter { (_, hole) -> hole }.map { it.first }
            .filter { wall -> laid.any { insideWall(wall, it, tolerance) } && wall.name !in fillets }
        // Each hole's solid runs on past the ends of its wall as far as the wall lies from its axis, clear of its ends.
        val cut = walls.map { solidAlong(it, reachOf(it), HOLE, tolerance) }.fold(blended) { cut, hole ->
            val within = Booleans.intersect(cut, hole, tolerance).orFail().takeIf { !it.isEmpty } ?: return@fold cut
            val added = Booleans.subtract(within, sharp, tolerance).orFail().takeIf { !it.isEmpty } ?: return@fold cut
            Booleans.subtract(cut, added, tolerance).orFail()
        }
        if (cut === blended) return blended
        // Each piece of the new fillet the holes leave takes the name of the piece of the old one it stands where, as
        // near as any: the holes part the fillet as they parted it before.
        val names = rounds.mapTo(LinkedHashSet()) { it.face }
        val old = was.facesCalledAny(names + PinchedPieces.of(was, rounds, tolerance))
            .filter { cut.faceOfName(it.name) == null }
        val renamed = nearestOf(cut.newNamesSince(sharp).filter { it.name !in names }, old)
        val result = cut.withFaces(renamed.mapValues { (face, name) -> listOf(face.named(name)) })
        return if (result.motion == null) result else Body(result.faces)
    }

    private fun Body.newNamesSince(sharp: Body): List<Face> = facesSince(sharp).filter { sharp.faceCalled(it.name) == null }

    /**
     * The material [round] adds in an inside corner, or takes off round an outside edge, at [radius] along its sharp edges,
     * from end to end but where it ends at one of the balls' [corners]: there it stops at the plane through that ball's
     * middle, square to the fillet.
     */
    private fun filletOf(round: Round, sharp: Sharp, rim: Torus?, radius: Double, corners: List<Corner>): Pair<Body, Body> {
        val byName = sharp.byName
        val edges = round.pairs().flatMap { (a, b) -> Blends.edgesBetween(sharp.body, a, b) }
        if (edges.isEmpty()) unsupported(listOf(round), "the faces it rounded no longer meet")
        // A rim that went straight, as the flat end a full round left, is laid back along it as a straight fillet.
        if (rim != null && edges.any { it.curve !is Line }) return ringAt(round, edges, sharp, rim, radius)
        val sides = listOf(round.sides.first, round.sides.second).map { side ->
            side.firstNotNullOfOrNull { byName[it]?.takeIf { face -> face.surface is Plane } }
                ?: unsupported(listOf(round), "a fillet between faces that are not flat")
        }
        val start = edges.first().startVertex.position
        val direction = (edges.first().endVertex.position - start).normalized()
        val along = edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.map { (it - start) dot direction }
        val (n1, n2) = sides.map { side ->
            side.normalAt(side.edges.first().midpoint).let { (it - direction * (it dot direction)).normalized() }
        }
        val r = signOf(round.arc.convex) * radius
        val inward = (n1 + n2) * (r / (1.0 + (n1 dot n2)))
        val ends = corners.mapNotNull { it.across(start - inward, direction, sharp.tolerance) }
        // Where no ball ends it, the fillet runs on past the end of its edge as far as the face there slants away from it.
        val reach = { at: Double, way: Vec3 ->
            val corner = start + direction * at
            val lines = listOf(corner, corner - inward + n1 * r, corner - inward + n2 * r)
            val vertex = edges.flatMap { listOf(it.startVertex, it.endVertex) }.minBy { it.position.distanceTo(corner) }
            sharp.runOn(vertex, way, lines, round, radius)
        }
        val from = ends.filter { abs(it - along.min() - radius) <= ON * maxOf(1.0, radius) + sharp.tolerance.linear }.maxOrNull()
            ?: (along.min() - reach(along.min(), -direction))
        val to = ends.filter { abs(along.max() - radius - it) <= ON * maxOf(1.0, radius) + sharp.tolerance.linear }.minOrNull()
            ?: (along.max() + reach(along.max(), direction))
        val corner = start + direction * from
        val centre = corner - inward
        val length = to - from
        // Somewhere along the edge the fillet touches each face it rounds: a groove may cut the place away elsewhere.
        val middles = edges.flatMap(::samples).map { it - inward }
        sharp.fits(round, round.sides.first.mapNotNull { byName[it] }, middles.map { it + n1 * r })
        sharp.fits(round, round.sides.second.mapNotNull { byName[it] }, middles.map { it + n2 * r })
        val wedge = prism(Span(centre, direction, length), n1 to n2, r, round.face, null)
        val axis = Frame(centre - direction * radius, n1, direction cross n1)
        return wedge to
            Booleans.subtract(wedge, Solids.cylinder(radius, length + 2 * radius, "$ROUND${round.face.value}", axis).orFail()).orFail()
    }

    /**
     * The material a ball adds in an inside corner, or takes off round an outside one, at [r] (negative inside) in the
     * corner [at]: the cube between its centre and that corner less the ball.
     */
    private fun ballPieceOf(at: Corner, r: Double, tolerance: Tolerance): Pair<Body, Body> {
        val name = at.name
        val axes = at.axes
        val size = abs(r)
        val centre = at.centre
        val pole = (axes[0] - axes[1]).normalized()
        val middle = axes[0] + axes[1] + axes[2]
        val away = -(middle - pole * (middle dot pole)).normalized()
        val half = Profile(
            ProfileLoop.Path(
                Vec2(0.0, -size),
                listOf(Segment.ArcTo(Vec2(0.0, size), Vec2(0.0, 0.0), true), Segment.LineTo(Vec2(0.0, -size))),
            ),
        )
        val ball = Solids.revolve(
            half,
            Frame(centre, away, pole),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            TWO_PI,
            "$ROUND${name.value}",
            tolerance,
        )
        return box(centre, axes, size, name, tolerance).let { it to Booleans.subtract(it, ball.orFail(), tolerance).orFail() }
    }

    /**
     * [faces] under the names the solid had before the wedges of [rounds] were joined to it or cut from it, [kept] those
     * of its faces outside the chain: a fillet's cylinder or a ball takes its fillet's name, or the next piece's where
     * holes part the fillet in several; a hole's wall cut through a wedge takes the hole's; a face the wedges trimmed or
     * merged takes back the name it answers to. No two take one name.
     */
    private fun named(faces: List<Face>, kept: List<FaceName>, rounds: List<Round>): List<Face> {
        val chain = rounds.flatMap { it.chain }.distinct()
        val pieces = rounds.groupBy { it.sides }.values.map { group -> group.map { it.face } }
        val taken = faces.mapTo(LinkedHashSet()) { it.name }
        return faces.map { face ->
            val round = ownName(face, chain, ROUND)
            val wanted = when {
                round != null -> pieces.firstOrNull { round in it } ?: listOf(round)
                face.name in kept -> emptyList()
                else -> listOfNotNull(ownName(face, kept, HOLE)) + face.origins.filter { it in kept }
            }
            wanted.firstOrNull(taken::add)?.let { face.named(it) } ?: face
        }
    }

    /**
     * [faces], a chain of [was]'s [rounds] put back, under the names they had: [kept] those outside the chain ([named]),
     * a piece of a fillet more than its names go round named after the old piece it stands where, or numbered after it.
     * Refused where a face is left with a tool's name: made where the solid had none.
     */
    private fun namedBack(faces: List<Face>, was: Body, rounds: List<Round>, kept: List<FaceName>, tolerance: Tolerance): List<Face> {
        val chain = rounds.flatMap { it.chain }
        val named = named(faces, kept, rounds)
        // A piece of a fillet more than the chain's names go round, as one a hole pinched off at a point, takes the name
        // of the piece of the old fillet it stands where.
        val pinched = was.facesCalledAny(PinchedPieces.of(was, rounds, tolerance))
        val taken = named.mapTo(LinkedHashSet()) { it.name }
        val nearest = nearestOf(named.filter { it.name.value.startsWith(ROUND) }, pinched.filter { it.name !in taken })
        // Any other piece of a fillet a hole parts takes the fillet's name with the first number after it no face bears,
        // as pieces of one face a Boolean parts are numbered.
        taken += nearest.values
        return named.map { face ->
            nearest[face]?.let { return@map face.named(it) }
            val round = ownName(face, chain, ROUND) ?: return@map face
            val free = generateSequence(1) { it + 1 }.map { FaceName("${round.value}#$it") }.first { it !in taken }
            face.named(free).also { taken += free }
        }.also { renamed ->
            if (renamed.any { it.name.value.startsWith(PREFIX) || it.name.value.startsWith(ROUND) }) {
                unsupported(rounds, "rounding it again left faces of its own where the solid had none")
            }
        }
    }

    /** Each of [pieces] with the name of the one of [old] it stands nearest, nearest first, no name taken twice. */
    private fun nearestOf(pieces: List<Face>, old: List<Face>): Map<Face, FaceName> {
        val left = old.toMutableList()
        val gap = { a: Face, b: Face -> a.bounds.center.distanceTo(b.bounds.center) }
        return pieces.sortedBy { piece -> left.minOfOrNull { gap(it, piece) } }.mapNotNull { piece ->
            left.minByOrNull { gap(it, piece) }?.let { nearest ->
                left.remove(nearest)
                piece to nearest.name
            }
        }.toMap()
    }

    /** The name among [names] that [face], a face of a tool named [prefix] and one of them, takes: that one. */
    private fun ownName(face: Face, names: List<FaceName>, prefix: String): FaceName? = face.name.value.takeIf { it.startsWith(prefix) }
        ?.removePrefix(prefix)?.let { own -> names.firstOrNull { own.startsWith("${it.value}.") } }

    private fun Face.named(name: FaceName) = Face(surface, forward, loops, name, origins + name)

    private fun convexOf(rounds: List<Round>): Boolean = rounds.map { it.arc.convex }.distinct().singleOrNull()
        ?: unsupported(rounds, "a chain of fillets both round an outside edge and fill an inside corner")

    private fun prismOf(round: Round, byName: Map<FaceName, Face>, balls: List<Vec3>, carried: CarriedRounds): Body {
        val face = byName.getValue(round.face)
        (face.surface as? Torus)?.let { return ringOf(round, it, byName) }
        val (n1, n2) = sectionOf(round, byName)
        val axis = (face.surface as Cylinder).frame
        val along = face.edges.flatMap(::samples).map { (it - axis.origin) dot axis.z }
        val far = farOf(face, axis, n1, n2)
        val r = signOf(round.arc.convex) * round.radius
        // A full round's flat end runs on along its axis as far as a face slanting across its end leaves it short.
        val trims = if (far == null) emptyList() else trimsOf(round, face, byName)
        val section = sectionOf(axis.z, n1 to n2, r, far)
        // A trim ends the round at an end its edge with the round reaches.
        val reaching = { end: Double ->
            trims.filter { trim ->
                trim.edges.filter { it in face.edges }.flatMap(::samples).any {
                    abs(((it - axis.origin) dot axis.z) - end) <=
                        ON * round.radius
                }
            }
        }
        val low = reaching(along.min())
        val high = reaching(along.max())
        val runOn = { at: Double, way: Vec3, them: List<Face> -> runOn(axis.origin + axis.z * at, way, section, them) }
        // Under a face that carries the fillet on past an end and stays, as far along the axis as that face reaches.
        val under = if (far == null) carried.past(round, face, axis, along.min()..along.max()) else 0.0 to 0.0
        // Into the cube of each ball it ends at, so the two overlap and no face is left between them.
        val onBall = { end: Double -> balls.any { abs(((it - axis.origin) dot axis.z) - end) <= ON * round.radius } }
        val from = along.min() - if (onBall(along.min())) round.radius else maxOf(runOn(along.min(), -axis.z, low), under.first)
        val to = along.max() + if (onBall(along.max())) round.radius else maxOf(runOn(along.max(), axis.z, high), under.second)
        val span = Span(axis.origin + axis.z * from, axis.z, to - from)
        val whole = trims.fold(prism(span, n1 to n2, r, round.face, far)) { piece, trim ->
            // A trim may take the whole of it: the round then filled nothing.
            if (piece.isEmpty) {
                piece
            } else {
                val ended = listOfNotNull(
                    (axis.origin + axis.z * along.min() to -axis.z).takeIf { trim in low },
                    (axis.origin + axis.z * along.max() to axis.z).takeIf { trim in high },
                ).fold(piece) { ending, (at, way) -> endedAt(ending, trim, at, way) }
                notched(ended, trim, axis)
            }
        }
        if (!round.arc.convex || whole.isEmpty) return whole
        // Round an outside edge only what lies past the round is filled: a hole that runs under it, inside the solid, stays.
        val inside = Frame(span.from - span.direction * round.radius, n1, span.direction cross n1)
        val cylinder = Solids.cylinder(round.radius, span.length + 2 * round.radius, "$ROUND${round.face.value}", inside).orFail()
        return Booleans.subtract(whole, cylinder).orFail()
    }

    /**
     * The normals of the two flat faces [round] runs between, each where a rail of it lies, square to the axis of its
     * cylinder: a fillet round a curved edge, or between faces that are not flat, is refused.
     */
    private fun sectionOf(round: Round, byName: Map<FaceName, Face>): Pair<Vec3, Vec3> {
        val face = byName.getValue(round.face)
        val axis = (face.surface as? Cylinder ?: unsupported(listOf(round), "a fillet round a curved edge")).frame
        val normals = listOf(round.sides.first, round.sides.second).map { side ->
            val planes = side.mapNotNull { byName[it]?.surface as? Plane }
            if (planes.size != side.size) unsupported(listOf(round), "a fillet between faces that are not flat")
            val rail = round.rails.firstOrNull { rail -> side.any { byName.getValue(it).edges.contains(rail) } }
                ?: unsupported(listOf(round), "a fillet whose side no longer holds its rail")
            byName.getValue(side.first()).normalAt(rail.midpoint)
        }
        val (n1, n2) = normals.map { (it - axis.z * (it dot axis.z)).normalized() }
        return n1 to n2
    }

    /**
     * Where [face], a round about [axis] between faces facing [n1] and [n2], is a full round, the way from its axis to
     * the middle of its arc, its far point: a round whose walls would meet further past that point than they lie apart
     * across it, or never meet. Taken off, it leaves a flat end there (decided 2026-12-02). Null where it is not one.
     */
    private fun farOf(face: Face, axis: Frame, n1: Vec3, n2: Vec3): Vec3? {
        if (!fullBetween(n1, n2)) return null
        val middle = (axis.z cross (n1 - n2)).normalized()
        return if (face.edges.flatMap(::samples).sumOf { (it - axis.origin) dot middle } < 0.0) -middle else middle
    }

    /**
     * [face] named as the flat end a full round of [rounds] leaves at its far point ([farOf]), where it is that end of
     * the round's wedge: the round's name with [END] after it, answering to the round's own too, so that what was laid
     * over the round's edges goes back on the end's. Null where it is no such end.
     */
    private fun endOf(face: Face, rounds: List<Round>, byName: Map<FaceName, Face>): Face? {
        val plane = face.surface as? Plane ?: return null
        val round = rounds.firstOrNull { face.name.value.startsWith("$PREFIX${it.face.value}.") } ?: return null
        val axis = (byName[round.face]?.surface as? Cylinder)?.frame ?: return null
        val (n1, n2) = sectionOf(round, byName)
        val far = farOf(byName.getValue(round.face), axis, n1, n2) ?: return null
        if (abs(abs(plane.frame.z dot far) - 1.0) > SAME) return null
        return Face(face.surface, face.forward, face.loops, endNameOf(round.face), face.origins + round.face)
    }

    fun endNameOf(round: FaceName): FaceName = FaceName("${round.value}$END")

    /**
     * Whether a round between walls whose outward normals, square to its axis, are [n1] and [n2] is a full round: its
     * walls would meet further past the middle of its arc than they lie apart across it, or never meet.
     */
    fun fullBetween(n1: Vec3, n2: Vec3): Boolean {
        // Each times 1 + n1.n2 / radius: how far past the arc's middle the walls meet, and how far apart its rails lie.
        val closes = (n1 + n2).length - (1.0 + (n1 dot n2))
        val across = (n1 - n2).length * (1.0 + (n1 dot n2))
        return closes > across || (n1 + n2).length <= PARALLEL
    }

    /** Whether any of [rounds] on [body] is a full round, one that comes off as a flat end at its far point ([farOf]). */
    fun anyFull(body: Body, rounds: List<Round>): Boolean {
        return rounds.any { round ->
            val names = round.sides.first + round.sides.second + round.face
            val byName = names.associateWith { body.faceCalled(it) ?: return@any false }
            val face = byName[round.face] ?: return@any false
            val cylinder = face.surface as? Cylinder ?: return@any false
            val sides = listOf(round.sides.first, round.sides.second)
            if (sides.any { side -> side.any { byName[it]?.surface !is Plane } }) return@any false
            val (n1, n2) = outcomeOf { sectionOf(round, byName) }.orNull() ?: return@any false
            farOf(face, cylinder.frame, n1, n2) != null
        }
    }

    /** The ring that fills [round], a fillet all the way round a rim on [torus], out to the sharp edge it rounds. */
    private fun ringOf(round: Round, torus: Torus, byName: Map<FaceName, Face>): Body {
        val axis = torus.frame
        // Each side's face that holds a rail: a side of several faces may hold it on any of them.
        val rails = listOf(round.sides.first, round.sides.second).map { side ->
            side.mapNotNull { byName[it] }.firstNotNullOfOrNull { face -> round.rails.firstOrNull { it in face.edges }?.let { face to it } }
                ?: unsupported(listOf(round), "a face it rounded is gone")
        }
        if (rails.any { !it.second.isClosed }) unsupported(listOf(round), "a fillet part of the way round a rim")
        val radial = across(rails.first().second.midpoint - axis.origin, axis.z).normalized()
        val (n1, n2) = rails.map { (face, rail) ->
            val at = rail.midpoint - axis.origin
            face.normalAt(axis.origin + radial * across(at, axis.z).length + axis.z * (at dot axis.z))
        }
        return ring(
            Frame(axis.origin, radial, axis.z),
            axis.origin + radial * torus.major,
            n1 to n2,
            signOf(round.arc.convex) * round.radius,
        )
            .named("$PREFIX${round.face.value}")
    }

    /**
     * The material [round], all the way round a rim as [rim] was, adds or takes off at [radius] round the sharp [edges]
     * between the faces it rounds: the ring out to that edge less the tube of the fillet, with the ring itself.
     */
    private fun ringAt(round: Round, edges: List<Edge>, sharp: Sharp, rim: Torus, radius: Double): Pair<Body, Body> {
        val edge = edges.singleOrNull()?.takeIf { it.isClosed } ?: unsupported(listOf(round), "a fillet part of the way round a rim")
        val axis = (edge.curve as? Circle)?.frame ?: rim.frame
        val corner = edge.midpoint
        val radial = across(corner - axis.origin, axis.z).normalized()
        val sides = listOf(round.sides.first, round.sides.second).map { side ->
            side.mapNotNull { sharp.byName[it] }.distinct().ifEmpty { unsupported(listOf(round), "a face it rounded is gone") }
        }
        val (n1, n2) = sides.map { it.first().normalAt(corner) }
        val r = signOf(round.arc.convex) * radius
        val centre = corner - (n1 + n2) * (r / (1.0 + (n1 dot n2)))
        sharp.fits(round, sides[0], listOf(centre + n1 * r))
        sharp.fits(round, sides[1], listOf(centre + n2 * r))
        val frame = Frame(axis.origin, radial, axis.z)
        val wedge = ring(frame, centre, n1 to n2, r).named("$PREFIX${round.face.value}")
        val middle = Vec2((centre - frame.origin) dot frame.x, (centre - frame.origin) dot frame.y)
        val tube = Solids.revolve(Profile.circle(radius, middle), frame, UPRIGHT, TWO_PI, "$ROUND${round.face.value}").orFail()
        return wedge to Booleans.subtract(wedge, tube).orFail()
    }

    /**
     * The ring turned about [frame]'s y axis whose section, in its xy plane, is the triangle between the corner where the
     * two faces meet and the places a radius [r] from [centre] where a fillet about it touches them, facing [normals];
     * [r] is negative in an inside corner.
     */
    private fun ring(frame: Frame, centre: Vec3, normals: Pair<Vec3, Vec3>, r: Double): Named {
        val (n1, n2) = normals
        fun local(v: Vec3) = Vec2((v - frame.origin) dot frame.x, (v - frame.origin) dot frame.y)
        val corner = centre + (n1 + n2) * (r / (1.0 + (n1 dot n2)))
        // From rail to rail, not by way of the tube's middle: a face through that meets the tube along two circles at once.
        val profile = Profile.polygon(listOf(centre + n1 * r, corner, centre + n2 * r).map(::local))
        return Named { name -> Solids.revolve(profile, frame, UPRIGHT, TWO_PI, name).orFail() }
    }

    /** Where the three faces [faces] of a ball's corner meet, each plane as it lies in [byName]. */
    private fun cornerPoint(faces: List<Pair<Vec3, FaceName>>, byName: Map<FaceName, Face>): Vec3 {
        val (a, b, c) = faces.map { (n, face) -> n to (n dot byName.getValue(face).edges.first().startVertex.position) }
        return ((b.first cross c.first) * a.second + (c.first cross a.first) * b.second + (a.first cross b.first) * c.second) /
            (a.first dot (b.first cross c.first))
    }

    /**
     * The corner a ball [name] goes back into at [radius]: the three faces it stands from, each with its normal towards
     * [point], where they meet, and its middle a radius from each.
     */
    private class Corner(val name: FaceName, faces: List<Pair<Vec3, FaceName>>, point: Vec3, radius: Double) {
        val axes = faces.map { it.first }
        val centre = point - (axes[0] + axes[1] + axes[2]) * radius

        /**
         * How far along [direction] from [from] the plane through the ball's middle square to it lies, where a fillet whose
         * axis runs from [from] along [direction] passes through the middle, within the [tolerance]: null where it does not.
         */
        fun across(from: Vec3, direction: Vec3, tolerance: Tolerance): Double? {
            val along = (centre - from) dot direction
            val off = (centre - from - direction * along).length
            return along.takeIf { off <= tolerance.linear && axes.any { abs(abs(it dot direction) - 1.0) <= SAME } }
        }
    }

    /** The solid a fillet goes back on, its faces by every name they answer to. */
    internal class Sharp(
        val body: Body,
        val byName: Map<FaceName, Face>,
        val tolerance: Tolerance,
        val holes: Set<FaceName> = emptySet(),
        val laid: Set<FaceName> = emptySet(),
    ) {
        /**
         * How far past [at], the end of a fillet's edge, its wedge runs on [way] along [lines], its corner and rails,
         * to where each crosses a face that ends it there, other than the faces [laid] fillets round: a face slanting away, as a
         * drafted wall's foot, leaves the wedge's square end short of it, or a cone across it. It runs on only where
         * what lies past that face is what the wedge makes, material where it fills an inside corner and none where
         * it cuts an outside edge; into one of [holes] it runs a radius further, the hole cut through it again.
         */
        fun runOn(at: Vertex, way: Vec3, lines: List<Vec3>, round: Round, radius: Double): Double {
            val meeting = body.facesAt[at].orEmpty().filter { face ->
                WedgesWork.runOnFacesChecked++
                face.origins.none { it in laid }
            }
            return meeting.maxOfOrNull { face ->
                val normal = face.normalAt(at.position)
                val slant = normal dot way
                val wall = axisOf(face)
                when {
                    // A hole's wall is met where each line goes into it, on its own round surface: a wall meeting the end
                    // smoothly, as one tangent to a face the fillet rounds, still stands across the lines further on.
                    face.name in holes && wall != null -> lines.maxOf { into(face.surface, wall, it, way) } + radius
                    abs(slant) <= PARALLEL || (slant < 0.0) == round.arc.convex -> 0.0
                    else -> lines.maxOf { ((at.position - it) dot normal) / slant }
                }
            }?.coerceAtLeast(0.0) ?: 0.0
        }

        /** Refuses [round] where none of [at], places its fillet would touch one of [faces], lies on any of them: no room for it. */
        fun fits(round: Round, faces: List<Face>, at: List<Vec3>) {
            if (at.all { place -> faces.all { it.locate(place, tolerance) == Containment.OUTSIDE } }) {
                fail(
                    FailureKind.INVALID_INPUT,
                    "the radius is too large for ${round.face.value}: the fillet would run past ${faces.first().name.value}",
                    at.take(1),
                    listOf(round.face) + faces.map { it.name },
                    remedy = "use a smaller radius, or move the face less far",
                )
            }
        }
    }

    /** A solid to be made once its name is known. */
    private fun interface Named {
        fun named(name: String): Body
    }

    /**
     * How far from [from] on [way] the line goes into the round wall on [surface] about [axis], a cylinder or cone:
     * where it crosses that surface first, if ahead; none where it misses the wall or starts within it.
     */
    private fun into(surface: Surface, axis: Frame, from: Vec3, way: Vec3): Double {
        val (radius, slope) = when (surface) {
            is Cone -> surface.radius to surface.slope
            is Cylinder -> surface.radius to 0.0
            else -> return 0.0
        }
        // Square to the axis the point lies radius + slope * v from it, v its height along it: a quadratic in t.
        val o = from - axis.origin
        val v0 = o dot axis.z
        val dv = way dot axis.z
        val p = o - axis.z * v0
        val d = way - axis.z * dv
        val r0 = radius + slope * v0
        val a = (d dot d) - slope * slope * dv * dv
        val b = 2.0 * ((p dot d) - slope * dv * r0)
        val c = (p dot p) - r0 * r0
        val disc = b * b - 4.0 * a * c
        if (abs(a) <= PARALLEL || disc < 0.0) return 0.0
        val roots = listOf((-b - sqrt(disc)) / (2.0 * a), (-b + sqrt(disc)) / (2.0 * a)).sorted()
        return roots.first().coerceAtLeast(0.0).takeIf { roots.last() >= 0.0 } ?: 0.0
    }

    private fun across(v: Vec3, axis: Vec3): Vec3 = v - axis * (v dot axis)

    /**
     * The prism along [axis] whose section runs from the axis out to the two faces, facing
     * [normals], a radius [r] away, and on to the corner where they meet; [r] is negative in an inside corner.
     */
    private fun prism(axis: Span, normals: Pair<Vec3, Vec3>, r: Double, name: FaceName, far: Vec3?): Body {
        val (n1, _) = normals
        val frame = Frame(axis.from, n1, axis.direction cross n1)
        fun local(v: Vec3) = Vec2(v dot frame.x, v dot frame.y)
        val profile = Profile.polygon(sectionOf(axis.direction, normals, r, far).map(::local))
        return Solids.extrude(profile, frame, axis.length, "$PREFIX${name.value}").orFail()
    }

    /**
     * The section of [prism] about an axis running [direction], from the axis: out to the two faces facing [normals] a
     * radius [r] away and on to the corner where they meet, or where the round is a full one, along each wall carried
     * on to the flat end square to [far] at its far point.
     */
    private fun sectionOf(direction: Vec3, normals: Pair<Vec3, Vec3>, r: Double, far: Vec3?): List<Vec3> {
        val (n1, n2) = normals
        val section = if (far == null) {
            listOf(n1 * r, (n1 + n2) * (r / (1.0 + (n1 dot n2))), n2 * r)
        } else {
            val walls = listOf(n1, n2).map { n ->
                val rail = n * r
                val way = (direction cross n).normalized().let { if ((it dot far) < 0.0) -it else it }
                rail + way * ((abs(r) - (rail dot far)) / (way dot far))
            }
            listOf(n1 * r, walls[0], walls[1], n2 * r)
        }
        return listOf(Vec3.ZERO) + section
    }

    /**
     * [piece], a full round's wedge run on [way] past [at], an end of its axis, less what lies there past [trim], a flat
     * face slanting back across that end: the wedge ends on it, as the round did.
     */
    private fun endedAt(piece: Body, trim: Face, at: Vec3, way: Vec3): Body {
        val plane = trim.surface as Plane
        val normal = trim.normalAt(trim.edges.first().midpoint)
        if ((normal dot way) > -PARALLEL) return piece
        val reach = (piece.bounds.max - piece.bounds.min).length
        val square = Frame.fromZ(at, way)
        val beyond = Solids.box(
            Vec3(2 * reach, 2 * reach, reach),
            "$HOLE${trim.name.value}",
            Frame(at - square.x * reach - square.y * reach, square.x, square.y),
        ).orFail()
        val u = plane.frame.x
        val v = u cross normal
        val past = Solids.box(
            Vec3(2 * reach, 2 * reach, reach),
            "$HOLE${trim.name.value}",
            Frame(plane.frame.origin - u * reach - v * reach, u, v),
        ).orFail()
        return Booleans.subtract(piece, Booleans.intersect(beyond, past).orFail()).orFail()
    }

    /**
     * [piece], a full round's wedge, less what lies behind [trim], a flat face the round about [axis] meets along a line
     * running with it, along the stretch of the axis the trim spans: the round stops at that line, nothing past it
     * filled, as a ledge under it cut the round off there.
     */
    private fun notched(piece: Body, trim: Face, axis: Frame): Body {
        val plane = trim.surface as Plane
        val normal = trim.normalAt(trim.edges.first().midpoint)
        if (abs(normal dot axis.z) > PARALLEL) return piece
        val reach = (piece.bounds.max - piece.bounds.min).length + (trim.bounds.max - trim.bounds.min).length
        val along = trim.edges.flatMap(::samples).map { (it - axis.origin) dot axis.z }
        val slab = Solids.box(
            Vec3(2 * reach, 2 * reach, along.max() - along.min()),
            "$HOLE${trim.name.value}",
            Frame(axis.origin + axis.z * along.min() - axis.x * reach - axis.y * reach, axis.x, axis.y),
        ).orFail()
        val u = plane.frame.x
        val v = u cross normal
        val behind = Solids.box(
            Vec3(2 * reach, 2 * reach, reach),
            "$HOLE${trim.name.value}",
            Frame(plane.frame.origin - u * reach - v * reach, u, v),
        ).orFail()
        return Booleans.subtract(piece, Booleans.intersect(slab, behind).orFail()).orFail()
    }

    /** The flat faces that end or notch [face], a full round, other than those it runs between: what it fills stops at each. */
    private fun trimsOf(round: Round, face: Face, byName: Map<FaceName, Face>): List<Face> {
        val sides = round.sides.first + round.sides.second
        return byName.values.distinct().filter { other ->
            other !== face && other.name !in sides && other.surface is Plane && other.edges.any { it in face.edges }
        }
    }

    /**
     * How far past [at], an end of a full round's axis, its wedge of [section] runs on [way] to the last of [trims]
     * that slants back across that end, the solid past it: none where none does.
     */
    private fun runOn(at: Vec3, way: Vec3, section: List<Vec3>, trims: List<Face>): Double = trims.maxOfOrNull { trim ->
        val plane = trim.surface as Plane
        val normal = trim.normalAt(trim.edges.first().midpoint)
        val slant = normal dot way
        if (slant > -PARALLEL) 0.0 else section.maxOf { ((plane.frame.origin - (at + it)) dot normal) / slant }
    }?.coerceAtLeast(0.0) ?: 0.0

    private fun ballOf(ball: Face, rounds: List<Round>, byName: Map<FaceName, Face>, convex: Boolean, tolerance: Tolerance): Body {
        val sphere = ball.surface as Sphere
        return box(sphere.frame.origin, cornerOf(ball, rounds, byName, convex).map { it.first }, sphere.radius, ball.name, tolerance)
    }

    /**
     * The three faces a ball of [rounds] stands a radius from, each with its normal towards the corner they meet in: out
     * of the solid round an outside corner, into it in an inside one. They meet square or the ball is refused.
     */
    fun cornerOf(ball: Face, rounds: List<Round>, byName: Map<FaceName, Face>, convex: Boolean): List<Pair<Vec3, FaceName>> {
        val sphere = ball.surface as Sphere
        val centre = sphere.frame.origin
        val sign = signOf(convex)
        val faces = rounds.flatMap { it.sides.first + it.sides.second }.mapNotNull { byName[it] }
            .filter { it.surface is Plane }
            .map { side -> side.edges.first().midpoint.let { at -> Triple(side.normalAt(at), at, side.name) } }
            .filter { (n, at) -> abs(((at - centre) dot n) - sign * sphere.radius) <= ON * maxOf(1.0, sphere.radius) }
            .map { (n, _, name) -> n * sign to name }
            .fold(emptyList<Pair<Vec3, FaceName>>()) { found, n ->
                if (found.any { it.first.distanceTo(n.first) <= SAME }) {
                    found
                } else {
                    found +
                        n
                }
            }
        if (faces.size != CORNER ||
            !orthogonal(faces.map { it.first })
        ) {
            unsupported(rounds, "a ball where its three faces do not meet square")
        }
        return faces
    }

    /** The cube at [centre] with its edges [size] long along [axes], three square to each other. */
    private fun box(centre: Vec3, axes: List<Vec3>, size: Double, name: FaceName, tolerance: Tolerance): Body {
        val (a, b, c) = axes
        val (x, y) = if (((a cross b) dot c) > 0) a to b else b to a
        return Solids.box(Vec3(size, size, size), "$PREFIX${name.value}", Frame(centre, x, y), tolerance).orFail()
    }

    /** A stretch of a line: [length] along [direction] from [from]. */
    private class Span(val from: Vec3, val direction: Vec3, val length: Double)

    private fun signOf(convex: Boolean) = if (convex) 1.0 else -1.0

    private fun orthogonal(normals: List<Vec3>): Boolean =
        normals.indices.all { i -> normals.indices.all { j -> i == j || abs(normals[i] dot normals[j]) <= PARALLEL } }

    /**
     * The round holes that cross [rounds], each as a cylinder [past] its ends either way (the body's size where null): the
     * wedge that fills an outside fillet is cut through by them again, and the material put back in an inside corner. A
     * flat face there ends the fillet, as its prism ends.
     */
    private fun crossingHoles(body: Body, rounds: List<Round>, past: Double?, tolerance: Tolerance, carried: CarriedRounds?): List<Body> =
        crossing(body, rounds, carried = carried).filter { (_, hole) -> hole }.map { (face, _) ->
            solidAlong(face, past ?: (body.bounds.let { (it.max - it.min).length } * 2), HOLE, tolerance)
        }

    /**
     * The round rails or pins joined on across [rounds] after they were made, each as a cylinder run on [past] its own
     * ends into the fillet's corner: rounding the edge again takes nothing of them away, as the solid's maker joined them
     * on over whatever the fillet left.
     */
    private fun crossingBosses(body: Body, rounds: List<Round>, past: Double, tolerance: Tolerance): List<Body> =
        crossing(body, rounds).filter { (_, hole) -> !hole }.map { (face, _) -> solidAlong(face, past, BOSS, tolerance) }

    /**
     * Whether a round rail or pin was joined on across [rounds] of [body] after they were made: blending their edges again
     * would round it off with them, where [rounded] leaves it whole. A fillet of the body's own crossing them, [fillets],
     * is none: a block's upright round under the rim's, its end laid over it, is blended again with the rim.
     */
    fun joinedOver(body: Body, rounds: List<Round>, fillets: () -> Set<FaceName>): Boolean {
        val bosses = outcomeOf { crossing(body, rounds) }.orNull()?.filter { (_, hole) -> !hole }.orEmpty()
        return bosses.isNotEmpty() && bosses.any { (face, _) -> face.name !in fillets() }
    }

    /**
     * The faces that cross [rounds] where they are no rails of them, each with whether it is a round hole's wall or else a
     * round boss's: a face that is neither is refused, or left out where not [strict].
     */
    internal fun crossing(
        body: Body,
        rounds: List<Round>,
        strict: Boolean = true,
        carried: CarriedRounds? = null,
        beside: (Edge) -> List<Face> = { body.facesOf[it].orEmpty() },
    ): List<Pair<Face, Boolean>> {
        val chain = rounds.flatMap { it.chain }.toSet()
        val rails = rounds.flatMap(Round::rails).toSet()
        // A piece of the chain not among [rounds], as one that rounded an edge of a fillet taken off with it, is not put
        // back: what it ran along says nothing of what crosses the rest.
        val back = rounds.mapTo(LinkedHashSet()) { it.face }
        // A face the chain rounds, as a shoulder a fillet runs along, ends a piece of it but crosses none.
        val rounded = rounds.flatMapTo(LinkedHashSet()) { it.sides.first + it.sides.second }
        return body.facesCalledAny(chain).filter { it.name in back || it.surface is Sphere }.flatMap { face ->
            face.loops.flatMap { it.coedges }.filter { it.edge !in rails }.flatMap { use ->
                beside(use.edge).filter { wall ->
                    wall.name !in chain && wall.name !in rounded && wall.surface !is Plane &&
                        !endsAlong(face, wall) && !capsRound(face, wall, use) && carried?.on(use.edge, face, wall) != true
                }
            }
        }.distinct().mapNotNull { face ->
            val axis = axisOf(face) ?: if (strict) {
                unsupported(rounds, "a face crossing the fillet, ${face.name.value}, that is not a round hole or rail")
            } else {
                return@mapNotNull null
            }
            val point = face.edges.first().midpoint
            val out = (point - axis.origin) - axis.z * ((point - axis.origin) dot axis.z)
            face to ((face.normalAt(point) dot out) < 0)
        }
    }

    // At a convex trim the fillet runs inside the wall. At a boss joined over it the fillet runs outside.
    private fun capsRound(fillet: Face, wall: Face, use: Coedge): Boolean {
        val axis = axisOf(wall) ?: return false
        val point = use.edge.midpoint
        val normal = wall.normalAt(point)
        val offset = point - axis.origin
        if ((normal dot (offset - axis.z * (offset dot axis.z))) <= 0.0) return false
        val tangent = use.edge.curve.derivative((use.startParameter + use.endParameter) / 2)
        val inward = fillet.normalAt(point) cross if (use.forward) tangent else -tangent
        return (inward dot normal) < 0.0
    }

    /**
     * Whether [end], a cone's face, stands round an axis that runs along [fillet]'s, a straight fillet's: the fillet
     * ends on it, as a ring's tick mark runs out through the chamfer round its rim, and it crosses nothing. A cylinder
     * round such an axis meets the fillet only along its length.
     */
    private fun endsAlong(fillet: Face, end: Face): Boolean {
        val way = (fillet.surface as? Cylinder)?.frame?.z ?: return false
        val axis = (end.surface as? Cone)?.frame?.z ?: return false
        return abs(abs(way dot axis) - 1.0) <= SAME
    }

    /** How far [wall], a round hole's, lies from its axis at most. */
    private fun reachOf(wall: Face): Double {
        val axis = axisOf(wall) ?: return 0.0
        return wall.edges.flatMap(::samples).maxOf { (it - axis.origin).let { d -> (d - axis.z * (d dot axis.z)).length } }
    }

    /**
     * Whether [point] lies inside the whole round wall [wall] lies on, a hole's cylinder or cone, by more than [tolerance],
     * between the ends of the wall along its axis: in the hole, not past where it ends.
     */
    private fun insideWall(wall: Face, point: Vec3, tolerance: Tolerance): Boolean {
        val axis = axisOf(wall) ?: return false
        val along = wall.edges.flatMap(::samples).map { (it - axis.origin) dot axis.z }
        val v = (point - axis.origin) dot axis.z
        if (v < along.min() || v > along.max()) return false
        val off = ((point - axis.origin) - axis.z * v).length
        val radius = when (val surface = wall.surface) {
            is Cone -> surface.radius + surface.slope * v
            is Cylinder -> surface.radius
            else -> return false
        }
        return off < radius - tolerance.linear
    }

    /** The axis of [face], a round hole's or rail's wall: straight, or drafted as a cone; null where it is neither. */
    private fun axisOf(face: Face): Frame? = when (val surface = face.surface) {
        is Cylinder -> surface.frame
        is Cone -> surface.frame
        else -> null
    }

    /** The whole cylinder or cone [face] lies on ([axisOf]), run on [past] the ends of the face along its axis, named after it with [prefix]. */
    private fun solidAlong(face: Face, past: Double, prefix: String, tolerance: Tolerance): Body =
        (face.surface as? Cone)?.let { coneAlong(face, it, past, prefix, tolerance) } ?: cylinderAlong(face, past, prefix, tolerance)

    /** The whole cone [face] lies on, run on [past] the ends of the face along its axis, but never past its point: there it ends. */
    private fun coneAlong(face: Face, cone: Cone, past: Double, prefix: String, tolerance: Tolerance): Body {
        val axis = cone.frame
        val along = face.edges.flatMap(::samples).map { (it - axis.origin) dot axis.z }
        val tip = if (cone.slope == 0.0) null else -cone.radius / cone.slope
        val low = tip?.takeIf { it > along.min() - past && it < along.min() } ?: (along.min() - past)
        val high = tip?.takeIf { it < along.max() + past && it > along.max() } ?: (along.max() + past)
        val outline = listOf(low, high).map { Vec2(cone.radius + cone.slope * it, it) }
            .let { (from, to) -> listOf(Vec2(0.0, low), from, to, Vec2(0.0, high)) }
            .distinct()
        return Solids.revolve(
            Profile.polygon(outline),
            Frame(axis.origin, axis.x, axis.z),
            UPRIGHT,
            TWO_PI,
            "$prefix${face.name.value}",
            tolerance,
        )
            .orFail()
    }

    /** The whole cylinder [face] lies on, run on [past] the ends of the face along its axis, named after it with [prefix]. */
    private fun cylinderAlong(face: Face, past: Double, prefix: String, tolerance: Tolerance): Body {
        val cylinder = face.surface as Cylinder
        val axis = cylinder.frame
        val along = face.edges.flatMap(::samples).map { (it - axis.origin) dot axis.z }
        val from = along.min() - past
        return Solids.cylinder(
            cylinder.radius,
            along.max() + past - from,
            "$prefix${face.name.value}",
            Frame(axis.origin + axis.z * from, axis.x, axis.y),
            tolerance,
        ).orFail()
    }

    fun samples(edge: Edge): List<Vec3> = (0..SAMPLES).map { edge.curve.point(edge.start + (edge.end - edge.start) * it / SAMPLES) }

    private fun unsupported(rounds: List<Round>, what: String): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "taking off this fillet is not built yet: $what",
        faces = rounds.map { it.face },
    )

    private const val PREFIX = "wedge:"

    /** What follows a full round's name in that of the flat end it leaves. */
    private const val END = ".end"
    private const val ROUND = "round:"
    private const val HOLE = "hole:"
    private const val BOSS = "boss:"

    /** How many radii a rail joined on across a fillet is run on past its own end, through the fillet's wedge. */
    private const val BOSS_REACH = 2.0
    private const val SAMPLES = 8
    private const val PARALLEL = 1e-9
    private const val SAME = 1e-6

    /** How near a face's plane lies to a radius from a ball's centre, as a share of that radius, to be one it rounds. */
    private const val ON = 1e-6

    private const val CORNER = 3
    private val UPRIGHT = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
}

/** Counted face checks in [Wedges] vertex-incident queries. */
internal object WedgesWork {
    @Volatile
    var runOnFacesChecked = 0L
}

private fun requireWedgeSides(sharp: Body, was: Body, rounds: List<Round>, failWith: (List<Round>, String) -> Nothing) {
    rounds.forEach { round ->
        if (was.facesCalled(round.face).lastOrNull()?.surface is Torus) return@forEach
        val planar = listOf(round.sides.first, round.sides.second).all { side ->
            side.any { name -> sharp.facesAnswering(name).any { it.surface is Plane } }
        }
        if (!planar) failWith(listOf(round), "a fillet between faces that are not flat")
    }
}
