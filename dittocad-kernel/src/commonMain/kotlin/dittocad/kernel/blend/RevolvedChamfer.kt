package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.locate
import kotlin.math.abs

/**
 * A chamfer round a circle where both its faces turn about the circle's axis (a flat face square to it, a cylinder or a
 * cone about it), and its cut runs past the end of one of them or of both: the face is a ring narrower than the chamfer. Every
 * section through the axis is the same, so the chamfer is that section's cut turned a whole turn about the axis and taken
 * from the solid, or added to it in an inside corner: it runs on past the narrow ring, and
 * stops at the face beyond a ring where it would run into the solid there or out of it.
 */
internal object RevolvedChamfer {
    /** [body] with [edge] chamfered [distance] either side as one turned cut or fill, or null where the edge is not such a ring's. */
    fun of(body: Body, edge: Edge, distance: Double, name: String, tolerance: Tolerance): Body? {
        val circle = (edge.curve as? Circle)?.takeIf { edge.isClosed } ?: return null
        val band = bandOf(body, edge, distance, name, tolerance) ?: return null
        val (onFirst, onSecond) = listOf(band.first, band.second).map { band.contactOn(it).point(edge.start) }
        val strips = listOf(band.first to onFirst, band.second to onSecond)
            .filter { (face, at) -> face.locate(at, tolerance) == Containment.OUTSIDE }
        val beyond = strips.mapNotNull { (strip, _) -> beyondOf(body, strip, edge, tolerance) }
        if (beyond.isEmpty() || beyond.size < strips.size) return null
        val corner = circle.point(edge.start)
        val section = Frame(circle.frame.origin, (corner - circle.frame.origin).normalized(), circle.frame.z)
        val drawn = { p: Vec3 -> (p - section.origin).let { Vec2(it dot section.x, it dot section.y) } }
        val drawnCut = cutOf(drawn(onFirst), drawn(onSecond), drawn(corner), band)
        // What runs past the ring stops at the face beyond it: taken away, where the ring's far rim is a valley, the cut
        // reaching into the solid past it there; filled in, where the rim is a ridge, the fill reaching out of the solid.
        // The other way the face beyond bounds nothing the cut or fill reaches.
        val outline = beyond.filter { ridge(body, it.second) != band.convex }
            .fold(drawnCut) { cut, past -> within(cut, past, section, inside = !band.convex) }
        return turned(body, Section(outline, section, onFirst), band, tolerance)
    }

    /** The chamfer of [edge], a whole circle, where both its faces turn about the circle's axis; null where they do not. */
    private fun bandOf(body: Body, edge: Edge, distance: Double, name: String, tolerance: Tolerance): ChamferBand? = body.edgeUses(edge)
        .takeIf { uses -> uses.size == 2 && uses.all { (face, _) -> turnsAbout(face.surface, edge.curve as Circle, tolerance) } }
        ?.let { ChamferBand(edge, it, distance, name) }

    /** A cut's [outline] drawn in [frame], whose x runs out from the axis and y along it, and a point [onFirst] of its chamfer face. */
    private class Section(val outline: List<Vec2>, val frame: Frame, val onFirst: Vec3)

    /**
     * The section of the chamfer's cut, drawn from its contacts [a] and [b] and the edge at [edgeAt]: the chamfer's line run
     * on its own distance past either contact, so the cut's sides cross the faces instead of ending on them. Taken away,
     * the cut reaches that distance towards the edge, past the corner and out of the solid. Filled in, it reaches the
     * corner mirrored through the edge, into the solid no deeper than the line lies from the edge.
     */
    private fun cutOf(a: Vec2, b: Vec2, edgeAt: Vec2, band: ChamferBand): List<Vec2> {
        val along = (b - a).let { it * (1.0 / it.length) }
        val (from, to) = (a - along * band.distance) to (b + along * band.distance)
        if (!band.convex) return listOf(from, to, edgeAt * 2.0 - (a + b) * (1.0 / 2))
        val towards = Vec2(-along.y, along.x).let { if ((edgeAt - a) dot it < 0.0) it * -1.0 else it }
        return listOf(from, to, to + towards * band.distance, from + towards * band.distance)
    }

    /** [body] with [section]'s outline turned a whole turn about the axis and taken away or added as [band] says. */
    private fun turned(body: Body, section: Section, band: ChamferBand, tolerance: Tolerance): Body? {
        val outline = section.outline.takeIf { it.size >= 3 && it.all { p -> p.x > tolerance.linear } } ?: return null
        val loop = ProfileLoop.Path(outline.first(), outline.drop(1).plus(outline.first()).map { Segment.LineTo(it) })
        val cut = Solids.revolve(Profile(loop), section.frame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), TWO_PI, "${band.name}~").orNull()
        val chamferFace = cut?.faces?.singleOrNull { abs(it.surface.signedDistance(section.onFirst)) <= tolerance.linear } ?: return null
        val made = (if (band.convex) Booleans.subtract(body, cut, tolerance) else Booleans.union(body, cut, tolerance)).orNull()
        return made?.let {
            val matched = (it.facesAnswering(chamferFace.name) + listOfNotNull(it.faceOfName(chamferFace.name))).distinct()
            if (matched.isEmpty()) {
                it
            } else {
                val replaced = matched.associateWith { face ->
                    listOf(Face(face.surface, face.forward, face.loops, band.faceName, face.origins))
                }
                carriedBody(it, replaced, emptyList())
            }
        }
    }

    /** The face past [strip]'s other rim, the one a chamfer of [edge] running over the ring reaches; null where there is no one such. */
    private fun beyondOf(body: Body, strip: Face, edge: Edge, tolerance: Tolerance): Pair<Face, Edge>? {
        val rim =
            strip.loops.flatMap { it.coedges }.map { it.edge }.singleOrNull { it !== edge && it.isClosed && it.curve is Circle }
                ?: return null
        val beyond = body.facesOn(rim).singleOrNull { it !== strip } ?: return null
        return (beyond to rim).takeIf { turnsAbout(beyond.surface, rim.curve as Circle, tolerance) }
    }

    /** Whether the faces either side of [rim] meet in a ridge, the solid between them. */
    private fun ridge(body: Body, rim: Edge): Boolean {
        val uses = body.edgeUses(rim)
        val first = uses.singleOrNull { it.second.forward }?.first ?: return false
        val second = uses.singleOrNull { !it.second.forward }?.first ?: return false
        val at = rim.curve.point(rim.start)
        return ((first.normalAt(at) cross rim.curve.derivative(rim.start)) dot second.normalAt(at)) < 0.0
    }

    /** [outline], drawn in [section], cut back to the side of [beyond]'s face the solid lies on, or, not [inside], the other. */
    private fun within(outline: List<Vec2>, beyond: Pair<Face, Edge>, section: Frame, inside: Boolean): List<Vec2> {
        val (face, rim) = beyond
        val at = rim.curve.point(rim.curve.parameter(section.origin + section.x * ((rim.curve as Circle).radius)))
        val drawnAt = (at - section.origin).let { Vec2(it dot section.x, it dot section.y) }
        val normal = face.normalAt(at).let { Vec2(it dot section.x, it dot section.y) }
        val side = { p: Vec2 -> ((p - drawnAt) dot normal) * if (inside) 1.0 else -1.0 }
        return outline.indices.flatMap { i ->
            val (p, q) = outline[i] to outline[(i + 1) % outline.size]
            val (sp, sq) = side(p) to side(q)
            listOfNotNull(p.takeIf { sp <= 0.0 }, if ((sp < 0.0) != (sq < 0.0) && sp != sq) p + (q - p) * (sp / (sp - sq)) else null)
        }
    }

    /** Whether [surface] turns about [circle]'s axis: a plane square to it through the circle, or a cylinder or cone about it. */
    private fun turnsAbout(surface: Surface, circle: Circle, tolerance: Tolerance): Boolean {
        val axis = circle.frame.z
        val centre = circle.frame.origin
        val onAxis = { frame: Frame ->
            (frame.z cross axis).length <= tolerance.angular &&
                ((centre - frame.origin) cross frame.z).length <= tolerance.linear
        }
        return when (surface) {
            is Plane -> (surface.frame.z cross axis).length <= tolerance.angular && abs(surface.signedDistance(centre)) <= tolerance.linear
            is Cylinder -> onAxis(surface.frame)
            is Cone -> onAxis(surface.frame)
            else -> false
        }
    }
}

/** The uses of [edge] on [this] body's faces, in body order, looked up through [facesOn] instead of building [usesOf]. */
internal fun Body.edgeUses(edge: Edge): List<Pair<Face, Coedge>> {
    val out = ArrayList<Pair<Face, Coedge>>(2)
    for (face in facesOn(edge)) appendUses(face, edge, out)
    return out
}

private fun appendUses(face: Face, edge: Edge, out: MutableList<Pair<Face, Coedge>>) {
    for (loop in face.loops) {
        for (coedge in loop.coedges) {
            if (coedge.edge === edge) out.add(face to coedge)
        }
    }
}
