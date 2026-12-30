package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.failShort
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.SectionAcross
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.branchThrough
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.curveSurfaceNearest
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.meetingThrough
import dittocad.kernel.geometry.openedAtItsTouch
import dittocad.kernel.geometry.unitSine
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import dittocad.numbers.Message
import kotlin.math.PI
import kotlin.math.abs

/**
 * What a blend along [edge] between [first] and [second] offers its ends: its contact on each face, its surface and its
 * size, whether it is [flat], a chamfer, or round, and a rolled ball's [centre] beside the edge's middle.
 */
internal class Ending(
    val edge: Edge,
    val first: Face,
    val second: Face,
    val contactOn: (Face) -> Curve,
    val surface: Surface,
    val size: Double,
    val flat: Boolean = false,
    /** Where a rolled ball's centre is beside the edge's middle, where its contacts run beside it ([RollingBall.centreBesideContacts]). */
    val centre: Vec3? = null,
    /** The blend's section all along the edge, where it keeps one. */
    val section: Section? = null,
)

internal val Rim.ending: Ending get() = Ending(edge, plane, wall, {
    if (it ===
        plane
    ) {
        planeCircle
    } else {
        wallCircle
    }
}, surface, size, section is Section.Flat, section = section.takeUnless { swallows })

internal val RollingBall.ending: Ending get() =
    Ending(edge, first, second, ::contactOn, surface, size, centre = centreBesideContacts, section = Section.Round(size))

internal val Sweep.ending: Ending get() = Ending(edge, forward, backward, ::contact, surface, section.size, section is Section.Flat)

internal val VaryingSweep.ending: Ending get() = Ending(edge, forward, backward, ::contact, surface, size)

internal val ChamferBand.ending: Ending get() =
    Ending(edge, first, second, ::contactOn, surface, distance, flat = true, section = Section.Flat(distance))

internal val VaryingRim.ending: Ending get() = Ending(edge, plane, wall, ::contactOn, surface, size)

/**
 * A blend ending at a corner where a third face meets its two: its surface runs on to the third face and ends where
 * that face's surface cuts it, and each contact where it crosses the third face; the third face's edges with the blend's
 * two faces end there. A chamfer is cut along its rulings, so its contacts end where that cut does. Where the third face
 * runs on smoothly from one of the two, as the round of a corner from a wall, the contact on that one ends on the edge
 * the two touch along, and the other where the third face crosses it past the edge's end; where the third face does
 * not cross it there, as a round wall running on from a corner's round along an edge not blended, it stops ([stoppedEnd]).
 */
internal fun Corners.cutEnd(vertex: Vertex, ending: Ending, turns: List<Turn>, faces: List<Face>): Joint = closedUp(vertex, ending)
    ?: runOnStop(vertex, ending, turns, faces)
    ?: if (faces.size > CORNER_FACES && turns.size == faces.size) {
        rimRunOut(vertex, ending, turns, faces) ?: fannedEnd(vertex, ending, turns)
    } else {
        // A contact that crosses the third face only past the far end of its edge with it runs on over that edge, as a
        // drafted boss's rim round does over a facet cut a degree lower than its top, on to the face beyond.
        when (val made = outcomeOf { thirdFaceEnd(vertex, ending, turns, faces) }) {
            is Outcome.Done -> made.value
            is Outcome.Failed -> splitChamferEnd(vertex, ending, turns, faces)
                ?: overShortEdge(vertex, ending, turns, faces)
                ?: made.failure.takeIf { it.kind == FailureKind.UNSUPPORTED_GEOMETRY }?.let { seamStop(vertex, ending, turns, faces) }
                ?: throw FailureException(made.failure)
        }
    }

/**
 * A blend whose edge ends at [vertex] where its two faces come to touch, running on into each other there without a
 * crease, as a fillet between a wall's rounded top and an upright round both tangent to the wall's side: the ball
 * touches both faces at the vertex itself, so the blend narrows to nothing there and its contacts both end on the vertex.
 * Nothing cuts it off and no face beside it changes. Null where either contact passes the vertex by.
 */
private fun Corners.closedUp(vertex: Vertex, ending: Ending): Joint? {
    val at = vertex.position
    val near = maxOf(ending.size * SMOOTH, fit.linear)
    val touch = touchingAt(ending.first, ending.second, at, ending.size, fit)
    val reached = listOf(ending.first, ending.second).all { face ->
        ending.contactOn(face).let { it.point(it.parameter(at)).distanceTo(at) <= near }
    }
    return if (!ending.flat && touch && reached) {
        Joint(
            contacts = mapOf((ending.edge to ending.first) to vertex, (ending.edge to ending.second) to vertex),
            blendEnds = mapOf(ending.edge to emptyList()),
        )
    } else {
        null
    }
}

/**
 * Two blends that each narrow to nothing at [vertex] ([closedUp]), as those round the mouth of a bore that touches the
 * floor beside it: neither reaches the other, and each ends there as it would alone. Null where either does not.
 */
private fun Corners.closedUpBoth(vertex: Vertex, a: Ending, b: Ending): Joint? {
    val first = closedUp(vertex, a) ?: return null
    val second = closedUp(vertex, b) ?: return null
    return Joint(contacts = first.contacts + second.contacts, blendEnds = first.blendEnds + second.blendEnds)
}

/** Two blends at a corner of four faces: one running on into the other, or each narrowing to nothing there. */
internal fun Corners.passingOrClosedUp(vertex: Vertex, both: Pair<Ending, Ending>, edges: Map<Edge, List<Face>>): Joint? =
    SmoothPass(vertex, both.first, both.second, edges, ::cornerName, tolerance, held).joint()
        ?: closedUpBoth(vertex, both.first, both.second)

/** [cutEnd] where one face meets the blend's two. */
private fun Corners.thirdFaceEnd(vertex: Vertex, ending: Ending, turns: List<Turn>, faces: List<Face>): Joint {
    if (faces.size != CORNER_FACES || turns.size != CORNER_FACES) {
        fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "a blend on a curved edge ending where ${faces.size} faces meet is not built yet",
            listOf(vertex.position),
            faces.map(Face::name),
        )
    }
    val z = faces.single { it !== ending.first && it !== ending.second }
    val smooth = smoothInto(z, vertex, ending, fit)
    if (smooth != null) requireNarrowerThanRound(vertex, ending, z, tolerance)
    val between = { a: Face, b: Face -> between(turns, a, b) }
    // Where the face it runs on into does not cut it off, the blend runs out along the edge it runs on into, if it can,
    // else stops square to its edge.
    val other = smooth?.let { if (it === ending.first) ending.second else ending.first }
    val onward = smooth?.let {
        when (val found = outcomeOf { onwardPast(vertex, ending, checkNotNull(other), z, between(other, z)) }) {
            is Outcome.Done -> it to found.value
            is Outcome.Failed -> return smoothFallback(vertex, ending, turns, faces, z)
                // Faces that touch only along a line beside the file's edge stand at an angle at the corner itself, and cut there.
                ?: if (touchingAt(it, z, vertex.position, ending.size, fit)) {
                    throw FailureException(found.failure)
                } else {
                    endedOn(vertex, ending, turns, z, null)
                }
        }
    }
    return endedOn(vertex, ending, turns, z, onward)
}

/** [ending]'s joint where [z] cuts it off: where one of its faces runs on into [z], that face, and the way past [vertex], are [onward]. */
private fun Corners.endedOn(vertex: Vertex, ending: Ending, turns: List<Turn>, z: Face, onward: Pair<Face, Pair<Vec3, Edge?>>?): Joint {
    val between = { a: Face, b: Face -> between(turns, a, b) }
    val near = vertex.position
    val (across, ends) = endsOn(z, vertex, ending, onward?.first?.let { it to between(it, z) }, onward?.second)
    overCrease(vertex, ending, turns, z, ends)?.let { return it }
    val (atFirst, atSecond) = ends.getValue(ending.first) to ends.getValue(ending.second)
    val curve = across ?: capCurve(ending, z, atFirst.position to atSecond.position, tolerance)
    val before = runOnTo(curve, ending.contactOn(ending.first), atFirst, near)
    val after = runOnTo(curve, ending.contactOn(ending.second), atSecond, near)
    val section = along(curve, before?.second ?: atFirst, after?.second ?: atSecond, near)
    val cap = listOfNotNull(before?.first, section, after?.first)
    return Joint(
        ends = mapOf(between(ending.first, z) to atFirst, between(ending.second, z) to atSecond),
        contacts = ends.mapKeys { (face, _) -> ending.edge to face },
        links = mapOf(z to cap),
        blendEnds = mapOf(ending.edge to cap),
    )
}

/**
 * The stretch of [contact], a blend's, from its [end] on to where [cut], the blend's cut by the face it ends on, sets
 * out, and the vertex there; null where the cut passes the end. A file's corner between two faces that touch along a
 * line may stand off that line, along them, by far more than it lies off either: the contact ends on the file's edge
 * and the cut sets out from the line, and between the two the contact lies on both faces.
 */
private fun runOnTo(cut: Curve, contact: Curve, end: Vertex, near: Vec3): Pair<Edge, Vertex>? {
    val sets = cut.point(cut.parameter(end.position))
    val passes = contact.point(contact.parameter(sets)).distanceTo(sets) <= Tolerance.DEFAULT.linear
    if (!passes || sets.distanceTo(end.position) <= LOOSEST_FIT) return null
    return Vertex(sets).let { along(contact, end, it, near) to it }
}

private fun Corners.smoothFallback(vertex: Vertex, ending: Ending, turns: List<Turn>, faces: List<Face>, z: Face): Joint? =
    runOut(vertex, ending, turns, z)
        ?: faded(vertex, turns, edgesAt(turns), faces)
        ?: grooveEnd(vertex, ending, turns, faces)
        ?: stoppedEnd(vertex, ending, z, between(turns, ending.first, z), between(turns, ending.second, z))

/**
 * A fillet that runs on smoothly into a round [z] no wider than itself, turning the way the round does, cannot end there:
 * its ball would have to be cut by a cylinder it fits inside, and ends only by rolling over the round with it, as a
 * fillet of the round's edge too does ([Pinned]). Said at once, with that edge to pick.
 */
private fun requireNarrowerThanRound(vertex: Vertex, ending: Ending, z: Face, tolerance: Tolerance) {
    val round = z.surface as? Cylinder ?: return
    if (ending.flat || round.radius > ending.size + tolerance.linear) return
    // The ball fits inside the round where the blend turns the way the round does: both take from the body, or both add.
    val off = (vertex.position - round.frame.origin).let { it - round.frame.z * (it dot round.frame.z) }
    val convex = (z.normalAt(vertex.position) dot off) > 0.0
    val nearest = ending.surface.point(ending.surface.parameters(vertex.position))
    val takes = ((nearest - vertex.position) dot ending.first.normalAt(vertex.position)) < 0.0
    if (convex != takes) return
    fail(
        FailureKind.INVALID_INPUT,
        Message.say(
            "the fillet runs on into a round of {}, no wider than the fillet, and cannot end there",
            Message.Size.Length(round.radius),
        ),
        listOf(vertex.position),
        listOf(z.name),
        Message.of("pick the round's edge with it, or use a smaller radius"),
    )
}

/**
 * A ruled blend's cut by [z] along its rulings, and where each of [ending]'s contacts ends on [z]: on that cut; on the
 * edge along which the face of [smooth] runs on into [z]; else where it crosses [z]'s surface, past [vertex] the way
 * [onward] gives where given, and then on the edge it gives with it, where it gives one.
 */
private fun Corners.endsOn(
    z: Face,
    vertex: Vertex,
    ending: Ending,
    smooth: Pair<Face, Edge>?,
    onward: Pair<Vec3, Edge?>?,
): Pair<SectionAcross?, Map<Face, Vertex>> {
    val across = (ending.surface as? Ruled)?.let { SectionAcross(it, z.surface, it.first.parameter(vertex.position), 0.0, 1.0) }
    return across to listOf(ending.first, ending.second).associateWith { face ->
        Vertex(
            across?.point(if (face === ending.first) 0.0 else 1.0)
                ?: smooth?.takeIf { it.first === face }?.let { (it, edge) ->
                    meetingNear(ending.contactOn(it), edge.curve, vertex.position, fit)
                }
                ?: crossingNear(ending.contactOn(face), z.surface, vertex.position, ending.size, tolerance, onward?.first)
                    .also { end -> onward?.second?.let { requireOn(it, end, face to z, fit.linear) } },
        )
    }
}

/**
 * A blend at a corner of three faces whose contact on one of its two crosses the third face only past the far end of
 * the short edge between them, onto a fourth face there, as a gusset's round whose foot stands on an upright's rounded
 * edge runs on onto the upright's flat face ([overCrease]); null where the corner is no such one.
 */
internal fun Corners.overShortEdge(vertex: Vertex, ending: Ending, turns: List<Turn>, faces: List<Face>): Joint? {
    if (faces.size != CORNER_FACES || turns.size != CORNER_FACES || ending.surface is Ruled) return null
    val z = faces.single { it !== ending.first && it !== ending.second }
    val smooth = smoothInto(z, vertex, ending, fit)
    // A face that runs on smoothly into z, as a floor into a round narrower than the blend, holds the other contact's end
    // on the edge they touch along; the blend's ball does not fit inside that round, so its own contact runs on past it.
    return listOf(ending.first, ending.second).filter { it !== smooth }.firstNotNullOfOrNull { f ->
        val other = if (f === ending.first) ending.second else ending.first
        val g = between(turns, f, z)
        val far = g.otherVertex(vertex) ?: return@firstNotNullOfOrNull null
        val beyond = turnsAt(far)
        val w = beyond.map(Turn::face).distinct().takeIf { it.size == CORNER_FACES && f in it && z in it }
            ?.single { it !== f && it !== z } ?: return@firstNotNullOfOrNull null
        val atOther = if (other === smooth) {
            tried { meetingNear(ending.contactOn(other), between(turns, other, z).curve, vertex.position, fit) }
        } else {
            endOnOther(vertex, ending, between(turns, other, z), other, z)
        } ?: return@firstNotNullOfOrNull null
        overCreaseJoint(
            vertex,
            ending,
            z,
            Crease(f, g, far, w, between(beyond, f, w), between(beyond, z, w)),
            between(turns, other, z) to Vertex(atOther),
        )
    }
}

/**
 * Where [ending]'s contact on [other] crosses [z]: on [edge], the edge between them, or on its line run on back past
 * [vertex], which the blend opens up to it; null where it crosses elsewhere or nowhere.
 */
private fun Corners.endOnOther(vertex: Vertex, ending: Ending, edge: Edge, other: Face, z: Face): Vec3? =
    tried { crossingNear(ending.contactOn(other), z.surface, vertex.position, ending.size, tolerance) }
        ?.takeIf { at -> edge.distanceTo(at) <= fit.linear || edge.runsBackTo(vertex, at, fit) }

/**
 * A blend ending on [z] whose contact on one of its own two faces, `f`, crosses [z]'s surface only past the far end of
 * the short edge `g` between `f` and [z], where a fourth face `w` meets both across a crease: a rib's round ending on a
 * shoulder whose flat face turns into a cone a little way inside the rib's wall. The blend runs on over the crease: its
 * end is cut by [z] from its other contact up to the crease edge `k` between [z] and `w`, which runs on to the cut, past
 * its old end where the blend opens the crease, and by `w` from there to its contact on `f`, which ends on the edge `h`
 * between `f` and `w`. `g` is covered whole. Null where the contact crosses [z] within `g`, the far end is no such
 * crease, or the blend is ruled or runs on smoothly into [z].
 */
private fun Corners.overCrease(vertex: Vertex, ending: Ending, turns: List<Turn>, z: Face, ends: Map<Face, Vertex>): Joint? {
    val crease = creaseBeyond(vertex, ending, turns, z, ends) ?: return null
    val other = if (crease.f === ending.first) ending.second else ending.first
    return overCreaseJoint(vertex, ending, z, crease, between(turns, other, z) to ends.getValue(other))
}

/** [overCrease]'s joint over [crease], the blend's contact on its other face ending on [z] on the edge between them, at the vertex [onOther] gives with it. */
private fun Corners.overCreaseJoint(vertex: Vertex, ending: Ending, z: Face, crease: Crease, onOther: Pair<Edge, Vertex>): Joint? {
    val atOther = onOther.second
    val (far, f, w) = Triple(crease.far, crease.f, crease.w)
    // Each edge from the far end runs on to its new end, shortened or, where the blend opens the crease, carried on past it.
    val reach = ending.size * SECTION_REACH
    val fits = { point: Vec3 -> point.distanceTo(far.position) in tolerance.linear..reach }
    // The contact on f may cross w's surface round past w too: the end is where it crosses on their edge h.
    val onF = tried { crossings(ending.contactOn(f), w.surface, far.position, ending.size, tolerance) }
        ?.filter { crease.h.distanceTo(it) <= fit.linear }?.minByOrNull { it.distanceTo(far.position) }?.takeIf(fits) ?: return null
    // A file's edge ends at the corner where its faces go on to meet past it: opened, the crease is their meeting there.
    val onK = tried { crossingNear(crease.k.curve, ending.surface, far.position, ending.size, tolerance) }?.takeIf(fits) ?: tried {
        val meeting = sectionNear(z.surface, w.surface, far.position, ending.size, tolerance, listOf(far.position))
        crossingNear(meeting, ending.surface, far.position, ending.size, tolerance)
    }?.takeIf(fits) ?: return null
    val other = if (f === ending.first) ending.second else ending.first
    val (atF, atK) = Vertex(onF) to Vertex(onK)
    val onZ = along(capCurve(ending, z, atOther.position to onK, tolerance), atOther, atK, vertex.position)
    val onW = along(capCurve(ending, w, onK to onF, tolerance), atK, atF, far.position)
    return Joint(
        ends = mapOf(onOther),
        contacts = mapOf((ending.edge to other) to atOther, (ending.edge to f) to atF),
        links = mapOf(z to listOf(onZ)),
        blendEnds = mapOf(ending.edge to listOf(onZ, onW)),
        past = Past(far, setOf(crease.g), mapOf(crease.h to atF, crease.k to atK), mapOf(z to listOf(onZ), w to listOf(onW))),
    )
}

/** The faces and edges round the far end [far] of the edge `g` between [f] and the face the blend ends on, beside [w]. */
private class Crease(val f: Face, val g: Edge, val far: Vertex, val w: Face, val h: Edge, val k: Edge)

/** The [Crease] [overCrease] runs over, or null where the blend's ends lie on no such one. */
private fun Corners.creaseBeyond(vertex: Vertex, ending: Ending, turns: List<Turn>, z: Face, ends: Map<Face, Vertex>): Crease? {
    // A ruled blend is cut along its rulings, and one whose face runs on smoothly into [z] ends on the edge they touch along.
    val plain = ending.surface !is Ruled && smoothInto(z, vertex, ending, fit) == null
    val past = listOf(ending.first, ending.second).takeIf { plain }.orEmpty().mapNotNull { face ->
        val g = between(turns, face, z)
        g.otherVertex(vertex)?.takeIf { far -> ((ends.getValue(face).position - far.position) dot outward(g, far)) > tolerance.linear }
            ?.let { far -> Triple(face, g, far) }
    }
    val (f, g, far) = past.singleOrNull() ?: return null
    val beyond = turnsAt(far)
    val w = beyond.map(Turn::face).distinct().takeIf { it.size == CORNER_FACES && f in it && z in it }
        ?.single { it !== f && it !== z } ?: return null
    return Crease(f, g, far, w, between(beyond, f, w), between(beyond, z, w))
}

/**
 * A blend reaching a vertex where more faces meet than its own two and one more, as an upright's rounding reaching the
 * crease where two blends over it meet: past the vertex its surface is cut by each further face in turn round the
 * vertex, from the face beside its first to the face beside its second, each cut ending where the surface crosses the
 * edge to the next face, as a straight blend's end fans ([fanEnd]).
 */
private fun fanOrder(vertex: Vertex, ending: Ending, turns: List<Turn>): Triple<Edge, List<Pair<Face, Edge>>, Edge> {
    val beyond = { face: Face, edge: Edge ->
        turns.singleOrNull { it.face !== face && (it.arriving.edge === edge || it.leaving.edge === edge) }?.face
            ?: fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a blend end where faces do not fan cleanly round the corner is not built yet",
                listOf(vertex.position),
            )
    }
    val leaving = { face: Face, from: Edge ->
        turns.singleOrNull { it.face === face && (it.arriving.edge === from || it.leaving.edge === from) }
            ?.let { if (it.arriving.edge === from) it.leaving.edge else it.arriving.edge }
            ?: fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a blend end where a face meets the corner more than once is not built yet",
                listOf(vertex.position),
            )
    }
    val start = leaving(ending.first, ending.edge)
    val visited = LinkedHashSet<Face>()
    val fan = generateSequence(beyond(ending.first, start) to start) { (face, entered) ->
        if (!visited.add(face)) return@generateSequence null
        val next = leaving(face, entered)
        beyond(face, next).takeIf { it !== ending.second }?.let { it to next }
    }.toList()
    return Triple(start, fan, leaving(fan.last().first, fan.last().second))
}

private fun Corners.fannedEnd(vertex: Vertex, ending: Ending, turns: List<Turn>): Joint {
    val (start, fan, last) = fanOrder(vertex, ending, turns)
    val near = vertex.position
    val crossings = fan.zipWithNext { _, (_, between) -> between }
    val ends = listOf(start) + crossings + last
    // The edge between two further faces is crossed within its own span: a traced seam holds nothing past it.
    val middles = crossings.map { edge ->
        curveSurfaceContact(edge.curve, edge.start, edge.end, ending.surface, tolerance).parameters.map(edge.curve::point)
            .minByOrNull { it.distanceTo(near) }
    }
    if (middles.any { it == null }) {
        return SplitRimEnd(vertex, ending, this).made(fan, last)
            ?: heldEnd(vertex, ending, fan.first().first to start, ending.first to ending.second)
            ?: heldEnd(vertex, ending, fan.last().first to last, ending.second to ending.first)
            ?: stoppedOnPair(vertex, ending, fan, last)
            ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "a blend end that misses an edge at its corner is not built yet", listOf(near))
    }
    val points = (
        listOf(crossingNear(ending.contactOn(ending.first), fan.first().first.surface, near, ending.size, tolerance)) +
            middles.filterNotNull() +
            crossingNear(ending.contactOn(ending.second), fan.last().first.surface, near, ending.size, tolerance)
        ).map(::Vertex)
    val cuts = fan.mapIndexed { index, (face, _) ->
        face to
            along(
                capCurve(ending, face, points[index].position to points[index + 1].position, tolerance),
                points[index],
                points[
                    index +
                        1,
                ],
                near,
            )
    }
    return Joint(
        ends = ends.zip(points).toMap(),
        contacts = mapOf((ending.edge to ending.first) to points.first(), (ending.edge to ending.second) to points.last()),
        links = cuts.associate { (face, cut) -> face to listOf(cut) },
        blendEnds = mapOf(ending.edge to cuts.map { it.second }),
    )
}

/**
 * A blend whose surface the face beside one of its own two, the cutter across the edge in [cut] from it, cuts off before
 * it reaches that face's next edge, as a boss's foot round ending where the plate it stands on stops under the boss: the
 * cutter crosses the other of the blend's faces at the vertex, so the cut runs from the blend's contact on the near face
 * of its [own] two to its contact on the
 * far one, and the far face and the cutter meet from the vertex up to there. Null where they do not.
 */
private fun Corners.heldEnd(vertex: Vertex, ending: Ending, cut: Pair<Face, Edge>, own: Pair<Face, Face>): Joint? {
    val (cutter, edge) = cut
    val (nearFace, farFace) = own
    val at = vertex.position
    val made = outcomeOf {
        val onNear = Vertex(crossingNear(ending.contactOn(nearFace), cutter.surface, at, ending.size, tolerance))
        val onFar = Vertex(crossingNear(ending.contactOn(farFace), cutter.surface, at, ending.size, tolerance))
        val meeting = sectionNear(cutter.surface, farFace.surface, at, ending.size, tolerance, listOf(at, onFar.position))
        val apart = listOf(onNear, onFar).all { it.position.distanceTo(at) > tolerance.linear }
        val smoothCutter = touchingAt(nearFace, cutter, at, ending.size, fit)
        val onBoundary = edge.distanceTo(onNear.position) <= fit.linear && cutter.locate(onFar.position, fit) != Containment.OUTSIDE
        val inside = !smoothCutter || onBoundary
        val through = inside &&
            meeting.point(meeting.parameter(onFar.position)).distanceTo(onFar.position) <= tolerance.linear &&
            reachesCorner(meeting, at, cutter.surface, ending)
        if (apart && through) {
            val cap = along(capCurve(ending, cutter, onNear.position to onFar.position, tolerance), onNear, onFar, at)
            val side = along(meeting, vertex, onFar, at)
            Joint(
                ends = mapOf(edge to onNear),
                contacts = mapOf((ending.edge to nearFace) to onNear, (ending.edge to farFace) to onFar),
                links = mapOf(cutter to listOf(cap, side), farFace to listOf(side)),
                blendEnds = mapOf(ending.edge to listOf(cap)),
            )
        } else {
            null
        }
    }
    return (made as? Outcome.Done)?.value
}

// A straight bevel can inherit the old vertex error. A rolling ball must still meet its contacts.
private fun Corners.reachesCorner(meeting: Curve, at: Vec3, cutter: Surface, ending: Ending): Boolean {
    val gap = at.distanceTo(meeting.point(meeting.parameter(at)))
    if (gap <= tolerance.linear) return true
    if (!ending.flat || gap > fit.linear) return false
    val inherited = at.distanceTo(cutter.point(cutter.parameters(at)))
    return gap <= inherited + tolerance.linear
}

/**
 * Two blends whose edges meet at a vertex where a fourth face, [faces]' one not beside either, lies across both from the
 * face they share, as a boss's foot round on a plate and its underside round where the boss overhangs the plate's edge:
 * that face cuts each off, from its contact on its own other face up to where both reach the face they share, together.
 * Null where they do not reach it at one point.
 */
internal fun Corners.heldPair(vertex: Vertex, a: Ending, b: Ending, turns: List<Turn>, faces: List<Face>): Joint? {
    val shared = listOf(a.first, a.second).singleOrNull { it === b.first || it === b.second }
    val cutter = faces.singleOrNull { face -> listOf(a.first, a.second, b.first, b.second).none { it === face } }
    if (faces.size != CORNER_FACES + 1 || shared == null || cutter == null) return null
    val at = vertex.position
    val made = outcomeOf {
        val sides = listOf(a, b).map { ending ->
            val own = if (ending.first === shared) ending.second else ending.first
            val onOwn = crossingNear(ending.contactOn(own), cutter.surface, at, ending.size, tolerance)
            Triple(ending, own, onOwn) to crossingNear(ending.contactOn(shared), cutter.surface, at, ending.size, tolerance)
        }
        val (top, otherTop) = sides.map { it.second }
        val apart = sides.all { (side, _) -> side.third.distanceTo(at) > tolerance.linear } && top.distanceTo(at) > tolerance.linear
        if (apart && top.distanceTo(otherTop) <= tolerance.linear) {
            val meeting = Vertex(top)
            val feet = sides.map { (side, _) -> side to Vertex(side.third) }
            val caps = feet.map { (side, foot) ->
                side.first.edge to along(capCurve(side.first, cutter, foot.position to top, tolerance), foot, meeting, at)
            }
            Joint(
                ends = feet.associate { (side, foot) -> between(turns, side.second, cutter) to foot },
                contacts = feet.flatMap { (side, foot) ->
                    listOf((side.first.edge to side.second) to foot, (side.first.edge to shared) to meeting)
                }.toMap(),
                links = mapOf(cutter to caps.map { it.second }),
                blendEnds = caps.associate { (edge, cap) -> edge to listOf(cap) },
            )
        } else {
            null
        }
    }
    return (made as? Outcome.Done)?.value
}

/** The edges at the corner the [turns] go round. */
private fun edgesAt(turns: List<Turn>): List<Edge> = turns.flatMap { listOf(it.arriving.edge, it.leaving.edge) }.distinct()

/**
 * The way the blend's contact on [other], its face that does not run on into [z], goes from [vertex] to where [z],
 * which the edge runs on smoothly along, cuts the blend off, with the edge it must end on there, if any: a round's whole
 * cylinder crosses that contact as far back along the edge as on past it, each as far from [vertex]. One that takes
 * from the body is cut on past the edge's end. One that adds, in an inside corner, ends where the contact reaches
 * [back], the edge [other] and [z] share, back along the edge: the crossing as far past the end lies off its face. A [z]
 * that does not turn in across that way, or one standing short of the blend, cuts off nothing, which is not built.
 */
private fun Corners.onwardPast(vertex: Vertex, ending: Ending, other: Face, z: Face, back: Edge): Pair<Vec3, Edge?> {
    val last = vertex === ending.edge.endVertex
    val onward = ending.edge.curve.derivative(if (last) ending.edge.end else ending.edge.start) * if (last) 1.0 else -1.0
    // A blend that takes from the body lies under its faces; one that adds to it, in an inside corner, stands over them.
    val nearest = ending.surface.point(ending.surface.parameters(vertex.position))
    val takes = ((nearest - vertex.position) dot ending.first.normalAt(vertex.position)) < 0.0
    // One that adds is cut where it stands past the third face's surface and its contact on its other face comes to cross it.
    val cut = if (takes) {
        beyond(z, vertex.position + onward.normalized() * ending.size, tolerance)
    } else {
        // Where the blend only touches the third face at the corner, as a foot round reaching a wall its face runs on
        // into, it stands past it a little way on.
        val ahead = vertex.position + onward.normalized() * ending.size
        val backDir = outward(back, vertex) * -1.0
        (beyond(z, nearest, tolerance) || beyond(z, ending.surface.point(ending.surface.parameters(ahead)), tolerance)) &&
            crossings(ending.contactOn(other), z.surface, vertex.position, ending.size, tolerance)
                .any { ((it - vertex.position) dot backDir) > 0.0 }
    }
    if (!cut) {
        fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            RUNS_ON_UNBLENDED,
            listOf(vertex.position),
            listOf(ending.first, ending.second, z).map(Face::name),
            remedy = "blend the edges it runs on into as well: the whole tangent chain",
        )
    }
    return if (takes) onward to null else outward(back, vertex) * -1.0 to back
}

/**
 * Fails unless [point], where a blend's contact ends on its own face, lies on [edge], that face's edge with the one cutting
 * it off, both [between]: within [near] of it, or as near as the edge there lies to where the two meet, as a file fits it.
 */
private fun requireOn(edge: Edge, point: Vec3, between: Pair<Face, Face>, near: Double) {
    val beside = edge.curve.point(edge.parameterOf(point))
    val off = beside.distanceTo(point)
    if (off > maxOf(near, minOf(offMeeting(beside, between), LOOSEST_FIT))) failShort(NOT_REACHING, off, listOf(point))
}

/** How far [at] can lie from where the faces [between] meet, by how far it lies off each and the angle they meet at. */
private fun offMeeting(at: Vec3, between: Pair<Face, Face>): Double {
    val (one, other) = between
    val turn = (one.normalAt(at) cross other.normalAt(at)).length
    return (abs(one.surface.signedDistance(at)) + abs(other.surface.signedDistance(at))) / turn
}

/**
 * Where [contact], a blend's on the face its edge's end runs on smoothly from, meets [line], the edge that face and the
 * one it runs on into touch along: the contact only touches that next face, there, and no crossing of the two is there
 * to find. Found from [near] by going to the nearest point of each in turn, and no further off the line than [tolerance]
 * allows: a file's faces touch only as nearly as it fits them. Where the two meet at a shallow angle each such step
 * closes in by only a little, the same share each time, so every two steps are carried on to where they lead.
 */
internal fun meetingNear(contact: Curve, line: Curve, near: Vec3, tolerance: Tolerance): Vec3 {
    val offOf = { s: Double -> contact.point(s).let { line.point(line.parameter(it)).distanceTo(it) } }
    val step = { s: Double -> contact.parameter(line.point(line.parameter(contact.point(s)))) }
    var at = contact.parameter(line.point(line.parameter(near)))
    var steps = 0
    while (steps++ < MEETING_STEPS) {
        val once = step(at)
        val twice = step(once)
        val turn = (twice - once) - (once - at)
        val led = if (turn != 0.0) twice - (twice - once) * (twice - once) / turn else twice
        val next = if (led.isFinite() && offOf(led) < offOf(twice)) led else twice
        if (next == at) break
        at = next
    }
    val found = contact.point(at)
    val off = line.point(line.parameter(found)).distanceTo(found)
    if (off > tolerance.linear) failShort(NOT_REACHING, off, listOf(near))
    return found
}

/** Whether [point] lies past [face]'s surface, on the side the face looks out to. */
private fun beyond(face: Face, point: Vec3, tolerance: Tolerance): Boolean {
    val at = face.surface.point(face.surface.parameters(point))
    val outward = if ((face.surface.gradient(at) dot face.normalAt(at)) < 0.0) -1.0 else 1.0
    return face.surface.signedDistance(point) * outward > tolerance.linear
}

/**
 * Where a blend's surface is cut by the face it ends on, between its contacts' [ends] there: a canal's across its circles,
 * since nothing is proven to cross it yet; others where the surfaces meet.
 */
internal fun capCurve(ending: Ending, cutter: Face, ends: Pair<Vec3, Vec3>, tolerance: Tolerance): Curve {
    val pipe = ending.surface as? Pipe
    return when {
        pipe != null && pipe.varies -> {
            val from = pipe.parameters(ends.first).y
            val to = from + wrapped(pipe.parameters(ends.second).y - from, -PI, TWO_PI)
            SectionAcross(pipe, cutter.surface, pipe.spine.parameter(ends.first), from, to)
        }
        pipe != null && pipe.spine is IntersectionCurve && cutter.surface is Plane ->
            pipeSection(pipe, cutter.surface, ends.first, ends.second, tolerance)
                ?: sectionNear(ending.surface, cutter.surface, ends.first, ending.size, tolerance, ends.toList())
                    .let { shortWayRound(it, cutter, ends.toList(), tolerance) }
        // A blend spans less than half a turn from one contact to the other.
        else -> sectionNear(ending.surface, cutter.surface, ends.first, ending.size, tolerance, ends.toList(), shortWay = true)
            .let { shortWayRound(it, cutter, ends.toList(), tolerance) }
    }
}

/**
 * [cap], or where it is a branch that leaves a touching point and comes back to it with one of [ends] there, the part
 * of it from that point to the other end without coming back, where that part's middle lies within [cutter]'s box and
 * the way round the loop's does not: the point lies at both ends of the branch, and the cap's edge could take either.
 */
private fun shortWayRound(cap: Curve, cutter: Face, ends: List<Vec3>, tolerance: Tolerance): Curve {
    val branch = cap as? TouchingBranch ?: return cap
    val opened = branch.openedAtItsTouch(ends, tolerance) ?: return cap
    val other = ends.maxBy { opened.parameter(it) }
    val at = opened.parameter(other)
    if (opened.point(at).distanceTo(other) > tolerance.linear) return cap
    val box = cutter.bounds.grown(tolerance.linear)
    // Each way is judged by the point halfway along it.
    val keeps = { from: Double, to: Double -> box.contains(branch.point((from + to) / 2)) }
    return opened.takeIf { keeps(0.0, at) && !keeps(at, branch.span) } ?: cap
}

/** Where [curve] crosses [surface] nearest [near], past it the way [onward] where that is given. */
internal fun crossingNear(curve: Curve, surface: Surface, near: Vec3, size: Double, tolerance: Tolerance, onward: Vec3? = null): Vec3 =
    crossings(curve, surface, near, size, tolerance).filter { onward == null || ((it - near) dot onward) > 0.0 }
        .minByOrNull { it.distanceTo(near) }
        ?: failShort(NOT_REACHING, shortOf(curve, surface, near, size, tolerance), listOf(near))

/** A failure where a blend's contact falls short of the face it must reach at a corner. */
internal const val NOT_REACHING = "a blend's contact does not reach the face at its corner"

/**
 * How far [curve], a blend's contact, stays from [surface] where it passes nearest it within the reach a crossing is
 * looked for in about [near]: by as much it falls short of reaching it.
 */
private fun shortOf(curve: Curve, surface: Surface, near: Vec3, size: Double, tolerance: Tolerance): Double {
    val (from, to) = crossingSpan(curve, near, size)
    return curveSurfaceNearest(curve, from, to, surface, tolerance)
}

/**
 * Where [curve] crosses [surface]: over a whole turn of a closed curve, half of it either way from [near] so that a
 * crossing at [near] never lies on the turn's own end, or within [size] times a reach of [near].
 */
internal fun crossings(curve: Curve, surface: Surface, near: Vec3, size: Double, tolerance: Tolerance): List<Vec3> {
    val (from, to) = crossingSpan(curve, near, size)
    return curveSurfaceContact(curve, from, to, surface, tolerance).parameters.map(curve::point)
}

/**
 * The branch of the curve where [surface] meets [other], found within a few [size]s of [near], that passes nearest
 * every point of [through]: the ends an edge is about to be laid between. Where the surfaces touch, as two fillets of
 * one face do where their contacts cross, several branches leave the touching point, and only the one that runs on to
 * the other end is the curve between the two; the nearest to one end alone may be any of them. Where only [followed]
 * from the first end, no region is searched for it when following misses; else only where nothing else tells ([withoutSearch]).
 * Where only the [shortWay] from the first end to the second is wanted, a traced curve need run no further ([branchBetween]).
 */
internal fun sectionNear(
    surface: Surface,
    other: Surface,
    near: Vec3,
    size: Double,
    tolerance: Tolerance,
    through: List<Vec3> = listOf(near),
    followed: Boolean = false,
    shortWay: Boolean = false,
): Curve {
    if (atOneTouch(Meeting(surface, other), through, tolerance)) failUncrossed(near)
    val box = Vec3(1.0, 1.0, 1.0) * (size * SECTION_REACH)
    // The ends it runs between are known: the branch through them is followed from one, the box not searched. The box
    // holds them all, however far apart: a face that cuts a blend aslant cuts it along a curve many times its size.
    val reach = through.fold(Aabb(near - box, near + box)) { held, at -> held.union(Aabb(at - box, at + box)) }
    val meeting = if (followed) {
        branchThrough(surface, other, tolerance, reach, through)
    } else {
        meetingThrough(surface, other, tolerance, reach, through, shortWay) { lost ->
            withoutSearch(surface, other, through, lost, tolerance)
        }
    }
    val off = { curve: Curve -> through.maxOf { curve.point(curve.parameter(it)).distanceTo(it) } }
    return (meeting as? SurfaceIntersection.Curves)?.curves?.minByOrNull(off)
        ?: pipeFallback(surface, other, through, tolerance)
        ?: failUncrossed(near)
}

private fun failUncrossed(near: Vec3): Nothing =
    fail(FailureKind.UNSUPPORTED_GEOMETRY, "a blend surface does not cross the face at its corner", listOf(near))

/**
 * Whether the two ends a section is wanted between, [through], are one point, where the surfaces of [meeting] only touch:
 * the section has no length, and a search about a touching point is the longest there is. Apart, two ends the surfaces
 * touch at may well be joined, as those of two tubes of one size that cross.
 */
private fun atOneTouch(meeting: Meeting, through: List<Vec3>, tolerance: Tolerance): Boolean =
    through.size == 2 && through[0].distanceTo(through[1]) <= tolerance.linear && through.all { meeting.unitSine(it) <= tolerance.angular }

/**
 * The cap the surface of a third face cuts across a blend's surface, the two of [meeting] in that order, between the
 * [ends] of the blend's two contacts, near [near]. A third face that touches the blend's surface where both contacts end
 * runs on from the two faces as the blend does, as a round the edge already has: it cuts no cap across the blend, and
 * none is searched for.
 */
internal fun capAcross(meeting: Meeting, near: Vec3, size: Double, tolerance: Tolerance, ends: List<Vec3>): Curve {
    if (ends.all { meeting.unitSine(it) <= tolerance.angular }) {
        failUncrossed(near)
    }
    return sectionNear(meeting.first, meeting.second, near, size, tolerance, ends)
}

/**
 * What is taken of the section between two known ends, [through], where the branch through them cannot be followed: across
 * a [Pipe] it is drawn, where that holds ([pipeSection]). One [lost] on the way from an end it runs through is none, as a
 * search of the region follows what it finds by the same steps, and this fails. Null where the region is to be searched.
 */
private fun withoutSearch(
    surface: Surface,
    other: Surface,
    through: List<Vec3>,
    lost: Boolean,
    tolerance: Tolerance,
): SurfaceIntersection.Curves? {
    pipeFallback(surface, other, through, tolerance)?.let { return SurfaceIntersection.Curves(listOf(it)) }
    if (!lost || through.size != 2) return null
    fail(FailureKind.UNSUPPORTED_GEOMETRY, "the curve two surfaces meet along between two known ends was lost on the way", through)
}

/** Section across a [Pipe] between two known points, where the branch through them cannot be followed. */
private fun pipeFallback(surface: Surface, other: Surface, through: List<Vec3>, tolerance: Tolerance): SectionAcross? {
    val (pipe, cutter) = when {
        through.size != 2 -> null
        surface is Pipe -> surface to other
        other is Pipe -> other to surface
        else -> null
    } ?: return null
    return pipeSection(pipe, cutter, through[0], through[1], tolerance)
}

/** Validated [SectionAcross] on [pipe] cut by [cutter] from [first] to [second], checked along its span and ends. */
private fun pipeSection(pipe: Pipe, cutter: Surface, first: Vec3, second: Vec3, tolerance: Tolerance): SectionAcross? {
    val uvFirst = pipe.parameters(first)
    val uvSecond = pipe.parameters(second)
    val sweep = wrapped(uvSecond.y - uvFirst.y, -PI, TWO_PI)
    if (first.distanceTo(second) <= tolerance.linear || abs(sweep) <= tolerance.angular) return null
    // Round a closed path the two places may lie either side of its start: the short way between them is the section's.
    val apart = (uvSecond.x - uvFirst.x).let { gap -> pipe.spine.period?.let { wrapped(gap, -it / 2, it) } ?: gap }
    val curve = SectionAcross(pipe, cutter, uvFirst.x, uvFirst.y, uvFirst.y + sweep, uvFirst.x + apart)
    val steps = SECTION_REACH.toInt() * 2
    val ways = (0..steps).map { step ->
        outcomeOf { curve.point(step.toDouble() / steps) }.orNull()?.let { wayThrough(pipe, cutter, it, tolerance) }
    }
    val oneWay = ways.all { it != null && it > SMOOTH } || ways.all { it != null && it < -SMOOTH }
    return curve.takeIf {
        oneWay && it.point(0.0).distanceTo(first) <= tolerance.linear && it.point(1.0).distanceTo(second) <= tolerance.linear
    }
}

/**
 * How [pipe] runs through [cutter] along its spine at [at]: the sine it crosses at, positive out through it. Null off either.
 * Where the pipe bends, the cutter may cross it more than once at one place round it. Crossings next to each other run
 * through the cutter opposite ways, so a section that keeps to one of them runs through it one way all along.
 */
private fun wayThrough(pipe: Pipe, cutter: Surface, at: Vec3, tolerance: Tolerance): Double? {
    val along = pipe.derivatives(pipe.parameters(at)).first
    val out = cutter.gradient(at)
    val on = abs(cutter.signedDistance(at)) <= tolerance.linear && abs(pipe.signedDistance(at)) <= tolerance.linear
    return if (on && minOf(along.length, out.length) > tolerance.linear) out.normalized() dot along.normalized() else null
}

internal const val CORNER_FACES = 3
private const val MEETING_STEPS = 64
private const val SECTION_REACH = 4.0
