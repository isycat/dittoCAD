package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.numbers.Message
import kotlin.math.abs

/**
 * Three of the four edges at a vertex of four planar faces blended alike, the fourth left sharp between faces `p` and
 * `q`. Each blend meets its neighbour in a seam from where their contacts on the face they share cross, and the two
 * seams meet at a point on all three blends; from there the outer two, which share no face, meet in a seam of their own
 * down to the sharp edge, which they reach together where their contacts on `p` and `q` cross it. Fillets' seams are
 * ellipses in the planes their axes mirror each other in, which needs the four faces' moved-in planes to meet at one
 * point, the ball touching all four; chamfers' are the lines where their planes meet.
 */
internal fun Corners.threeOfFour(vertex: Vertex, blended: List<Sweep>, faces: List<Face>, between: (Face, Face) -> Edge): Joint {
    val names = faces.map(Face::name)
    val notBuilt = { what: String ->
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "three of four blends at a vertex $what are not built yet", listOf(vertex.position), names)
    }
    val touching = { face: Face -> blended.filter { it.forward === face || it.backward === face } }
    val (p, q) = faces.filter { touching(it).size == 1 }
    val first = touching(p).single()
    val last = touching(q).single()
    val middle = blended.single { it !== first && it !== last }
    val (f1, f2) = first.other(p) to last.other(q)
    val sharp = between(p, q)
    val reachP = meet(first.contact(p), lineOf(sharp), tolerance)
    if (reachP.distanceTo(meet(last.contact(q), lineOf(sharp), tolerance)) > tolerance.linear) {
        notBuilt("whose outer blends reach the edge left sharp apart")
    }
    val far = if (sharp.startVertex === vertex) sharp.endVertex.position else sharp.startVertex.position
    if (((reachP - far) dot (vertex.position - far)) <= 0.0) {
        fail(
            FailureKind.INVALID_INPUT,
            Message.say(
                "blends of ${first.section.noun} {} at this vertex reach past the end of the edge left sharp",
                Message.Size.Length(first.section.size),
            ),
            listOf(vertex.position),
            names,
            fix = Message.of("use a smaller ${first.section.noun}"),
        )
    }
    val outerPlane = when (first.section) {
        is Section.Round -> {
            val meeting = meet(checkNotNull(first.axis), checkNotNull(last.axis), tolerance)
            val apart = (meeting - checkNotNull(last.axis).origin).let { it - last.direction * (it dot last.direction) }.length
            if (apart > tolerance.linear) notBuilt("whose balls meet at no one point")
            mitrePlane(first, last, vertex)
        }
        is Section.Flat -> null
    }
    val triple = when (first.section) {
        is Section.Round -> seamCrossing(seam(first, middle, vertex), mitrePlane(middle, last, vertex), vertex.position)
        is Section.Flat -> meet(first.surface as Plane, middle.surface as Plane, last.surface as Plane)
    }
    val onAll = listOf(first, middle, last).all {
        abs(it.surface.signedDistance(triple)) <= tolerance.linear &&
            it.across(triple) in 0.0..1.0
    }
    if (!onAll || (outerPlane != null && abs(outerPlane.signedDistance(triple)) > tolerance.linear)) {
        notBuilt("whose seams do not meet within the blends")
    }
    return threeSeams(vertex, Fan(first, middle, last, p, q), sharp, Vertex(triple), Vertex(reachP))
}

/** Three blends round a fan of four faces: [first] and [last] touch `p` and `q`, either side of the edge left sharp. */
private class Fan(val first: Sweep, val middle: Sweep, val last: Sweep, val p: Face, val q: Face) {
    val f1: Face get() = first.other(p)
    val f2: Face get() = last.other(q)
}

private fun Corners.threeSeams(vertex: Vertex, fan: Fan, sharp: Edge, triple: Vertex, foot: Vertex): Joint = with(fan) {
    val startA = Vertex(meet(first.contact(f1), middle.contact(f1), tolerance))
    val startB = Vertex(meet(middle.contact(f2), last.contact(f2), tolerance))
    val near: Vec3 = vertex.position
    val seamA = along(seam(first, middle, vertex), startA, triple, near)
    val seamB = along(seam(middle, last, vertex), startB, triple, near)
    val seamC = along(seam(first, last, vertex), triple, foot, near)
    Joint(
        ends = mapOf(sharp to foot),
        contacts = mapOf(
            (first.edge to f1) to startA,
            (middle.edge to f1) to startA,
            (middle.edge to f2) to startB,
            (last.edge to f2) to startB,
            (first.edge to p) to foot,
            (last.edge to q) to foot,
        ),
        blendEnds = mapOf(first.edge to listOf(seamA, seamC), middle.edge to listOf(seamA, seamB), last.edge to listOf(seamB, seamC)),
    )
}

/**
 * Two opposite edges of the four at a vertex blended alike, sharing no face: they meet each other in one seam between
 * the two edges left sharp, which each reaches where both blends' contacts on its faces cross it. Fillets' seam is the
 * ellipse in the plane their axes mirror each other in, which needs their axes to meet; chamfers' is their planes' line.
 */
internal fun Corners.twoApart(vertex: Vertex, a: Sweep, b: Sweep, between: (Face, Face) -> Edge): Joint {
    val names = listOf(a.forward, a.backward, b.forward, b.backward).map(Face::name)
    val notBuilt = { what: String ->
        fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "two opposite blends at a vertex of four faces $what are not built yet",
            listOf(vertex.position),
            names,
        )
    }
    // Each sharp edge lies between one face of each blend: a's forward face meets one of b's, its backward face the other.
    val sharp = listOf(a.forward, a.backward).map { face ->
        val partner = listOf(b.forward, b.backward).single { other ->
            face.edges.any { edge -> edge in other.edges && (edge.startVertex === vertex || edge.endVertex === vertex) }
        }
        Triple(face, partner, between(face, partner))
    }
    val feet = sharp.map { (face, partner, edge) ->
        val reach = meet(a.contact(face), lineOf(edge), tolerance)
        if (reach.distanceTo(meet(b.contact(partner), lineOf(edge), tolerance)) > tolerance.linear) {
            notBuilt("whose contacts reach an edge left sharp apart")
        }
        Vertex(reach)
    }
    if (a.section is Section.Round) {
        val meeting = meet(checkNotNull(a.axis), checkNotNull(b.axis), tolerance)
        val apart = (meeting - checkNotNull(b.axis).origin).let { it - b.direction * (it dot b.direction) }.length
        if (apart > tolerance.linear) notBuilt("whose balls meet at no one point")
    }
    val seamEdge = along(seam(a, b, vertex), feet[0], feet[1], vertex.position)
    val middle = seamEdge.midpoint
    if (listOf(a, b).any { abs(it.surface.signedDistance(middle)) > tolerance.linear || it.across(middle) !in 0.0..1.0 }) {
        notBuilt("whose seam leaves their sections")
    }
    return Joint(
        ends = sharp.zip(feet) { (_, _, edge), foot -> edge to foot }.toMap(),
        contacts = sharp.zip(feet).flatMap { (meeting, foot) ->
            listOf((a.edge to meeting.first) to foot, (b.edge to meeting.second) to foot)
        }.toMap(),
        blendEnds = mapOf(a.edge to listOf(seamEdge), b.edge to listOf(seamEdge)),
    )
}
