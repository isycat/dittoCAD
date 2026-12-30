package dittocad.kernel.construct

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.boolean.unionAt
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.area
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs

/**
 * The flat [face] of an arm that a fillet joins to a round hub, moved along its normal where its fillets neither go with
 * it nor come off: the arm is planed off below them, its walls run on to where the face lands and up to the hub, the
 * fillets of its rim and then those round the hub are rolled anew between them, and the arm so made is joined on. Where
 * the face lands level with the hub's top the fillet between the two has no width left, and the face runs on into the hub.
 */
internal class ArmRunAnew(private val body: Body, private val face: Face, private val asked: Tolerance) {
    private val worked = asked.over(body)
    private val normal by lazy { face.normalAt(face.edges.first().midpoint) }
    private val rounds by lazy { Rounds.withSwept(body, worked) }
    private val beside by lazy { rounds.filter { face.name in it.sides.first || face.name in it.sides.second } }

    /** The body with the face moved [distance]; null where it lies on no such arm, or no sound solid comes of it. */
    fun moved(distance: Double): Body? {
        if (face.surface !is Plane) return null
        val cove = beside.filterNot { it.arc.convex }.singleOrNull() ?: return null
        val leant = body.facesCalledAny(cove.sides.first + cove.sides.second)
        val wall = leant.singleOrNull { it.surface is Cylinder && it.forward } ?: return null
        val across = abs((wall.surface as Cylinder).frame.z dot normal) <= worked.angular
        return if (across) outcomeOf { Arm(cove, wall, wall.surface as Cylinder).landed(distance) }.orNull() else null
    }

    private inner class Arm(private val cove: Round, private val hub: Face, private val round: Cylinder) {
        private val centre = round.frame.origin
        private val way = (round.frame.z cross normal).normalized().let { if ((face.bounds.center - centre) dot it > 0.0) -it else it }
        private val along = way cross normal
        private val size = body.bounds.size.length

        private val rims = beside.filter { it.arc.convex }
        private val replaced = generateSequence(beside) { known ->
            val names = known.mapTo(LinkedHashSet()) { it.face }
            val onto = rounds.filter { it.face !in names && (it.sides.first + it.sides.second).any(names::contains) }
            (known + onto).takeIf { onto.isNotEmpty() }
        }.last()
        private val coves = rounds.filter { !it.arc.convex && hub.name in it.sides.first + it.sides.second }
        private val ends = rounds.filter { it.arc.convex && hub.name in it.sides.first + it.sides.second }
        private val straight = body.facesBeside(face).filter { other -> beside.none { it.face == other.name } }
        private val balls = straight.filter { it.surface is Sphere && it.forward }
        private val rimWalls = rims.flatMapTo(LinkedHashSet()) { it.sides.first + it.sides.second } - face.name
        private val walls = body.facesCalledAny(rimWalls) + straight

        private fun height(p: Vec3) = (p - centre) dot normal
        private fun out(p: Vec3) = (p - centre) dot way
        private fun aside(p: Vec3) = (p - centre) dot along

        /** The furthest points of [faces]' edges [direction]'s way and against it, and their ends. */
        private fun turns(faces: Collection<Face>, direction: Vec3): List<Vec3> = faces.flatMap { it.edges }.distinct().flatMap { edge ->
            listOf(edge.startVertex.position, edge.endVertex.position) + edge.extremes(direction).map(edge.curve::point)
        }

        private fun called(rounds: List<Round>) = body.facesCalledAny(rounds.map { it.face }.toSet())

        private fun box(outs: Pair<Double, Double>, asides: Pair<Double, Double>, heights: Pair<Double, Double>): Body {
            val (low, high) = heights
            val corners = listOf(Vec2(outs.first, low), Vec2(outs.second, low), Vec2(outs.second, high), Vec2(outs.first, high))
            val frame = Frame(centre + along * asides.first, way, normal)
            return Solids.extrude(Profile.polygon(corners), frame, asides.second - asides.first, BOX, asked).orFail()
        }

        private fun rod(radius: Double, asides: Pair<Double, Double>): Body =
            Solids.cylinder(radius, asides.second - asides.first, ROD, Frame.fromZ(centre + along * asides.first, along), asked).orFail()

        private fun ball(of: Sphere): Body {
            val middle = Vec2(0.0, 0.0)
            val (pole, start) = Vec2(0.0, of.radius) to Vec2(0.0, -of.radius)
            val arcs = listOf(Vec2(of.radius, 0.0), pole).map { Segment.ArcTo(it, middle, counterclockwise = true) }
            val half = Profile(ProfileLoop.Path(start, arcs + Segment.LineTo(start)))
            val frame = Frame(of.frame.origin, way, normal)
            return Solids.revolve(half, frame, Axis2(middle, Vec2(0.0, 1.0)), 2 * PI, BALL, asked).orFail()
        }

        fun landed(distance: Double): Body? {
            val landing = height(face.edges.first().midpoint) + distance
            val (low, top) = sliceUnder(landing) ?: return null
            val solids = balls.map { ball(it.surface as Sphere) }
            val far = balls.maxOfOrNull { out((it.surface as Sphere).frame.origin) } ?: -size
            val rolled = raised(solids, far, low to top, landing)?.let { rolled(it, low, landing) } ?: return null
            val inner = rod(round.radius - (rims + coves).maxOf { it.radius }, -size to size)
            val arm = (solids + inner).fold(rolled) { left, solid -> Booleans.subtract(left, solid, asked).orFail() }
            val over = (solids + rod(round.radius, -size to size)).fold(box(far to 0.0, -size to size, low to size)) { left, solid ->
                Booleans.subtract(left, solid, asked).orFail()
            }
            val planed = Booleans.subtract(ranOn(arm), over, asked).orFail()
            // The planed body keeps none of the fitted edges the fillets had, so what meets the arm meets it as asked.
            return named(unionAt(planed, arm, asked, asked).orFail(), landing).takeIf(::sound)
        }

        /** Two levels below [landing] with no corner of the arm's walls between them, each a third in, clear of every fillet. */
        private fun sliceUnder(landing: Double): Pair<Double, Double>? {
            val lowest = turns(called(replaced), normal).minOf(::height)
            val under = turns(walls + hub, normal).map(::height).filter { it < lowest - worked.linear }.maxOrNull() ?: return null
            val third = (lowest - under) / 3
            return (under + third to lowest - third).takeIf { (_, top) -> landing > top && landing <= round.radius + worked.linear }
        }

        /** The arm between the levels [slice], cut off short of the hub, its end run on to the hub's axis and its top to [landing]. */
        private fun raised(solids: List<Body>, far: Double, slice: Pair<Double, Double>, landing: Double): Body? {
            val reached = turns(called(coves), way).minOf(::out)
            val straightFrom = turns(walls + face + called(rims), way).map(::out).filter { it < reached }.maxOrNull() ?: return null
            val end = (reached + straightFrom) / 2
            val box = box(far to end, -size to size, slice)
            val cut = solids.fold(Booleans.intersect(body, box, asked).orFail()) { left, solid ->
                Booleans.union(left, Booleans.intersect(solid, box, asked).orFail(), asked).orFail()
            }
            val cap = cut.sideAt(way, end, ::out)
            val square = cut.facesBeside(cap).all { wall ->
                (wall.surface as? Plane)?.let { abs(it.frame.z dot way) <= worked.angular } == true
            }
            if (!square) return null
            val long = FaceMoves.moved(cut, cap.name, -end, asked) { true }
            val lid = long.sideAt(normal, slice.second, ::height)
            return FaceMoves.moved(long, lid.name, landing - slice.second, asked) { true }
        }

        /** The one face that [lies] so. Cut across a slot the arm falls in pieces, each with an end of its own: that is no one arm to run on. */
        private fun Body.sideAt(direction: Vec3, at: Double, measure: (Vec3) -> Double): Face =
            faces.singleOrNull { it.lies(direction, at, measure) }
                ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "an arm parted by a slot is not run on yet", listOf(centre))

        /** Whether this face is flat across [direction] and lies [at] so far along it as [measure] says. */
        private fun Face.lies(direction: Vec3, at: Double, measure: (Vec3) -> Double): Boolean = surface is Plane &&
            (normalAt(edges.first().midpoint) - direction).length <= worked.angular &&
            abs(measure(edges.first().midpoint) - at) <= worked.linear

        /** [sharp] joined to the hub's piece beside it, its rim and then the corner round the hub filleted; null with rims of two sizes. */
        private fun rolled(sharp: Body, low: Double, landing: Double): Body? {
            val sides = sharp.sideAt(way, 0.0, ::out).edges.map { aside(it.midpoint) }.let { it.min() to it.max() }
            val hubs = turns(listOf(hub), along).map(::aside).let { it.min() to it.max() }
            val covered = turns(called(coves), along).map(::aside).let { it.min() to it.max() }
            val from = if (hubs.first >= sides.first - worked.linear) sides.first else (hubs.first + covered.first) / 2
            val to = if (hubs.second <= sides.second + worked.linear) sides.second else (hubs.second + covered.second) / 2
            val beyond = turns(listOf(hub), way).filter { height(it) > low }.map(::out).filter { it > worked.linear }
            val past = beyond.minOrNull() ?: round.radius
            val room = box(-size to past / 2, -size to size, low to size)
            val piece = Booleans.intersect(rod(round.radius, from to to), room, asked).orFail()
            val joined = Booleans.union(sharp, piece, asked).orFail()
            val sizes = rims.map { it.radius }
            if (sizes.isNotEmpty() && sizes.max() - sizes.min() > worked.linear) return null
            val rimmed = sizes.firstOrNull()?.let { radius ->
                val lid = joined.sideAt(normal, landing, ::height)
                val tops = lid.edges.filter { edge -> joined.facesOn(edge).any { it !== lid && it.isRimWall() } }
                val hubEnds = joined.faces.filter(::onHub).flatMap { on -> on.edges.filter { edge -> joined.roundedEnd(edge, on) } }
                Blends.fillet(joined, tops + hubEnds, radius, RIM, asked, chain = true).orFail()
            } ?: joined
            val corners = rimmed.faces.filter(::onHub).flatMap { on -> on.edges.filter { edge -> rimmed.turn(edge, on) > worked.angular } }
            return if (corners.isEmpty()) rimmed else Blends.fillet(rimmed, corners, cove.radius, COVE, asked, chain = true).orFail()
        }

        private fun Face.isRimWall(): Boolean = rimWalls.any(::answersTo)

        /** Whether [edge] of the hub's side [on] is its end at a wall of the arm, rounded as the arm's rim is. */
        private fun Body.roundedEnd(edge: Edge, on: Face): Boolean = turn(edge, on) < -worked.angular &&
            facesOn(edge).any { wall -> wall.isRimWall() && ends.any { (it.sides.first + it.sides.second).any(wall::answersTo) } }

        /** How the solid turns over [edge] from [on] to the face beside it: above nothing in a corner, below it over an outside edge. */
        private fun Body.turn(edge: Edge, on: Face): Double {
            val other = facesOn(edge).singleOrNull { it !== on } ?: return 0.0
            val use = on.loops.flatMap { it.coedges }.first { it.edge === edge }
            val ahead = edge.curve.derivative((edge.start + edge.end) / 2) * (if (use.forward == (edge.end > edge.start)) 1.0 else -1.0)
            return other.normalAt(edge.midpoint) dot (on.normalAt(edge.midpoint) cross ahead).normalized()
        }

        private fun onHub(of: Face): Boolean = (of.surface as? Cylinder)?.let {
            of.forward && abs(it.radius - round.radius) <= worked.linear && (it.frame.z cross round.frame.z).length <= worked.angular
        } == true

        private fun ranOn(arm: Body): Body {
            val carried = arm.faces.filter { it.surface is BSplineSurface }.mapNotNull { made ->
                body.faceCalled(made.name)?.takeIf { it.surface is BSplineSurface && it.surface != made.surface && it in walls }
                    ?.let { it to listOf(Face(made.surface, it.forward, it.loops, it.name, it.origins)) }
            }.toMap()
            return if (carried.isEmpty()) body else carriedBody(body, carried, emptyList())
        }

        private fun localChanged(made: Body): Set<Face> {
            val fresh = made.facesSince(body)
            val local = LinkedHashSet<Face>(fresh)
            val queue = ArrayDeque<Face>(fresh)
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                for (neighbour in made.facesBeside(current)) {
                    val joins = neighbour.surface == current.surface &&
                        (current.isNew() || neighbour.isNew() || neighbour.name == current.name)
                    if (joins && local.add(neighbour)) queue.addLast(neighbour)
                }
            }
            return local
        }

        private fun simplifyLocal(made: Body): Pair<Body, List<Face>> {
            val local = localChanged(made)
            val across = { a: Face, b: Face -> a.isNew() || b.isNew() || a.name == b.name }
            val simplified = Simplifier(worked, across = across, bySurface = true).run(local.toList())
            val unchanged = simplified.filterTo(LinkedHashSet()) { it in local }
            val removed = local.filter { it !in unchanged }
            val added = simplified.filter { it !in unchanged }
            val joined = if (removed.isEmpty() && added.isEmpty()) {
                made
            } else {
                carriedBody(made, removed.associateWith { emptyList() }, added)
            }
            return joined to simplified
        }

        private fun claimUnique(joined: Body, simplifiedSet: Set<Face>, taken: MutableSet<FaceName>, name: FaceName): FaceName =
            generateSequence(1) { it + 1 }
                .map { if (it == 1) name else FaceName("${name.value}#$it") }
                .first { cand -> cand !in taken && joined.facesCalled(cand).all { it in simplifiedSet } && taken.add(cand) }

        private fun assignNames(joined: Body, simplified: List<Face>, landing: Double): Map<Face, FaceName> {
            val simplifiedSet = simplified.toSet()
            val names = LinkedHashMap<Face, FaceName>()
            val sources = LinkedHashMap<Face, FaceName>()
            val taken = LinkedHashSet<FaceName>()
            fun call(of: Face, name: FaceName) {
                sources[of] = name
                names[of] = claimUnique(joined, simplifiedSet, taken, name)
            }
            val (known, novel) = simplified.partition { it.isBodys() }
            known.sortedBy { it.isNew() }.forEach { call(it, (it.origins + it.name).first { name -> body.faceCalled(name) != null }) }
            val (blends, others) = novel.partition { it.name.value.startsWith(RIM) || it.name.value.startsWith(COVE) }
            others.forEach { of -> call(of, if (of.lies(normal, landing, ::height)) face.name else balls.firstOrNull()?.name ?: hub.name) }
            blends.sortedByDescending { it.name.value.startsWith(RIM) }.forEach { of ->
                val met = joined.facesBeside(of).mapNotNull { sources[it] ?: it.name.takeIf { _ -> it !in simplifiedSet } }.toSet()
                val was = rounds.filter { it.sides.first.any(met::contains) && it.sides.second.any(met::contains) }.map { it.face }
                call(of, was.firstOrNull { it !in taken } ?: was.firstOrNull() ?: cove.face)
            }
            return names
        }

        /** [made] with each face under the name it had: the walls joined with what they ran on by, each fillet by what it rounds. */
        private fun named(made: Body, landing: Double): Body {
            val (joined, simplified) = simplifyLocal(made)
            val names = assignNames(joined, simplified, landing)
            val renamed = simplified.mapNotNull { of ->
                val target = names.getValue(of)
                val origins = of.origins.filterNot { it.value.startsWith(ARM) }.toSet() + target
                if (of.name == target && of.origins == origins) {
                    null
                } else {
                    of to listOf(Face(of.surface, of.forward, of.loops, target, origins))
                }
            }.toMap()
            return if (renamed.isEmpty()) joined else carriedBody(joined, renamed, emptyList())
        }

        private fun Face.isNew(): Boolean = body.faceCalled(name) == null

        private fun Face.isBodys(): Boolean = (origins + name).any { body.faceCalled(it) != null }

        /** Whether [made] is sound, has lost no face but those of the fillets, and holds each face away from the arm as it was. */
        private fun sound(made: Body): Boolean {
            val fillets = (replaced + coves).flatMapTo(LinkedHashSet()) { it.chain + it.face }
            val reshaped = fillets + (walls + hub + face).map { it.name } + ends.map { it.face }
            val whole = body.facesSince(made).filter { it.name !in fillets }.all { was ->
                val now = made.faceCalled(was.name)
                now != null && (was.name in reshaped || now.loops === was.loops || abs(now.area() - was.area()) <= worked.linear * size)
            }
            return whole && BodyCheck.newFindings(made, listOf(body), worked).isEmpty()
        }
    }

    private companion object {
        const val ARM = "arm~"
        const val BOX = "${ARM}box"
        const val ROD = "${ARM}hub"
        const val BALL = "${ARM}ball"
        const val RIM = "${ARM}rim"
        const val COVE = "${ARM}cove"
    }
}

private fun Face.answersTo(called: FaceName): Boolean = called == name || called in origins
