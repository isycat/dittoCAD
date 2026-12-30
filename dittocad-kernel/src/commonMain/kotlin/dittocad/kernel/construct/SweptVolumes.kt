package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.coincident
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.boundedArea
import dittocad.kernel.check.inwardShell
import dittocad.kernel.check.shellsSweptBy
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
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
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.box
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.edgesWhere
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import dittocad.kernel.topology.reachable
import dittocad.numbers.Message
import kotlin.math.abs
import kotlin.math.sign

/**
 * A flat face moved along its normal by the volume it sweeps: the region between where the face lay and where it goes,
 * its sides on the surfaces of the walls beside the face, run on as they lie. Added to the body where the face goes out,
 * taken from it where it goes in, by one Boolean, which meets whatever else of the body the volume reaches as it stands.
 *
 * The face's outer loop bounds the volume, its sides laid on the walls round it. A bore under a face pushed in is part
 * of the volume: what the face sweeps over it is air down to where the bore ends and material past that, and the face
 * takes both. A pin or boss on a face pulled out is left out of it as far as its side goes, so a bore through it stays,
 * and filled past its top, unless that top is a flat step facing as the face does: a step the face goes past, a boss's
 * top or a counterbore's floor, stands as it was. A hole whose walls lie against the way the face goes, as a bore under
 * a face pulled out or a pin on a face pushed in, is left out of it, laid on its own walls, so those walls run on with
 * the face.
 */
internal object SweptVolumes {
    // A wall that may pass a closed pocket needs the slab cut against the pocket's own faces.
    fun acrossPocket(body: Body, face: Face, distance: Double, tolerance: Tolerance): Body? {
        val plane = (face.surface as? Plane)?.takeUnless { face.loops.singleOrNull()?.coedges.isNullOrEmpty() } ?: return null
        if (!distance.isFinite() || distance >= -tolerance.linear || body.shelledHeld.value.count <= 1) return null
        val normal = face.normalAt(plane.frame.origin)
        val by = normal * distance
        val end = Aabb(face.box.min + by, face.box.max + by)
        val near = body.shellsSweptBy(face, end, tolerance)
        val straight = near.isNotEmpty() && body.facesBeside(face).all { wall ->
            val side = wall.surface as? Plane
            side != null && abs(side.frame.z dot normal) <= tolerance.angular
        }
        return when {
            !straight || near.none { body.inwardShell(it, tolerance) } -> null
            near.size + 1 == body.shelledHeld.value.count -> movedOrNull(body, face.name, distance, tolerance)
            else -> cutShells(body, face, near, distance, tolerance)
        }
    }

    private fun cutShells(body: Body, face: Face, near: List<Face>, distance: Double, tolerance: Tolerance): Body? {
        val affected = (near + face).flatMap { seed -> reachable(seed) { it.edges.flatMap(body.facesOf::getValue) } }
        val local = Body(affected.sortedWith(body.inBodyOrder))
        val moved = movedOrNull(local, face.name, distance, tolerance) ?: return null
        val removed = affected.filterNot(moved::holds)
        val made = moved.faces.filterNot(local::holds).groupByTo(linkedMapOf()) { it.name }
        val replaced = removed.associateWith { made.remove(it.name).orEmpty() }
        return carriedBody(body, replaced, made.values.flatten())
    }

    /**
     * [given] with its flat face [face] moved [distance] along its outward normal by the volume it sweeps, its pieces
     * under the face's name. Refused, saying where, where the volume's sides cross before the face gets there.
     */
    fun moved(given: Body, face: FaceName, distance: Double, tolerance: Tolerance): Body {
        val flat = given.facesCalled(face).singleOrNull()?.takeIf { it.surface is Plane } ?: notOneFace(face, FailureKind.INVALID_INPUT)
        val worked = tolerance.over(given)
        val body = Hairs.shutBeside(given, flat, worked)
        val moved = checkNotNull(body.faceCalled(face))
        // A chamfer on the face goes with it at its width: taken off, the face swept, cut again; else laid on as a wall.
        val chamfered = body.facesBeside(moved).any { beside ->
            ChamferMoves.isolatedOf(body, beside.name, worked)?.let { face in it.first || face in it.second } == true
        }
        if (chamfered) ChamferedSlabs.moved(body, face, distance, tolerance)?.let { return it }
        val sweep = Sweep(body, moved, distance, worked, pieced(body, moved, worked))
        // A face that is the body's whole front, pushed in past other corners of the body, takes the layer it passes.
        val layer = sweep.layer?.takeIf { sweep.pastCorners() }
        if (layer != null && sweep.throughFront()) rightThrough(face, distance)
        when (val cut = layer?.let { outcomeOf { joined(sweep, it, worked) } }) {
            is Outcome.Done -> return cut.value
            // What leaves no solid cut so leaves none laid on the walls either.
            is Outcome.Failed -> if (cut.failure.kind == FailureKind.INVALID_INPUT) throw FailureException(cut.failure)
            null -> {}
        }
        val volume = sweep.volume()
        return try {
            joined(sweep, volume, worked)
        } catch (refused: FailureException) {
            // Laid on walls that end before it gets there, a face that is the body's whole front takes the layer it passes.
            val front = sweep.layer?.takeIf { it !== volume && it !== layer } ?: throw refused
            joined(sweep, front, worked)
        }
    }

    /** Refuses [face] pushed in [distance] where it goes right through the solid. */
    private fun rightThrough(face: FaceName, distance: Double): Nothing = fail(
        FailureKind.INVALID_INPUT,
        Message.say("pushed in {}, the face goes right through the solid: nothing of it is left", Message.Size.Length(-distance)),
        faces = listOf(face),
        fix = Message.say("push it in less far"),
    )

    /**
     * Refuses [face] moved [distance] where the walls beside it close over all of it, clear of the body, before it gets
     * there: none of the face is left to go on.
     */
    private fun closedOver(face: FaceName, distance: Double): Nothing = fail(
        FailureKind.INVALID_INPUT,
        Message.say(
            "moved out {}, the walls beside the face lean in and close over all of it before it gets there: none of the face is left",
            Message.Size.Length(distance),
        ),
        faces = listOf(face),
        fix = Message.say("move it less far"),
    )

    /** Refuses [face] as [kind]: it is not one flat face, alone in its plane where it meets another face. */
    private fun notOneFace(face: FaceName, kind: FailureKind): Nothing =
        fail(kind, "only one flat face is moved by the volume it sweeps, and $face is not one", faces = listOf(face))

    /** [sweep]'s body with [volume] added where it goes out and cut where it goes in, its end under the face's name. */
    private fun joined(sweep: Sweep, volume: Swept, worked: Tolerance): Body {
        val body = sweep.body
        val face = sweep.moved.name
        val distance = sweep.distance
        val made = (if (sweep.out) Booleans.union(body, volume.body, worked) else Booleans.subtract(body, volume.body, worked)).orFail()
        if (made.isEmpty) rightThrough(face, distance)
        // Closed up whole going out, the end stops a hair short of the far flank's edge: the hair it leaves there goes.
        val named = named(made, body, face, volume.end).let { if (sweep.out && volume.swallowed) unhaired(it, body, worked) else it }
        if (sweep.out && !volume.swallowed && named?.facesAnswering(face)?.isEmpty() == true) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                Message.say(
                    "moved out {}, the face goes into the body and none of it is left, which is not built yet",
                    Message.Size.Length(distance),
                ),
                faces = listOf(face),
            )
        }
        if (named == null || !BodyCheck.soundSince(named, listOf(body), worked)) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                Message.say("moved {} by the volume it sweeps, the body made is not sound", Message.Size.Length(distance)),
                faces = listOf(face),
            )
        }
        return named
    }

    /**
     * [moved], or null where the face is not one flat face or its volume is not built yet; refused where no solid is
     * left or none of the face is: no other way of moving it leaves one.
     */
    fun movedOrNull(body: Body, face: FaceName, distance: Double, tolerance: Tolerance): Body? {
        val seed = body.facesCalled(face).singleOrNull()?.takeIf { it.surface is Plane } ?: return null
        return when (val made = outcomeOf { moved(body, face, distance, tolerance) }) {
            is Outcome.Done -> made.value
            is Outcome.Failed -> {
                if (made.failure.kind == FailureKind.INVALID_INPUT) throw FailureException(made.failure)
                outcomeOf {
                    val fitted = body.coneSections(seed, distance, tolerance.over(body)) ?: throw FailureException(made.failure)
                    moved(fitted, face, distance, tolerance)
                }.orNull()
            }
        }
    }

    /**
     * Whether a piece of [moved]'s own plane, facing its way, meets it at a corner, as a cross recess's flank either side
     * of its point: the two are one face to whoever picks it and go together ([carriedWith]), never one by its volume.
     */
    private fun pieced(body: Body, moved: Face, tolerance: Tolerance): Boolean {
        val outward = moved.normalAt(moved.edges.first().midpoint)
        val corners = moved.edges.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
        return corners.flatMapTo(LinkedHashSet()) { body.facesAt[it].orEmpty() }.any { piece ->
            piece !== moved && coincident(piece, moved, tolerance) && (piece.normalAt(piece.edges.first().midpoint) dot outward) > 0.0
        }
    }

    /** [moved], a flat face of [body], swept [distance] along its outward normal: out of the body or into it. */
    private class Sweep(val body: Body, val moved: Face, val distance: Double, val tolerance: Tolerance, val pieced: Boolean) {
        val out = distance > 0.0
        private val normal = moved.normalAt(moved.edges.first().midpoint)
        private val shift = normal * distance

        /** The move's way as long as the body is wide: a wall runs on along it or not however short the move. */
        private val far = normal * body.bounds.size.length

        private val users = facesOfEdges(body)

        /** A round this short is closed up: its radius is at the tolerance with its chord twice it, met within another. */
        private val closedWithin = 3.0 * tolerance.linear

        /** The wall beside each edge of the face. */
        private val wallOf: Map<Edge, Face> = moved.edges.associateWith { edge ->
            users.getValue(edge).singleOrNull { it !== moved } ?: fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "the edge of ${moved.name} at ${edge.midpoint} has no one face beside it",
                listOf(edge.midpoint),
                faces = listOf(moved.name),
            )
        }

        /**
         * The volume: the outer loop's, laid on its walls, less each hole's whose walls lie against the way the face
         * goes, not laid where the face is [pieced]. Where none of its far end is left and the outer loop's walls end
         * ([wallsEnd]), the outer loop's goes straight out instead; where it is pushed in and is the body's whole front,
         * the [layer] of the body it passes through goes.
         */
        fun volume(): Swept {
            val outer = moved.loops.maxBy { loop -> loop.coedges.map { it.edge.bounds }.reduce(Aabb::union).size.length }
            // Pushed in, a hole whose walls lie the way the face goes is empty all along them, and filled where they end.
            val kept = moved.loops.filter { it !== outer && (out || it in standing || !it.coedges.all { use -> into(use.edge) }) }
            val walls = outer.coedges.associate { it.edge to wallOf.getValue(it.edge) }
            // A piece of its own plane meeting it at a corner is one face with it to whoever picks it.
            if (pieced) notOneFace(moved.name, FailureKind.UNSUPPORTED_GEOMETRY)
            val laid = outcomeOf { withHoles(laid(outer, OUTER), kept) }
            val swept = laid.orNull()?.takeIf { it.swallowed || it.body.facesAnswering(it.end).isNotEmpty() }
            return when {
                swept != null -> swept
                wallsEnd(walls) -> withHoles(straight(outer, OUTER), kept)
                front() -> checkNotNull(layer)
                laid is Outcome.Done && out -> closedOver(moved.name, distance)
                else -> laid.orFail()
            }
        }

        /**
         * The holes in the face that run round a step it goes past, a counterbore's floor it is pushed below or a boss's
         * top it is pulled above: the step stands as it was, its walls run on to the face.
         */
        private val standing: Set<Loop> by lazy {
            val plane = moved.surface as Plane
            val to = plane.copy(frame = plane.frame.copy(origin = plane.frame.origin + shift))
            StepsPassed.of(listOf(moved), users, { if (it === moved) to else it.surface }, { it !== moved }, tolerance)
                .filter { it.stands }.mapTo(LinkedHashSet()) { it.rim }
        }

        /** [volume] less the volume each of [holes] sweeps, laid on its own walls. */
        private fun withHoles(volume: Swept, holes: List<Loop>): Swept = holes.foldIndexed(volume) { index, made, hole ->
            val by = if (hole !in standing && hole.coedges.all { into(it.edge) }) reach(hole) else distance
            if (by == 0.0) return@foldIndexed made
            made.copy(body = Booleans.subtract(made.body, laid(hole.reversed(), "$HOLE$index", by).body, tolerance).orFail())
        }

        /**
         * How far along the move the walls of [hole], lying the way the face goes, as a pin's or a boss's side, run on
         * from the face: the move's own length where they go past it. Past their end the face's volume fills the hole.
         */
        private fun reach(hole: Loop): Double {
            val normal = moved.normalAt(hole.coedges.first().edge.midpoint)
            val from = hole.coedges.first().edge.midpoint
            val ends = hole.coedges.map { use ->
                val points = wallOf.getValue(use.edge).edges.flatMap { listOf(it.startVertex.position, it.midpoint) }
                points.maxOf { abs((it - from) dot normal) }
            }
            return sign(distance) * minOf(abs(distance), ends.min())
        }

        /**
         * The volume [loop] of the face sweeps [by], its sides named after [name], laid on the walls beside its edges. A
         * wall that runs smoothly into the face and is no fillet of it, as a drafted cone the face is tangent to, holds
         * no side: the edge sweeps straight along the move, a step from it. A fillet of the face goes with the face at its
         * size (KM-11), which no side laid here does: that move is refused, for the route that takes the fillet off.
         */
        private fun laid(loop: Loop, name: String, by: Double = distance): Swept {
            val smooth = loop.coedges.filter { smoothly(it.edge) }
            smooth.firstOrNull { filleted(wallOf.getValue(it.edge)) }?.let { use ->
                fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    "a fillet that runs smoothly into the face moved by the volume it sweeps is not laid on",
                    listOf(use.edge.midpoint),
                    faces = listOf(moved.name, wallOf.getValue(use.edge).name),
                )
            }
            val walls = (loop.coedges - smooth.toSet()).associate { it.edge to wallOf.getValue(it.edge) }
            return stepped(regionOf(loop), walls, by, name)
        }

        /** Whether [wall] is a fillet with the moved face on one of its sides. */
        private fun filleted(wall: Face): Boolean = Rounds.roundOf(body, wall.name, tolerance)
            ?.let { moved.name in it.sides.first || moved.name in it.sides.second } == true

        /**
         * Whether the face, pushed in, is the whole front of the body, as a plate's top or a shaft's end: all of the body
         * lies behind its plane, no other face's corner in it, and no round or chamfer beside it goes with it.
         */
        private fun front(): Boolean {
            if (out) return false
            val at = moved.edges.first().midpoint
            if (boxCorners().any { ((it - at) dot normal) > tolerance.linear }) return false
            val own = moved.edges.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
            val hasFront = body.edgesWhere { maxProjection(it, at, normal) > -tolerance.linear }.any { edge ->
                edge.hasVertexOtherThan(own) { ((it.position - at) dot normal) > -tolerance.linear }
            }
            if (hasFront) return false
            return body.facesBeside(moved).none(::filleted)
        }

        /** Whether the face, pushed in, goes past the far side of the body's box behind it. */
        fun throughFront(): Boolean {
            val at = moved.edges.first().midpoint
            return -distance >= boxCorners().maxOf { (at - it) dot normal } - tolerance.linear
        }

        private fun boxCorners(): List<Vec3> = body.bounds.let { bounds ->
            listOf(bounds.minX, bounds.maxX).flatMap { x ->
                listOf(bounds.minY, bounds.maxY).flatMap { y -> listOf(bounds.minZ, bounds.maxZ).map { z -> Vec3(x, y, z) } }
            }
        }

        /** Whether a corner of the body other than the face's own lies between where the face was and where it goes. */
        fun pastCorners(): Boolean {
            if (distance > 0.0) return false
            val at = moved.edges.first().midpoint
            val own = moved.edges.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
            return body.edgesWhere { maxProjection(it, at, normal) >= distance && minProjection(it, at, normal) <= 0.0 }.any { edge ->
                edge.hasVertexOtherThan(own) { ((it.position - at) dot normal) in distance..0.0 }
            }
        }

        /**
         * The layer of the body the face passes through pushed in, where it is the body's whole [front]: a block across
         * the body's box, less the steps in the face that stand. Null where it is not.
         */
        val layer: Swept? by lazy {
            if (!front()) return@lazy null
            val at = moved.edges.first().midpoint
            val bounds = body.bounds
            val middle = (bounds.min + bounds.max) / 2.0
            val across = bounds.size.length * 2.0 + abs(distance)
            val frame = Frame.fromZ(middle - normal * ((middle - at) dot normal) + shift, normal)
            val block = Solids.extrude(
                Profile.rectangle(across, across, Vec2(-across / 2.0, -across / 2.0)),
                frame,
                -distance,
                OUTER,
                tolerance,
            )
            withHoles(Swept(block.orFail(), FaceName("$OUTER.bottom")), moved.loops.filter { it in standing })
        }

        /** The prism [loop] of the face sweeps straight along the move, its sides named after [name]. */
        private fun straight(loop: Loop, name: String): Swept =
            Swept(Prisms.of(regionOf(loop), distance, name, tolerance).orFail(), FaceName("$name.${if (out) "top" else "bottom"}"))

        private fun regionOf(loop: Loop) = Face(moved.surface, moved.forward, listOf(loop), moved.name)

        /**
         * Whether every wall among [walls] that leans off the pull is a closed surface, a sphere or a torus, as a ball
         * cut flat across, and the face goes out: such a wall turns back on itself and ends before the face gets far, so
         * none of it runs on to the face, which goes straight out past it.
         */
        private fun wallsEnd(walls: Map<Edge, Face>): Boolean {
            val leaning = walls.filterNot { (edge, wall) -> wall.surface.runsAlong(far, tolerance, edge.midpoint) }.values
            return out && leaning.isNotEmpty() && leaning.all { it.surface is Sphere || it.surface is Torus }
        }

        /**
         * What [face] sweeps [distance] along its outward normal, its sides on the surfaces of its [walls], from one
         * change in its outline to the next: where an edge of the outline closes up before the face gets there, the
         * volume goes as far as that, the edge's corners are made one there ([EdgeCollapses]), and the end it reached
         * sweeps on from there between the walls still beside it.
         */
        private fun stepped(face: Face, walls: Map<Edge, Face>, distance: Double, name: String): Swept {
            val leg = Leg(face, walls, name)
            return when (val whole = outcomeOf { stretch(leg, distance) }) {
                is Outcome.Done -> whole.value
                is Outcome.Failed -> pastChange(leg, distance) ?: throw FailureException(whole.failure)
            }
        }

        /**
         * What [leg] sweeps [distance] where the whole stretch was refused: swept as far as an edge of its outline
         * closes up between corners that both turn outward, or two walls facing each other across a gap meet, and on from
         * there. Null where neither happens.
         */
        private fun pastChange(leg: Leg, distance: Double): Swept? {
            val (reached, stretch) = farthest(leg, 0.0, distance, null)
            return when {
                stretch == null -> null
                closedWhole(stretch) -> closedUp(stretch)
                else -> pastEnd(leg, stretch, abs(distance - reached))
            }
        }

        /** [stretch] of [leg] past the change its far end stands at, and on from there what is [left] of the move; null where it is no change stepped through. */
        private fun pastEnd(leg: Leg, stretch: Swept, left: Double): Swept? {
            val hairs = checkNotNull(stretch.body.faceCalled(stretch.end)).edges.filter(::closing)
            val closed = ClosedEnds(stretch.body, stretch.end, hairs, tolerance).result(left)
            val on = closed?.let { if (it.farther == left) it.body else changed(stretch, it) } ?: return null
            val further = left - closed.farther
            val top = checkNotNull(on.faceCalled(stretch.end))
            return when {
                further <= tolerance.linear -> Swept(on, stretch.end)
                top.boundedArea() > tolerance.linear * tolerance.linear -> onFrom(on, top, further, "${leg.name}$ON")
                else -> null
            }
        }

        /** [stretch], [closed] where edges of its end closed up, with the gaps that closed along a line shut; null where neither did so. */
        private fun changed(stretch: Swept, closed: ClosedEnds.Closed): Body? =
            OutlinePinches(closed.body, stretch.end, closedWithin).result()
                ?: closed.body.takeIf { closed.closed.isNotEmpty() && closed.closed.all { outward(stretch.body, it, stretch.end) } }

        /** [collapsed], swept as far as its [top], joined with what the top sweeps on [distance] from there. */
        private fun onFrom(collapsed: Body, top: Face, distance: Double, name: String): Swept {
            val users = facesOfEdges(collapsed)
            val beside = top.edges.associateWith { edge -> users.getValue(edge).single { it !== top } }
            val rest = stepped(top, beside, distance, name)
            return rest.copy(body = Booleans.union(collapsed, rest.body, tolerance).orFail())
        }

        /**
         * The farthest stretch [leg] sweeps between [built] and [refused], halved until the edge that closes up there is
         * shorter than the work's tolerance or the halves can be told apart no more: how far it went, and what it made.
         */
        private tailrec fun farthest(leg: Leg, built: Double, refused: Double, made: Swept?): Pair<Double, Swept?> {
            val middle = (built + refused) / 2
            if (middle == built || middle == refused || made?.let { closing(it) } == true) return built to made
            val tried = outcomeOf { stretch(leg, middle) }.orNull()
            return if (tried != null) farthest(leg, middle, refused, tried) else farthest(leg, built, middle, made)
        }

        /**
         * Whether [edge] of [volume]'s far [end] closed up between two corners that both turn outward round the end, as
         * a flat cut across a drafted block's corner: the walls either side of it close over its wall, which bounds
         * nothing past there. Where a corner turns inward, the wall it rose from may go on past it, which way is a
         * convention the stretch does not choose.
         */
        private fun outward(volume: Body, edge: Edge, end: FaceName): Boolean {
            val users = facesOfEdges(volume)
            val side = users.getValue(edge).singleOrNull { it.name != end }
            val start = volume.faces.firstOrNull { it.name.value.endsWith(".top") || it.name.value.endsWith(".bottom") }
                ?.takeIf { it.name != end }
            val base = start?.let { cap -> side?.loops?.flatMap { it.coedges }?.singleOrNull { cap in users.getValue(it.edge) }?.edge }
            val loop = base?.let { start.loops.firstOrNull { loop -> loop.coedges.any { it.edge === base } } } ?: return false
            val at = loop.coedges.indexOfFirst { it.edge === base }
            val count = loop.coedges.size
            val (before, use, after) = Triple(loop.coedges[(at + count - 1) % count], loop.coedges[at], loop.coedges[(at + 1) % count])
            val normal = start.normalAt(base.midpoint)
            val corners = listOf(turn(before, use, normal), turn(use, after, normal))
            // A round between two walls it runs smoothly into turns along itself, not at its corners.
            val along = (tangent(use, use.startParameter).normalized() cross tangent(use, use.endParameter).normalized()) dot normal
            return corners.all { it > -tolerance.angular } && (corners + along).any { it > tolerance.angular }
        }

        /** How the corner from [into] to [outOf] turns round a face whose outward normal is [normal]: outward above nothing. */
        private fun turn(into: Coedge, outOf: Coedge, normal: Vec3): Double =
            (tangent(into, into.endParameter).normalized() cross tangent(outOf, outOf.startParameter).normalized()) dot normal

        private fun tangent(use: Coedge, at: Double): Vec3 = use.edge.curve.derivative(at) * (if (use.forward) 1.0 else -1.0)

        /**
         * A side of [volume] turned over between its [start] and its [end]: its edge along the end runs the same way
         * round it as its edge along the start, where a side between two levels runs back along the one it ran out
         * along. An edge of the outline has passed through nothing there, a change the stretch does not step through.
         */
        private fun twisted(volume: Body, start: FaceName, end: FaceName): Face? {
            val users = facesOfEdges(volume)
            val (first, last) = (volume.faceCalled(start) ?: return null) to (volume.faceCalled(end) ?: return null)
            return volume.faces.firstOrNull { side ->
                val uses = side.loops.flatMap { it.coedges }
                val along = { cap: Face -> uses.singleOrNull { cap in users.getValue(it.edge) } }
                val (out, back) = along(first) to along(last)
                out != null && back != null && back.edge.startVertex !== back.edge.endVertex &&
                    (chord(out) dot chord(back)) > 0.0
            }
        }

        private fun chord(use: Coedge): Vec3 = use.endVertex.position - use.startVertex.position

        /**
         * Whether [stretch]'s far end has closed up whole: its sides met along it, so it is no wider than the tolerance.
         * Going out, as a mark's flank pulled across its groove fills it, only where it closes on the body's own surface,
         * the far flank's edge: walls closing over it clear of the body leave a knife edge, and are refused. Going in, as
         * a groove's flat floor pushed down to where its flanks meet, the walls meet sharp past it. Past there none of
         * the face is left, and what it swept is all it takes.
         */
        private fun closedWhole(stretch: Swept): Boolean {
            val top = stretch.body.faceCalled(stretch.end) ?: return false
            val along = top.edges.maxBy { it.startVertex.position.distanceTo(it.endVertex.position) }
            val onBody = !out || body.locate(along.midpoint, tolerance) == Containment.BOUNDARY
            // The steps stop where the end, any thinner, would be thinner than the tolerance: a hair over it.
            return widthOf(top) <= 2.0 * tolerance.linear && onBody
        }

        /** [stretch] with its far end, closed up whole, taken out, its sides met where it closed. */
        private fun closedUp(stretch: Swept): Swept {
            // Its edges across the sides that met close to points first, leaving the end between the two sides alone.
            val end = checkNotNull(stretch.body.faceCalled(stretch.end))
            val across = end.edges.sortedBy { it.startVertex.position.distanceTo(it.endVertex.position) }.dropLast(2)
            val lens = EdgeCollapses(stretch.body, across).result()
            // Sides already met along all of it, as near as its shortest edge, leave the end no gap to close: it is let be.
            // Going out it closes on the body's own edge, which the end's sliver lets the union meet; going in it is zipped shut.
            val shut = if (out) null else Hairs.zipped(lens, stretch.end)?.takeIf { BodyCheck.findings(it, tolerance).isEmpty() }
            val met = shut ?: Heals.deleteFaces(lens, setOf(stretch.end), tolerance).orNull() ?: stretch.body
            return Swept(met, stretch.end, swallowed = true)
        }

        private fun closing(swept: Swept): Boolean = swept.body.faceCalled(swept.end)?.edges.orEmpty()
            .any(::closing)

        private fun closing(edge: Edge): Boolean = Hairs.isHair(edge, if (edge.curve is Circle) closedWithin else tolerance.linear)

        /**
         * The prism [face] sweeps [distance] along its outward normal, its sides named after [name], each laid on the
         * surface of its wall among [walls] where that wall does not run on along the move; refused where they cross.
         */
        private fun stretch(leg: Leg, distance: Double): Swept {
            val (face, walls, name) = leg
            val prism = Prisms.of(face, distance, name, tolerance).orFail()
            val end = FaceName("$name.${if (distance > 0.0) "top" else "bottom"}")
            val way = face.normalAt(face.edges.first().midpoint) * distance
            val onto = walls.filterNot { (edge, wall) -> wall.surface.runsAlong(far, tolerance, edge.midpoint) }
                .entries.associate { (edge, wall) ->
                    val side = sideOf(prism, edge, way, end)
                    val held = (wall.normalAtMiddleOf(edge) dot side.normalAtMiddleOf(edge)) > 0.0
                    side.name to (wall.surface to (wall.forward == held))
                }
            if (onto.isEmpty()) return Swept(prism, end)
            val volume = outcomeOf { Resurfacing(prism, OntoWalls(onto, tolerance, leg.walks), tolerance).result() }.orFail()
            twisted(volume, FaceName("$name.${if (distance > 0.0) "bottom" else "top"}"), end)?.let { side ->
                fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    Message.say(
                        "moved {}, the face's outline changes before it gets there, which is not stepped through yet",
                        Message.Size.Length(distance),
                    ),
                    listOf(side.edges.first().midpoint),
                    faces = listOf(moved.name),
                )
            }
            BodyCheck.findings(volume, tolerance).firstOrNull()?.let { finding ->
                fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    Message.say("moved {}, the volume the face sweeps is not sound: ${finding.message}", Message.Size.Length(distance)),
                    listOfNotNull(finding.at),
                    faces = listOf(moved.name),
                )
            }
            return Swept(volume, end)
        }

        /** Whether [edge]'s wall runs smoothly into the face there. */
        private fun smoothly(edge: Edge): Boolean = smoothAlong(edge, moved, wallOf.getValue(edge), tolerance)

        /** The side of [prism] that rises from [edge] along [way]: the one face holding the point halfway along from the edge's middle. */
        private fun sideOf(prism: Body, edge: Edge, way: Vec3, end: FaceName): Face = (edge.midpoint + way / 2.0).let { up ->
            prism.faces.singleOrNull { side ->
                side.name != end && side.name.value.substringAfterLast('.').startsWith(SIDE) &&
                    side.locate(up, tolerance) == Containment.INSIDE && abs(side.surface.signedDistance(up)) <= tolerance.linear
            } ?: fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "no side of the volume ${moved.name} sweeps rises from its edge at ${edge.midpoint}",
                listOf(edge.midpoint),
                faces = listOf(moved.name),
            )
        }

        /** Whether the move carries [edge] into its wall: the wall lies the way the face goes. */
        private fun into(edge: Edge): Boolean {
            val wall = wallOf.getValue(edge)
            val use = wall.loops.flatMap { it.coedges }.first { it.edge === edge }
            val forth = edge.curve.derivative((edge.start + edge.end) / 2) * (if (use.forward) 1.0 else -1.0)
            return ((wall.normalAtMiddleOf(edge) cross forth) dot shift) > 0.0
        }
    }

    /**
     * [made] with the pieces of the volume's far end under [face]'s name, each its own where there are several, and every
     * other face of the volume under the name of the wall it lies on where it became one with it; a side left on its own,
     * where the face went past the end of a wall, is named after the face and the wall.
     */
    private fun named(made: Body, before: Body, face: FaceName, end: FaceName): Body {
        val changed = made.facesSince(before)
        val pieces = changed.filter { end in it.origins }
        val nameOf = { index: Int -> if (pieces.size == 1) face else FaceName("${face.value}#$index") }
        val replaced = LinkedHashMap<Face, List<Face>>()
        pieces.forEachIndexed { index, piece ->
            val name = nameOf(index)
            val origins = piece.origins.filterTo(LinkedHashSet()) { !it.isVolume() } + name + face
            replaced[piece] = listOf(Face(piece.surface, piece.forward, piece.loops, name, origins))
        }
        changed.forEach { current ->
            if (current !in replaced && current.name.isVolume()) {
                replaced[current] = listOf(current.asItsWall(face))
            }
        }
        return if (replaced.isEmpty()) made else carriedBody(made, replaced, emptyList())
    }

    /** [this] under the name of the body's face it became one with, or named after [face] where it is the volume's own. */
    private fun Face.asItsWall(face: FaceName): Face {
        if (!name.isVolume()) return this
        val walls = origins.filterNot { it.isVolume() }
        val wall = walls.minOrNull() ?: FaceName("${face.value}$PAST${name.value.removePrefix(OUTER)}")
        return Face(surface, forward, loops, wall, walls.toSet() + wall)
    }

    private fun FaceName.isVolume() = value.startsWith(VOLUME)

    /** A volume swept, its far [end]; [swallowed] where the face closed up whole going into the body, none of it left. */
    private data class Swept(val body: Body, val end: FaceName, val swallowed: Boolean = false)

    /** A [face] swept between its [walls], its volume's faces named after [name]: one leg between changes of its outline. */
    private data class Leg(val face: Face, val walls: Map<Edge, Face>, val name: String) {
        val walks = WallWalks()
    }

    /** What the sides of a prism are named after, following its own name ([Solids.side]). */
    private const val SIDE = "side"

    /** What a stretch swept on from where the one before it ended is named after, following that one's name. */
    private const val ON = "~on"

    /** What the volume's own faces are named after. */
    private const val VOLUME = "swept~"
    private const val OUTER = VOLUME
    private const val HOLE = "${VOLUME}hole"

    /** What a side the volume adds past a wall's end is named after, following the face's own name. */
    private const val PAST = "~out"
}

/** How wide [face] is across its longest edges: twice its area over the length round it. */
private fun widthOf(face: Face): Double =
    2.0 * face.boundedArea() / face.edges.sumOf { it.startVertex.position.distanceTo(it.endVertex.position) }

/**
 * [made] less the faces a sweep closed up a hair short of [before]'s edge left no wider than two tolerances, where
 * they were wider in [before], healed shut; [made] itself where there are none, null where they do not heal.
 */
private fun unhaired(made: Body, before: Body, worked: Tolerance): Body? {
    val hair = 2.0 * worked.linear
    val hairs = made.facesSince(before).filter { face ->
        widthOf(face) <= hair && before.faceCalled(face.name)?.let { widthOf(it) > hair } != false
    }
    return if (hairs.isEmpty()) made else Heals.deleteFaces(made, hairs.mapTo(LinkedHashSet()) { it.name }, worked).orNull()
}

private fun maxProjection(box: Aabb, at: Vec3, normal: Vec3): Double = (if (normal.x >= 0.0) box.maxX else box.minX) * normal.x +
    (if (normal.y >= 0.0) box.maxY else box.minY) * normal.y +
    (if (normal.z >= 0.0) box.maxZ else box.minZ) * normal.z -
    (at dot normal)

private fun minProjection(box: Aabb, at: Vec3, normal: Vec3): Double = (if (normal.x >= 0.0) box.minX else box.maxX) * normal.x +
    (if (normal.y >= 0.0) box.minY else box.maxY) * normal.y +
    (if (normal.z >= 0.0) box.minZ else box.maxZ) * normal.z -
    (at dot normal)

private fun Edge.hasVertexOtherThan(own: Set<Vertex>, predicate: (Vertex) -> Boolean): Boolean =
    (startVertex !in own && predicate(startVertex)) || (endVertex !in own && predicate(endVertex))
