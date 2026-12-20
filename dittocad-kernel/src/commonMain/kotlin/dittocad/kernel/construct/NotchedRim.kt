package dittocad.kernel.construct

import dittocad.kernel.boolean.coincident
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

// The axis of a notch passes the outside of its rim or cuts through to both tapered ends.
internal class NotchedRim(private val body: Body, asked: Tolerance, private val neighbours: (Face) -> Set<Face> = body::facesBeside) {
    private val tolerance = asked.over(body)
    private val borders = RoundBorders(tolerance)

    // A flank meets the opposite flank, the land, both shoulders and the cone.
    private val flankEdges = 5

    fun moved(name: FaceName, distance: Double): Body? {
        if (distance == 0.0) return null
        val one = body.faceCalled(name)?.takeIf { it.surface is Plane && isFlank(it) } ?: return null
        val channel = channel(one, neighbours(one)) ?: return null
        val made = outcomeOf { channel.make(distance) }.orNull() ?: return null
        return made.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }

    fun chamfer(edge: Edge, distance: Double, name: String): Body? {
        if (edge.curve !is Line || distance <= tolerance.linear) return null
        val one = body.facesOn(edge).firstOrNull()?.takeIf { it.surface is Plane && isFlank(it) } ?: return null
        val notch = channel(one, neighbours(one))?.takeIf { it.seam === edge } ?: return null
        val made = outcomeOf { notch.chamfer(distance, name) }.orNull() ?: return null
        return made.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }

    private fun isFlank(face: Face) = face.loops.size == 1 && face.edges.size == flankEdges

    private fun channel(one: Face, beside: Set<Face>): Channel? {
        val two = beside.singleOrNull { it.surface is Plane } ?: return null
        val left = beside.singleOrNull { it.surface is Cylinder && it.forward } ?: return null
        if (!isFlank(two)) return null
        val opposite = neighbours(two)
        val right = opposite.singleOrNull { it.surface is Cylinder && it.forward } ?: return null
        if (left === right || !coincident(left, right, tolerance)) return null
        return Channel(one, two, left, right, beside, opposite)
    }

    private class Ends(val top: Face, val base: Face, val lo: Face, val ro: Face)

    private fun between(a: Face, b: Face) = (if (a.edges.size <= b.edges.size) a else b).edges.singleOrNull { edge ->
        val at = body.facesOn(edge)
        a in at && b in at
    }

    private inner class Channel(
        val one: Face,
        val two: Face,
        val left: Face,
        val right: Face,
        val beside: Set<Face>,
        val opposite: Set<Face>,
    ) {
        val rim = left.surface as Cylinder
        val frame = rim.frame
        val sides = setOf(one, two)
        val seam = between(one, two)
        val a = one.normalAt(one.edges.first().midpoint)
        val b = two.normalAt(two.edges.first().midpoint)

        fun make(distance: Double): Body? {
            val ends = ends(beside.intersect(opposite)) ?: return null
            val point = valley() ?: return null
            val h = (point dot a) + distance
            val near = intersection(h, point dot b) ?: return null
            return when {
                distance < 0.0 -> deepen(near, h, ends)
                near.length >= rim.radius -> close(ends.top, ends.base, ends.lo, ends.ro)
                else -> null
            }
        }

        // A chamfer across the notch can fill the gap between the two ends of the same round.
        fun chamfer(distance: Double, name: String): Body? {
            val ends = ends(beside.intersect(opposite)) ?: return null
            val point = valley()?.let { it - frame.z * (it dot frame.z) } ?: return null
            val inner = join(between(ends.lo, ends.base), between(ends.ro, ends.base)) ?: return null
            val label = FaceName(listOf(one.name.value, two.name.value).sorted().joinToString("|", "$name[", "]"))
            if (body.facesCalled(label).isNotEmpty()) return null
            val first = between(one, left).met()
            val second = between(two, right).met()
            val p = setback(first, point, distance).met()
            val q = setback(second, point, distance).met()
            val plane = across(point, (p + q) * 0.5, inner) ?: return null
            val firstSide = Side(one, first, ends.lo, p, ends.top)
            val secondSide = Side(two, second, ends.ro, q, ends.top)
            return Bevel(plane, ends, inner, firstSide, secondSide).made(label)
        }

        private fun across(point: Vec3, middle: Vec3, inner: Arc): Plane? {
            val low = inner.edge.curve as? Circle ?: return null
            if (!axial(low.frame) || (middle - point).length <= tolerance.linear) return null
            val normal = (middle - point).normalized()
            if ((middle dot normal) <= low.radius + tolerance.linear) return null
            return Plane(Frame.fromZ(frame.origin + middle, normal))
        }

        private fun setback(edge: Edge, point: Vec3, distance: Double): Vec3? {
            val line = edge.curve as? Line ?: return null
            if ((line.direction cross frame.z).length > tolerance.angular) return null
            val span = radial(edge.midpoint) - point
            if (span.length <= distance + tolerance.linear || (span dot point) < 0.0) return null
            return point + span.normalized() * distance
        }

        private inner class Side(val wall: Face, val outer: Edge, round: Face, at: Vec3, top: Face) {
            private val upper = top.surface as Torus
            private val lower = round.surface as Torus
            val hi = onTorus(upper, lower, at).met()
            val lo = onTorus(lower, upper, at).met()
            val high = trace(wall.surface, upper, hi, end(outer, round).met()).met()
            val low = trace(wall.surface, lower, lo, end(outer, top).met()).met()
            val rail = along(lo, hi).met()

            fun trimmed(gone: Set<Edge>) = restored(listOf(wall), gone, listOf(high, low, rail)).met()
        }

        private inner class Bevel(val plane: Plane, val ends: Ends, val inner: Arc, val front: Side, val rear: Side) {
            private val gone = (one.edges + two.edges + inner.old).toSet() - front.outer - rear.outer
            private val crown = trace(plane, ends.top.surface, front.hi, rear.hi).met()
            private val foot = trace(plane, ends.lo.surface, front.lo, rear.lo).met()

            fun made(label: FaceName): Body {
                val first = front.trimmed(gone)
                val loop = joinedLoop(listOf(first.reverseUse(front.rail).met()), listOf(crown, foot, rear.rail)).met()
                val bevel = Face(plane, true, listOf(loop), label)
                val top = restored(listOf(ends.top), gone, listOf(front.high, crown, rear.high)).met()
                val lower = restored(listOf(ends.lo, ends.ro), gone, listOf(front.low, foot, rear.low, inner.edge)).met()
                val base = restored(listOf(ends.base), gone, listOf(inner.edge)).met()
                val changes = mapOf(
                    one to listOf(first),
                    two to listOf(rear.trimmed(gone)),
                    ends.top to listOf(top),
                    ends.base to listOf(base),
                    ends.lo to listOf(lower),
                    ends.ro to emptyList(),
                )
                return carriedBody(body, changes, listOf(bevel))
            }
        }

        private fun ends(common: Set<Face>): Ends? {
            val top = common.singleOrNull { it.surface is Torus } ?: return null
            val base = common.singleOrNull { it.surface is Cone } ?: return null
            val lo = beside.singleOrNull { it !== top && it.surface is Torus } ?: return null
            val ro = opposite.singleOrNull { it !== top && it.surface is Torus } ?: return null
            if (!sameShoulder(lo, ro)) return null
            if (beside != setOf(top, base, lo, left, two)) return null
            if (opposite != setOf(top, base, ro, right, one)) return null
            val aligned = axial((top.surface as Torus).frame) && axial((base.surface as Cone).frame)
            return Ends(top, base, lo, ro).takeIf { aligned && axial((lo.surface as Torus).frame) }
        }

        private fun sameShoulder(lo: Face, ro: Face) = lo !== ro && lo.forward == ro.forward && coincident(lo, ro, tolerance)

        private fun valley(): Vec3? {
            val apex = seam ?: return null
            val rail = apex.curve as? Line ?: return null
            if ((rail.direction cross frame.z).length > tolerance.angular) return null
            val start = between(one, left) ?: return null
            val finish = between(two, right) ?: return null
            if (((start.midpoint - apex.midpoint) dot b) <= 0.0 || ((finish.midpoint - apex.midpoint) dot a) <= 0.0) return null
            return (apex.midpoint - frame.origin).takeIf { (it cross frame.z).length < rim.radius }
        }

        private fun intersection(h: Double, k: Double): Vec3? {
            val cosine = a dot b
            val det = (a cross b).let { it dot it }
            if (det <= tolerance.angular * tolerance.angular) return null
            val u = (h - k * cosine) / det
            val v = (k - h * cosine) / det
            if (u <= 0.0 || v <= 0.0) return null
            return a * u + b * v
        }

        private fun axial(other: Frame) =
            (other.z cross frame.z).length <= tolerance.angular && frame.offAxis(other.origin) <= tolerance.linear

        // A deeper notch can pass the shoulder of its tooth and enter both cones.
        private fun deepen(valley: Vec3, h: Double, ends: Ends): Body? {
            val flank = neighbours(left).singleOrNull { it !== one && it.surface is Plane } ?: return null
            val inner = ends.top.loops.singleOrNull { it.coedges.size == 1 }?.coedges?.single()?.edge ?: return null
            val lower = between(ends.lo, ends.base) ?: return null
            val roof = body.facesOn(inner).singleOrNull { it !== ends.top && it.surface is Cone } ?: return null
            val high = inner.curve as? Circle ?: return null
            val low = lower.curve as? Circle ?: return null
            if (!listOf((roof.surface as Cone).frame, high.frame, low.frame).all(::axial)) return null
            if (valley.length >= high.radius || high.radius >= low.radius || low.radius >= rim.radius) return null
            val cut = Cut(ends, flank, inner, lower, roof)
            return cut.made(valley, h, high, low)
        }

        private fun crest(flank: Face, h: Double, valley: Vec3, low: Circle): Vec3? {
            val normal = flank.normalAt(flank.edges.first().midpoint)
            if (abs(normal dot frame.z) > tolerance.angular) return null
            val limit = (flank.edges.first().midpoint - frame.origin) dot normal
            val cos = normal dot a
            val crossed = a cross normal
            val den = crossed dot crossed
            if (den <= tolerance.angular * tolerance.angular) return null
            val point = (a * (h - cos * limit) + normal * (limit - h * cos)) / den
            return point.takeIf {
                it.length > low.radius && it.length < rim.radius && ((it - valley) dot b) > 0.0 && ((valley - it) dot normal) < 0.0
            }
        }

        private inner class Cut(ends: Ends, val flank: Face, val inner: Edge, val lower: Edge, val roof: Face) {
            val top = ends.top
            val base = ends.base
            val lo = ends.lo
            val bottom = base.surface as Cone
            val above = roof.surface as Cone
            val upper = top.surface as Torus
            val below = lo.surface as Torus

            fun made(valley: Vec3, h: Double, high: Circle, low: Circle): Body? {
                // Both the cylindrical strip and its lower shoulder run between the two flanks.
                val stripEdges = 4
                if (left.edges.size != stripEdges || lo.edges.size != stripEdges) return null
                val point = crest(flank, h, valley, low) ?: return null
                val plane = one.surface as Plane
                val origin = plane.frame.origin
                val shifted = Plane(plane.frame.copy(origin = origin + a * (h - ((origin - frame.origin) dot a))))
                return Borders(shifted, valley, point, high, low).bodyWithCut()
            }

            private inner class Borders(val shifted: Plane, valley: Vec3, crest: Vec3, high: Circle, low: Circle) {
                private val bTop = end(between(two, top).met(), one).met()
                private val bBase = end(between(two, base).met(), one).met()
                private val dTop = end(between(flank, top).met(), left).met()
                private val dBase = end(lower, one).met()
                private val highA = onRing(high, valley, crest).met()
                private val highB = onRing(high, valley, radial(bTop.position)).met()
                private val lowA = onRing(low, valley, crest).met()
                private val tipHi = onTorus(upper, below, crest).met()
                private val tipLo = onTorus(below, upper, crest).met()
                private val tip = along(tipHi, tipLo).met()
                private val rootHi = onCone(above, valley).met()
                private val rootLo = onCone(bottom, valley).met()
                private val root = along(rootHi, rootLo).met()
                private val aConeHi = trace(shifted, above, rootHi, highA).met()
                private val aConeLo = trace(shifted, bottom, rootLo, lowA).met()
                private val aTorusHi = trace(shifted, upper, highA, tipHi).met()
                private val aTorusLo = trace(shifted, below, lowA, tipLo).met()
                private val bConeHi = trace(two.surface, above, rootHi, highB).met()
                private val bConeLo = trace(two.surface, bottom, rootLo, bBase).met()
                private val bTorusHi = trace(two.surface, upper, highB, bTop).met()
                private val dTorusHi = trace(flank.surface, upper, tipHi, dTop).met()
                private val dTorusLo = trace(flank.surface, below, tipLo, dBase).met()
                private val bottomArc = borders.between(low, lowA, dBase).met().edge
                private val short = borders.between(high, highA, highB).met().edge
                private val topArc = Edge(high, short.end, short.start + 2.0 * PI, short.endVertex, short.startVertex)

                fun bodyWithCut(): Body? {
                    if (lower.distanceTo(bottomArc.midpoint) > tolerance.linear) return null
                    val old = listOfNotNull(between(two, base), between(two, top), between(flank, top))
                    val removed = (one.edges + left.edges + lo.edges + inner + old).toSet()
                    val bFace = restored(listOf(two), removed, listOf(root, bConeHi, bConeLo, bTorusHi)).met()
                    val dFace = restored(listOf(flank), removed, listOf(tip, dTorusHi, dTorusLo)).met()
                    val aFresh = restored(
                        listOf(one),
                        removed,
                        listOf(root, aConeHi, aTorusHi, tip, aTorusLo, aConeLo),
                        bFace.reverseUse(root),
                    ).met()
                    val newWall = Face(shifted, one.forward, aFresh.loops, one.name, one.origins)
                    val lowFace = restored(
                        listOf(lo),
                        removed,
                        listOf(bottomArc, aTorusLo, dTorusLo),
                        dFace.reverseUse(dTorusLo),
                    ).met()
                    val highFace = restored(listOf(top), removed, listOf(topArc, dTorusHi, bTorusHi, aTorusHi)).met()
                    val downFace = restored(listOf(base), removed, listOf(bottomArc, bConeLo, aConeLo)).met()
                    val roofFace = restored(
                        listOf(roof),
                        removed,
                        listOf(topArc, aConeHi, bConeHi),
                        newWall.reverseUse(aConeHi),
                    ).met()
                    val changes = mapOf(
                        one to listOf(newWall),
                        two to listOf(bFace),
                        flank to listOf(dFace),
                        base to listOf(downFace),
                        top to listOf(highFace),
                        roof to listOf(roofFace),
                        left to emptyList(),
                        lo to listOf(lowFace),
                    )
                    return carriedBody(body, changes, emptyList())
                }
            }
        }

        private fun <T : Any> T?.met(): T = this ?: fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "the faces of the rim do not meet along the moved notch",
            faces = listOf(one.name, two.name),
        )

        private fun Face.reverseUse(edge: Edge) = loops.flatMap { it.coedges }.singleOrNull { it.edge === edge }?.reversed()

        private fun trace(first: Surface, second: Surface, from: Vertex, to: Vertex): Edge? {
            val curve = borders.crossing(first, second, from, to) ?: return null
            return borders.between(curve, from, to)?.edge
        }

        private fun along(from: Vertex, to: Vertex): Edge? {
            val span = to.position - from.position
            if (span.length <= tolerance.linear || (span cross frame.z).length > tolerance.linear) return null
            return Edge(Line(from.position, span.normalized()), 0.0, span.length, from, to)
        }

        private fun radial(point: Vec3): Vec3 {
            val d = point - frame.origin
            return d - frame.z * (d dot frame.z)
        }

        private fun onCone(surface: Cone, at: Vec3): Vertex? {
            if (abs(surface.slope) <= tolerance.angular) return null
            val center = surface.frame.origin + surface.frame.z * ((at.length - surface.radius) / surface.slope)
            return Vertex(center + at)
        }

        private fun onTorus(torus: Torus, other: Torus, at: Vec3): Vertex? {
            val outward = (torus.frame.origin - other.frame.origin) dot frame.z
            val x = at.length - torus.major
            if (abs(x) >= torus.minor || abs(outward) <= tolerance.linear) return null
            val h = sign(outward) * sqrt(torus.minor * torus.minor - x * x)
            return Vertex(torus.frame.origin + frame.z * h + at)
        }

        private fun onRing(circle: Circle, from: Vec3, to: Vec3): Vertex? {
            if (from.length >= circle.radius || to.length <= circle.radius) return null
            val way = (to - from).normalized()
            val start = from dot way
            val d = sqrt(circle.radius * circle.radius - (from dot from) + start * start) - start
            return Vertex(circle.frame.origin + from + way * d)
        }

        // The two flanks meet outside the rim. Join both portions of each broken circle.
        private fun close(top: Face, base: Face, lo: Face, ro: Face): Body? {
            val outer = join(between(left, top), between(right, top)) ?: return null
            val mid = join(between(left, lo), between(right, ro)) ?: return null
            val inner = join(between(lo, base), between(ro, base)) ?: return null
            val gone = sides.flatMapTo(LinkedHashSet()) { it.edges } + outer.old + mid.old + inner.old
            val changes = mapOf(
                one to emptyList(),
                two to emptyList(),
                left to listOf(restored(listOf(left, right), gone, listOf(outer.edge, mid.edge)).met()),
                right to emptyList(),
                lo to listOf(restored(listOf(lo, ro), gone, listOf(mid.edge, inner.edge)).met()),
                ro to emptyList(),
                top to listOf(restored(listOf(top), gone, listOf(outer.edge)).met()),
                base to listOf(restored(listOf(base), gone, listOf(inner.edge)).met()),
            )
            return carriedBody(body, changes, emptyList())
        }

        private fun join(a: Edge?, b: Edge?): Arc? {
            if (a == null || b == null) return null
            val circle = a.curve as? Circle ?: return null
            val second = b.curve as? Circle ?: return null
            if (
                abs(second.radius - circle.radius) > tolerance.linear ||
                second.frame.origin.distanceTo(circle.frame.origin) > tolerance.linear ||
                (circle.frame.z cross frame.z).length > tolerance.angular
            ) {
                return null
            }
            val atA = end(a, one) ?: return null
            val atB = end(b, two) ?: return null
            val whole = borders.between(circle, atA, atB)?.edge ?: return null
            if (whole.distanceTo(a.midpoint) > tolerance.linear || whole.distanceTo(b.midpoint) > tolerance.linear) return null
            return Arc(listOf(a, b), whole)
        }
    }

    private class Arc(val old: List<Edge>, val edge: Edge)

    private fun end(edge: Edge, beside: Face): Vertex? = listOf(edge.startVertex, edge.endVertex).singleOrNull { v ->
        body.edgesEnding(v).none { it in beside.edges }
    }

    private fun restored(faces: List<Face>, gone: Set<Edge>, added: List<Edge>, seed: Coedge? = null): Face? {
        val all = faces.flatMap { it.loops }
        val (kept, touched) = all.partition { loop -> loop.coedges.none { it.edge in gone } }
        if (touched.isEmpty()) return null
        val retained = listOfNotNull(seed) + touched.flatMap { it.coedges }.filterNot { it.edge in gone }
        val joined = joinedLoop(retained, added.filterNot { it === seed?.edge }) ?: return null
        val first = faces.first()
        val loops = all.mapNotNull { loop ->
            when {
                loop === touched.first() -> joined
                loop in kept -> loop
                else -> null
            }
        }
        return Face(first.surface, first.forward, loops, first.name, faces.flatMapTo(LinkedHashSet()) { it.origins })
    }

    private fun joinedLoop(retained: List<Coedge>, added: List<Edge>): Loop? {
        val start = retained.firstOrNull() ?: return null
        val next = retained.associateBy { it.startVertex }
        if (next.size != retained.size) return null
        val out = ArrayList<Coedge>()
        val pending = added.toMutableSet()
        val expected = retained.size + pending.size
        var at = start.startVertex
        do {
            val use = next[at] ?: following(pending, at) ?: return null
            out += use
            at = use.endVertex
        } while (at !== start.startVertex && out.size <= expected)
        return if (pending.isEmpty() && out.size == expected) Loop(out) else null
    }

    private fun following(pending: MutableSet<Edge>, at: Vertex): Coedge? =
        pending.singleOrNull { it.startVertex === at || it.endVertex === at }?.let {
            pending.remove(it)
            Coedge(it, it.startVertex === at)
        }
}
