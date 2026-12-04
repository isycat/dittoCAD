package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.coincident
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.runsAlong
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import dittocad.kernel.topology.rayCrossings
import dittocad.numbers.Message
import kotlin.math.abs

/**
 * A flat face moved by the slab it sweeps: added to the body where the face goes out, cut from it where it goes in. The
 * slab's sides run on along the walls beside the face as they lie: straight up from the face where a wall runs on along
 * the move, as the walls of a block do and the bore of a hole through it, and leaning or curving with the wall where it
 * does not, as a spoke's sides meeting at its tip. Those walls only grow or shorten, and whatever else of the body the
 * slab meets is met as it stands. So a wall pushed in past a hole opens the hole into a notch, where the faces met anew
 * one at a time would have to cross, and a spoke's side moved past the centre its spokes meet at comes through it.
 */
internal object Slabs {
    /**
     * [body] with [face] moved [distance] along its outward normal, the face under its own name, in pieces where what
     * it met parts it; null where the face is not flat, a wall it is taken into ends short of where the face is taken
     * along it, the slab cannot be laid on its walls, or no whole solid is left. Refused where the walls close over all
     * of the face before it gets there ([closedOver]).
     */
    fun moved(body: Body, face: FaceName, distance: Double, tolerance: Tolerance): Body? {
        val moved = body.facesCalled(face).singleOrNull()?.takeIf { it.surface is Plane } ?: return null
        val sweep = Sweep(body, moved, distance, tolerance.over(body))
        val prism = Prisms.of(moved, distance, SLAB, tolerance).orNull()?.takeUnless { pieced(body, moved, sweep.tolerance) }
        val laidSlab = prism?.let { whole -> laid(sweep, whole)?.let { it to listOf(whole) } ?: byLoops(sweep, moved, distance, tolerance) }
        val closed = laidSlab != null && sweep.out && laidSlab.first.facesAnswering(endOf(true)).isEmpty()
        return laidSlab?.takeUnless { closed }?.let { (slab, prisms) ->
            joined(sweep, face, slab, prisms, sweep.beside)
                ?: pastWallEnds(sweep, face, slab)
        }
            ?: notLaid(sweep, moved, distance, closed, laidSlab == null)
    }

    /**
     * [face] pulled out past where a wall beside it ends, as a step's floor raised past the top the step was cut from:
     * the slab laid on the walls added, the face going on over the wall's end. What the slab rises above a wall's end
     * by is a side of its own, facing out where the wall faced in, named after the face as a face swept straight out
     * names its sides ([straightOut]). Null going in, or where no whole solid is left.
     */
    private fun pastWallEnds(sweep: Sweep, face: FaceName, slab: Body): Body? {
        if (!sweep.out) return null
        val made = Booleans.union(sweep.body, slab, sweep.tolerance).orNull() ?: return null
        val sides = Body(made.faces.map { it.asItsWall().asOutOf(face) }, null)
        return named(sides, face, endOf(true), true)?.takeIf { BodyCheck.soundSince(it, listOf(sweep.body), sweep.tolerance) }
    }

    /** [this] named after [face] where it is a side of the slab alone: as [straightOut] names the sides of a face swept out. */
    private fun Face.asOutOf(face: FaceName): Face {
        if (!name.value.startsWith(SLAB) || name in ENDS) return this
        val side = FaceName("${face.value}$OUT${name.value.removePrefix(SLAB)}")
        return Face(surface, forward, loops, side, origins + side)
    }

    /**
     * [moved] where no slab laid on its walls was joined: swept [straightOut] where pulled out and the walls end before
     * it gets there ([wallsEnd]), the slab laid [closed] over or not laid at all ([unlaid]); else refused where [closed].
     */
    private fun notLaid(sweep: Sweep, moved: Face, distance: Double, closed: Boolean, unlaid: Boolean): Body? {
        val ends = sweep.out && (closed || unlaid) && wallsEnd(sweep, moved)
        return (if (ends) straightOut(sweep, moved, distance) else null) ?: if (closed) closedOver(moved, distance) else null
    }

    /**
     * Whether every wall beside [moved]'s outer loop that leans off the pull is a closed surface, a sphere or a torus, as
     * a ball cut flat across: one that cannot be laid on along the pull ends before the face gets there, closing over it
     * or past it altogether, and none of it runs on to the face.
     */
    private fun wallsEnd(sweep: Sweep, moved: Face): Boolean {
        val outer = moved.loops.maxBy { loop -> loop.coedges.map { it.edge.bounds }.reduce(Aabb::union).size.length }
        val edges = outer.coedges.mapTo(HashSet()) { it.edge }
        val leaning = sweep.beside.filter { (edge, wall) ->
            edge in edges && !wall.surface.runsAlong(sweep.far, sweep.tolerance, edge.midpoint)
        }
        return leaning.isNotEmpty() && leaning.all { (_, wall) -> wall.surface is Sphere || wall.surface is Torus }
    }

    /**
     * [moved] pulled out [distance] where the walls beside it cannot run on along the pull, as a sphere closing over a
     * flat cut across it, or past its top altogether: the face swept straight out, the prism it sweeps added, as an
     * extrude of the face adds it, its sides named after the face. Null where that leaves no whole solid.
     */
    private fun straightOut(sweep: Sweep, moved: Face, distance: Double): Body? {
        val name = "${moved.name.value}$OUT"
        val prism = Prisms.of(moved, distance, name, sweep.tolerance).orNull() ?: return null
        return Booleans.union(sweep.body, prism, sweep.tolerance).orNull()
            ?.let { named(it, moved.name, FaceName("$name.top"), true) }
            ?.takeIf { BodyCheck.soundSince(it, listOf(sweep.body), sweep.tolerance) }
    }

    /**
     * Refuses [face] moved out [distance], where the walls beside it, leaning in over it, as a plate's drafted slots and
     * bore widening on up, have closed over all of it before it gets there: the slab it sweeps has no end left.
     */
    private fun closedOver(face: Face, distance: Double): Nothing = fail(
        FailureKind.INVALID_INPUT,
        Message.say(
            "moved out {}, the walls beside the face lean in and close over all of it before it gets there: none of the face is left",
            Message.Size.Length(distance),
        ),
        faces = listOf(face.name),
        fix = Message.say("move it out less far"),
    )

    /**
     * [body] with flat [face] pushed in [distance] past where walls beside it end, as no other way of moving it builds
     * ([pastHoles], [pastWalls]); null where it goes out, or neither builds it. A face with a fillet or a chamfer beside
     * it, as a countersink, is not: those go with the face and keep their size, and are no walls to end.
     */
    fun pushedPast(body: Body, face: FaceName, distance: Double, tolerance: Tolerance): Body? {
        val moved = body.facesCalled(face).singleOrNull()?.takeIf { it.surface is Plane && distance < 0.0 } ?: return null
        val sweep = Sweep(body, moved, distance, tolerance.over(body))
        val carried = Rounds.withSwept(body, sweep.tolerance).any { face in it.sides.first || face in it.sides.second } ||
            sweep.beside.any { (_, wall) -> ChamferMoves.chamferOf(body, wall.name, sweep.tolerance) != null }
        return if (carried) null else pastHoles(sweep, moved, distance, tolerance) ?: pastWalls(sweep, moved, distance)
    }

    /**
     * [moved], a flat face the whole body lies behind, nothing else of it in the face's plane, as a plate's top, pushed
     * in past where its walls end, outer ones too, as the top of a table pushed down past its rim to where its legs
     * stand: everything of the body between where the face lay and where it is pushed to is cut away, every wall left
     * ending where the face now meets it, as the body cut there would be. Null where some of the body stands out in
     * front of the face's plane, or no solid is left.
     */
    private fun pastWalls(sweep: Sweep, moved: Face, distance: Double): Body? {
        val normal = moved.normalAt(moved.edges.first().midpoint)
        val at = moved.edges.first().midpoint
        val bounds = sweep.body.bounds
        val corners = listOf(bounds.minX, bounds.maxX).flatMap { x ->
            listOf(bounds.minY, bounds.maxY).flatMap { y -> listOf(bounds.minZ, bounds.maxZ).map { z -> Vec3(x, y, z) } }
        }
        if (corners.any { ((it - at) dot normal) > sweep.tolerance.linear }) return null
        // Only the face itself lies in its plane: another piece there, as of a face a hole splits, is not pushed with it.
        val own = moved.edges.flatMapTo(HashSet()) { listOf(it.startVertex, it.endVertex) }
        if (sweep.body.vertices.any { it !in own && ((it.position - at) dot normal) > -sweep.tolerance.linear }) return null
        val deep = corners.maxOf { (at - it) dot normal }
        if (-distance >= deep - sweep.tolerance.linear) {
            fail(
                FailureKind.INVALID_INPUT,
                Message.say(
                    "pushed in {}, the face goes right through the solid, which is {} deep there: nothing of it is left",
                    Message.Size.Length(-distance),
                    Message.Size.Length(deep),
                ),
                faces = listOf(moved.name),
                fix = Message.say("push it in less than {}", Message.Size.Length(deep)),
            )
        }
        val middle = (bounds.min + bounds.max) / 2.0
        val across = bounds.size.length * 2.0 + abs(distance)
        val frame = Frame.fromZ(middle - normal * ((middle - at) dot normal) + normal * distance, normal)
        val slab = Solids.extrude(
            Profile.rectangle(across, across, Vec2(-across / 2.0, -across / 2.0)),
            frame,
            -distance,
            SLAB,
            sweep.tolerance,
        )
        return slab.orNull()?.let { Booleans.subtract(sweep.body, it, sweep.tolerance).orNull() }
            ?.let { named(it, moved.name, endOf(false), false) }
            ?.takeIf { it.faces.isNotEmpty() && BodyCheck.soundSince(it, listOf(sweep.body), sweep.tolerance) }
    }

    /**
     * [body] with [slab] added where the [sweep] goes out and cut where it goes in, the end of the slab named [face]; null
     * where a wall [beside] the face the sweep is taken into ends short of the slab's end, or no whole solid is left.
     */
    private fun joined(sweep: Sweep, face: FaceName, slab: Body, prisms: List<Body>, beside: List<Pair<Edge, Face>>): Body? {
        val walls = wallsOf(sweep, prisms, slab, beside) ?: return null
        val made = if (sweep.out) {
            Booleans.union(
                sweep.body,
                slab,
                sweep.tolerance,
            )
        } else {
            Booleans.subtract(sweep.body, slab, sweep.tolerance)
        }
        return made.orNull()?.let { named(it, face, endOf(sweep.out), sweep.out) }
            ?.takeIf { walled(it, face, walls) && BodyCheck.soundSince(it, listOf(sweep.body), sweep.tolerance) }
    }

    /**
     * [moved] pushed in past where the walls of its holes end, as a plate's top pushed below the floor of a counterbore
     * in it: all that its outer loop's slab, laid on the walls beside that loop, holds is cut, the holes' walls left to
     * end where the face now meets them and those it has passed taken away with what they bounded, as the plate cut
     * there would be. Null where the face has no holes or that slab cannot be laid or cut.
     */
    private fun pastHoles(sweep: Sweep, moved: Face, distance: Double, tolerance: Tolerance): Body? {
        if (moved.loops.size < 2) return null
        val outer = moved.loops.maxBy { loop -> loop.coedges.map { it.edge.bounds }.reduce(Aabb::union).size.length }
        val edges = outer.coedges.mapTo(HashSet()) { it.edge }
        val beside = sweep.beside.filter { it.first in edges }
        val prism = Prisms.of(Face(moved.surface, moved.forward, listOf(outer), moved.name), distance, SLAB, tolerance).orNull()
        return prism?.let { laid(sweep, it, beside) }?.let { slab -> joined(sweep, moved.name, slab, listOf(prism), beside) }
    }

    /** [moved], a flat face of [body], swept [distance] along its outward normal: out of the body or into it. */
    private class Sweep(val body: Body, moved: Face, distance: Double, val tolerance: Tolerance) {
        val out = distance > 0.0
        private val normal = moved.normalAt(moved.edges.first().midpoint)
        val shift = normal * distance

        /** The move's way as long as the body is wide: a wall runs on along it or not however short the move. */
        val far = normal * body.bounds.size.length

        /** Each edge of the face with the face beside it there. */
        val beside: List<Pair<Edge, Face>> = facesOfEdges(body).let { users ->
            moved.edges.flatMap { edge -> users.getValue(edge).filter { it !== moved }.map { edge to it } }
        }

        /** The side of [prism] that rises from [edge]: the one face holding the point halfway up from the edge's middle. */
        fun sideOf(prism: Body, edge: Edge): Face? = (edge.midpoint + shift * HALF).let { up ->
            prism.faces.singleOrNull { side ->
                side.name !in ENDS && abs(side.surface.signedDistance(up)) <= tolerance.linear &&
                    side.locate(up, tolerance) == Containment.INSIDE
            }
        }
    }

    /**
     * Whether a piece of [moved]'s own plane, facing its way, meets it at a corner, as a cross recess's flank either side
     * of its point: the two are one face to whoever picks it and go together ([carriedWith]), never one by its slab.
     */
    private fun pieced(body: Body, moved: Face, tolerance: Tolerance): Boolean {
        val outward = moved.normalAt(moved.edges.first().midpoint)
        val corners = moved.edges.flatMap { listOf(it.startVertex, it.endVertex) }.toSet()
        return body.faces.any { piece ->
            piece !== moved && piece.edges.any { it.startVertex in corners || it.endVertex in corners } &&
                coincident(piece, moved, tolerance) && (piece.normalAt(piece.edges.first().midpoint) dot outward) > 0.0
        }
    }

    /**
     * The slab of [moved], a face of several loops, laid one loop at a time: each loop's prism laid on the walls beside
     * that loop alone, and those of its holes taken from its outer loop's. A hole's walls that lean out across the
     * outer wall's, as a slot's drafted ends past a rim, then open the slab's side there instead of crossing it, which
     * no one laying of the whole can. With the prisms the sides were found on; null where a loop's cannot be laid.
     */
    private fun byLoops(sweep: Sweep, moved: Face, distance: Double, tolerance: Tolerance): Pair<Body, List<Body>>? {
        val outer = moved.loops.maxBy { loop -> loop.coedges.map { it.edge.bounds }.reduce(Aabb::union).size.length }
        val loops = (listOf(outer) + moved.loops.filter { it !== outer }).takeIf { it.size > 1 }.orEmpty()
        val prisms = loops.mapIndexedNotNull { index, loop ->
            // A hole's loop runs the other way round the face: alone it bounds the hole's region the right way round.
            val alone = Face(moved.surface, moved.forward, listOf(if (index == 0) loop else loop.reversed()), moved.name)
            Prisms.of(alone, distance, if (index == 0) SLAB else "$SLAB$index", tolerance).orNull()
        }
        val laid = loops.zip(prisms).mapNotNull { (loop, prism) ->
            val edges = loop.coedges.mapTo(HashSet()) { it.edge }
            laid(sweep, prism, sweep.beside.filter { it.first in edges })
        }
        if (loops.isEmpty() || laid.size != loops.size) return null
        val slab = laid.drop(1).fold<Body, Body?>(laid.first()) { made, hole ->
            made?.let { Booleans.subtract(it, hole, tolerance).orNull() }
        }
        return slab?.let { it to prisms }
    }

    /**
     * [prism], what the [sweep] makes with straight sides, with each side laid on the wall beside the edge it rises from
     * where that wall does not run on along the move, the walls [beside] its edges: the prism itself where all of them
     * do; null where a side is not found or cannot be laid so. A side holds the slab on the wall's side of the wall's
     * surface where it faces as the wall does, and on its other side where it faces against it, as at the end of a hole
     * the face is moved across.
     */
    private fun laid(sweep: Sweep, prism: Body, beside: List<Pair<Edge, Face>> = sweep.beside): Body? {
        val leaning = beside.filterNot { (edge, wall) -> wall.surface.runsAlong(sweep.far, sweep.tolerance, edge.midpoint) }
        val onto = leaning.mapNotNull { (edge, wall) ->
            sweep.sideOf(prism, edge)?.let { side ->
                val held = (wall.normalAtMiddleOf(edge) dot side.normalAtMiddleOf(edge)) > 0.0
                side.name to (wall.surface to (wall.forward == held))
            }
        }
        return when {
            leaning.isEmpty() -> prism
            onto.size != leaning.size || onto.map { it.first }.toSet().size != onto.size -> null
            else -> outcomeOf { Resurfacing(prism, OntoWalls(onto.toMap(), sweep.tolerance), sweep.tolerance).result() }.orNull()
                ?.takeIf { BodyCheck.findings(it, sweep.tolerance).isEmpty() }
        }
    }

    /**
     * The walls [beside] the face that the [sweep] takes it into and that still bound it after, each reaching as far as
     * the [slab]'s far end runs along the side over that wall, found as it rose from one of the [prisms]; null where one
     * does not, unless the side runs on past the wall's end only where the slab changes nothing ([passedClear]): that
     * wall the face has passed, as a tick mark's flank pushed in past the land into the next mark, and it is no longer
     * asked to bound it, so long as the face at its far end still lies partly in the body. A wall the face moves away
     * from is made longer by the slab, and is not asked how far it goes.
     */
    private fun wallsOf(sweep: Sweep, prisms: List<Body>, slab: Body, beside: List<Pair<Edge, Face>>): Set<FaceName>? {
        val ends = slab.facesAnswering(endOf(sweep.out)).ifEmpty { return null }
        val end = ends.flatMapTo(HashSet()) { it.edges }
        // A face carried clear of the body, through it or off it, leaves no wall it has passed: it is past them all.
        val within by lazy { ends.any { face -> face.interior.any { sweep.body.locate(it, sweep.tolerance) == Containment.INSIDE } } }
        val taken = beside.filter { (edge, wall) -> into(wall, edge, sweep.shift) }
        // Each wall still bounding the face, or passed (false), or neither (null): then the slab is not made.
        val bounding = taken.map { (edge, wall) ->
            val rising = prisms.firstNotNullOfOrNull { prism -> sweep.sideOf(prism, edge) }
            val side = rising?.let { named -> slab.facesCalled(named.name).singleOrNull() }
            val far = side?.edges?.filter { it in end }
            wall to when {
                side == null || far == null -> null
                reaches(wall, far, sweep.tolerance) -> true
                within && passedClear(sweep, slab, wall, side, far) -> false
                else -> null
            }
        }
        if (bounding.any { it.second == null }) return null
        return bounding.filter { it.second == true }.mapTo(HashSet()) { it.first.name }
    }

    /**
     * Whether [side], the slab's side laid on [wall]'s surface, lies past the wall's end only where the body is as the
     * slab, cutting the face in, makes it already: outside it, in a hollow the body closes over ahead of the move, as the
     * next mark's groove, or clear of the body's box. There the wall's surface run on bounds nothing the move changes,
     * so the slab may stop on it. The wall keeps some of itself past the slab: one the slab takes whole, as a chamfer
     * round the face, closes, and is not passed; nor is one past whose end the body falls away open ahead, as a strip
     * the face eats to the rim it runs round, where the face would run off the body.
     */
    private fun passedClear(sweep: Sweep, slab: Body, wall: Face, side: Face, far: List<Edge>): Boolean {
        if (sweep.out) return false
        val samples = side.interior + far.flatMap { edge ->
            (1 until SAMPLES).map { step -> edge.curve.point(edge.start + (edge.end - edge.start) * step / SAMPLES) }
        }
        val past = samples.filter { wall.locate(it, sweep.tolerance) == Containment.OUTSIDE }
        if (past.isEmpty() || past.any { point -> sweep.body.locate(point, sweep.tolerance) == Containment.INSIDE }) return false
        // Ahead of each point, the body closes over the hollow, or the point lies clear of its box; a ray that grazes a
        // face proves nothing either way, so long as some ray proves it.
        val ahead = past.map { point ->
            if (!sweep.body.box.contains(point, sweep.tolerance.linear)) {
                true
            } else {
                sweep.body.rayCrossings(
                    point,
                    sweep.shift * (1.0 / sweep.shift.length),
                    sweep.tolerance,
                )?.let { it > 0 }
            }
        }
        return ahead.none { it == false } && ahead.any { it == true } &&
            wall.interior.any { point -> slab.locate(point, sweep.tolerance) == Containment.OUTSIDE }
    }

    /** Whether [shift] carries [edge] into [wall], which lies to the left of its own use of the edge seen from outside. */
    private fun into(wall: Face, edge: Edge, shift: Vec3): Boolean {
        val use = wall.loops.flatMap { it.coedges }.first { it.edge === edge }
        val middle = (edge.start + edge.end) / 2
        val forth = edge.curve.derivative(middle) * (if (use.forward) 1.0 else -1.0)
        return ((wall.normalAtMiddleOf(edge) cross forth) dot shift) > 0.0
    }

    /**
     * Whether [wall] goes on to the slab's far [edges] on it, all along them: an opening in a flat wall no end of it.
     * No slab is cut or added to find that the face has come to the end of a wall, which no longer bounds it there.
     */
    private fun reaches(wall: Face, edges: List<Edge>, tolerance: Tolerance): Boolean {
        val outer = wall.loops.maxBy { loop -> loop.coedges.map { it.edge.bounds }.reduce(Aabb::union).size.length }
        val whole = if (wall.surface is Plane) Face(wall.surface, wall.forward, listOf(outer), wall.name) else wall
        return edges.isNotEmpty() && edges.all { edge ->
            (1 until SAMPLES).all { step ->
                whole.locate(edge.curve.point(edge.start + (edge.end - edge.start) * step / SAMPLES), tolerance) == Containment.INSIDE
            }
        }
    }

    /** The slab's end away from the face: its top where the face goes [out], its bottom where it goes in. */
    private fun endOf(out: Boolean) = FaceName("$SLAB.${if (out) "top" else "bottom"}")

    /**
     * [made] with the pieces of the slab's [end] under the name [face], each its own where there are several; null
     * where a side of the slab is left as a face of its own, which lies along no wall the face had, or none of the end
     * is left though the face went [out]. A face pushed in right through its body leaves none: the hole it floored is open.
     */
    private fun named(made: Body, face: FaceName, end: FaceName, out: Boolean): Body? {
        val (pieces, others) = made.faces.partition { end in it.origins }
        val rest = others.map { it.asItsWall() }
        if ((pieces.isEmpty() && out) || rest.any { it.name.value.startsWith(SLAB) }) return null
        val nameOf = { index: Int -> if (pieces.size == 1) face else FaceName("${face.value}#$index") }
        val named = pieces.mapIndexed { index, piece -> piece.named(nameOf(index), face) }
        return Body(rest + named, null)
    }

    /** Whether every one of [walls] still stands beside a piece of [face] in [made]: one the face has passed the end of bounds it no more. */
    private fun walled(made: Body, face: FaceName, walls: Set<FaceName>): Boolean {
        val users = facesOfEdges(made)
        val beside = made.facesAnswering(face).flatMap { piece -> piece.edges.flatMap(users::getValue) }
            .flatMapTo(HashSet()) { it.origins }
        return beside.containsAll(walls)
    }

    /**
     * [this] under the name of the wall of the body it is, where a side of the slab ran on from that wall and the two
     * were made one face under the slab's name, as they are whenever that name comes first of the two: whether a
     * pocket's floor pushed through its plate opened the pocket or was refused went by what the pocket was called.
     */
    private fun Face.asItsWall(): Face {
        val (slabs, walls) = origins.partition { it.value.startsWith(SLAB) }
        val wall = walls.minOrNull()?.takeIf { name in slabs }
        return if (wall == null) this else Face(surface, forward, loops, wall, walls.toSet())
    }

    /** [this] under [name], answering to [whole] and to the faces of the body it became one with, as a top the face came flush with. */
    private fun Face.named(name: FaceName, whole: FaceName) =
        Face(surface, forward, loops, name, origins.filterTo(HashSet()) { !it.value.startsWith(SLAB) } + name + whole)

    /** How many stretches an edge is looked at in for whether its wall reaches as far as it is carried. */
    private const val SAMPLES = 8

    private const val HALF = 0.5

    /** What the slab's own faces are named after. */
    private const val SLAB = "slab~"

    /** What a face swept straight out names the sides it adds after, following the face's own name ([straightOut]). */
    private const val OUT = "~out"

    /** The slab's two ends, neither of them a side. */
    private val ENDS = setOf(endOf(true), endOf(false))
}
