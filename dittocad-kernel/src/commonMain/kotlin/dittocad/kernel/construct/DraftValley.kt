package dittocad.kernel.construct

import dittocad.kernel.blend.closedLoop
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.BevelledValley.Border
import dittocad.kernel.construct.BevelledValley.Bounds
import dittocad.kernel.construct.BevelledValley.Corner
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.math.sqrt

// At a valley's four corners, the draft determines which surrounding bevels reach across its ends.
internal class DraftValley(private val body: Body, asked: Tolerance, private val adjacent: (Edge) -> List<Face> = body::facesOn) {
    private val fit by lazy { asked.over(body) }
    private val borders by lazy { RoundBorders(fit) }

    fun drafted(strip: Face, angle: Double, neutral: Frame): Body? {
        val shaft = strip.surface as? Cylinder ?: return null
        if (!strip.forward) return null
        val valley = BevelledValley(strip, shaft, fit, adjacent)
        val bounds = valley.bounds() ?: return null
        return drafted(valley, bounds, angle, neutral)
    }

    private fun drafted(valley: BevelledValley, bounds: Bounds, angle: Double, neutral: Frame): Body? {
        val hinge = bounds.around.singleOrNull { it.owner.surface.coincidesWith(Plane(neutral), fit, it.edge.midpoint) } ?: return null
        val strip = valley.strip
        return outcomeOf {
            val move = DraftMove(setOf(strip.name), angle, neutral, fit)
            if (!move.forwardOf(strip)) return@outcomeOf null
            Valley(valley, bounds, move.surfaceOf(strip)).built(hinge)
        }.orNull()
    }

    private fun Edge.touches(point: Vertex) = startVertex === point || endVertex === point

    private class Cut(val end: Border, val side: Border, corner: Corner, val lifted: Vertex, val beyond: Beyond? = null) {
        val bevel = corner.bevel
        val old = corner.start
        val seam = corner.edge
        val tip = beyond?.kept ?: corner.tip
    }

    private class Beyond(val ridge: Shortened, val wall: Face, val seam: Edge, val extra: Edge, val kept: Vertex)

    private class Shortened(val post: Edge, val peak: Vertex, val short: Edge)

    private inner class Valley(val valley: BevelledValley, val bounds: Bounds, val shape: Surface) {
        private val strip = valley.strip
        private val shaft = valley.shaft
        private val axis = shaft.frame.z

        fun built(hinge: Border): Body? {
            val cuts = (bounds.ends - hinge).flatMap { end ->
                (bounds.sides - hinge).map { side -> cut(end, side) ?: return null }
            }
            return Changed(cuts).body()
        }

        private fun cut(end: Border, side: Border): Cut? {
            val source = valley.corner(end, side) ?: return null
            val cone = source.bevel.surface as Cone
            val inward = if (cone.slope > 0) cone.frame.z else -cone.frame.z
            val origin = (end.edge.curve as Circle).frame.origin
            val radial = source.start.position - origin
            val away = source.tip.position - source.start.position
            val transverse = away - inward * (away dot inward)
            val direction = transverse.normalized()
            val length = travel(source.start.position, direction, radial, inward, abs(cone.slope)) ?: return null
            if (length <= fit.linear || !length.isFinite()) return null
            val radius = (radial + direction * length).length
            val inset = inward * ((radius - shaft.radius) / abs(cone.slope))
            return if (length < transverse.length - fit.linear) {
                val point = source.start.position + direction * length + inset
                Cut(end, side, source, Vertex(point))
            } else {
                Across(source, end, side).lift(origin + inset, radius)
            }
        }

        private inner class Across(val source: Corner, val end: Border, val side: Border) {
            fun lift(centre: Vec3, radius: Double): Cut? {
                val target = shape as? Cone ?: return null
                val ridge = side.ridge ?: return null
                val other = adjacent(ridge).singleOrNull { it !== side.owner } ?: return null
                val edge = source.bevel.edges.singleOrNull { it !== source.edge && it.touches(source.tip) } ?: return null
                val plane = other.surface as? Plane ?: return null
                if (other !in adjacent(edge) || abs(plane.frame.z dot axis) > fit.angular || !valley.quadrilateral(other)) return null
                val kept = if (edge.startVertex === source.tip) edge.endVertex else edge.startVertex
                val point = extended(kept, centre, radius) ?: return null
                return shortened(target, ridge, Border(edge, other), kept, point)?.let { Cut(end, side, source, point, it) }
            }

            private fun shortened(target: Cone, ridge: Edge, wall: Border, kept: Vertex, point: Vertex): Beyond? {
                val peak = through(target, ridge) ?: return null
                val low = if (ridge.startVertex === source.tip) ridge.endVertex else ridge.startVertex
                val short = borders.between(ridge.curve, low, peak)?.edge ?: return null
                val extra = crossing(wall.owner.surface, target, peak, point) ?: return null
                return Beyond(Shortened(ridge, peak, short), wall.owner, wall.edge, extra, kept)
            }

            private fun extended(kept: Vertex, centre: Vec3, radius: Double): Vertex? {
                val displacement = source.tip.position - kept.position
                val across = (displacement - axis * (axis dot displacement)).normalized()
                val base = source.tip.position - centre
                val radial = base - axis * (base dot axis)
                val difference = (radius - radial.length) * (radius + radial.length)
                val along = across dot radial
                if (difference <= 0.0 || along <= fit.linear) return null
                val length = difference / (along + sqrt(along * along + difference))
                return Vertex(centre + radial + across * length)
            }

            private fun through(target: Cone, ridge: Edge): Vertex? {
                val a = ridge.startVertex.position
                val b = ridge.endVertex.position
                val x = target.signedDistance(a)
                val y = target.signedDistance(b)
                if (x * y >= 0.0 || minOf(abs(x), abs(y)) <= fit.linear) return null
                return Vertex(a + (b - a) * (x / (x - y)))
            }
        }

        private fun travel(start: Vec3, direction: Vec3, radial: Vec3, inward: Vec3, rate: Double): Double? = when (shape) {
            is Plane -> {
                val across = direction dot shape.frame.z
                if (abs(across) <= fit.angular) null else -shape.signedDistance(start) / across
            }
            is Cone -> {
                val growth = shape.slope * ((start - shape.frame.origin) dot shape.frame.z)
                val depth = growth / (rate - shape.slope * (inward dot shape.frame.z))
                val rise = rate * depth
                val delta = rise * (2 * shaft.radius + rise)
                val along = direction dot radial
                if (rise > fit.linear) delta / (along + sqrt(along * along + delta)) else null
            }
            else -> null
        }

        private fun crossing(a: Surface, b: Surface, start: Vertex, finish: Vertex) =
            borders.crossing(a, b, start, finish)?.let { borders.between(it, start, finish)?.edge }

        private fun rim(edge: Edge, start: Vertex, finish: Vertex): Edge? {
            val new = shape as? Cone ?: return null
            val circle = edge.curve as Circle
            val origin = circle.frame.origin + axis * ((start.position - circle.frame.origin) dot axis)
            val next = Circle(circle.frame.copy(origin = origin), new.frame.offAxis(start.position))
            return borders.between(next, start, finish)?.edge
        }

        private inner class Changed(val cuts: List<Cut>) {
            private val stations = cuts.associate { it.old to it.lifted }

            private fun outline(part: Border): Edge? {
                val edge = part.edge
                val a = cornerFor(part, edge.startVertex)
                val b = cornerFor(part, edge.endVertex)
                if (edge.startVertex === a && edge.endVertex === b) return edge
                return when {
                    part in bounds.ends && shape is Cone -> rim(edge, a, b)
                    part in bounds.ends -> crossing(shape, cuts.first { it.end === part }.bevel.surface, a, b)
                    shape is Cone -> crossing(shape, part.owner.surface, a, b)
                    else -> line(a, b)
                }
            }

            private fun cornerFor(part: Border, point: Vertex): Vertex {
                val crossing = cuts.singleOrNull { it.side === part && it.old === point }?.beyond
                return crossing?.ridge?.peak ?: stations[point] ?: point
            }

            private fun walls(side: Border, cuts: List<Cut>, contacts: Map<Cut, Edge>, edge: Edge): List<Pair<Face, List<Face>>> {
                val old = side.owner
                val removed = cuts.map { it.seam } + side.edge
                val over = cuts.singleOrNull()?.beyond
                if (over == null) {
                    val next = old.edges - removed.toSet() + cuts.map(contacts::getValue) + edge
                    return listOf(old to listOf(replaced(old, next)))
                }
                val ridge = over.ridge
                val flank = old.edges - removed.toSet() - ridge.post + ridge.short + edge
                val extension = over.wall.edges - ridge.post - over.seam + ridge.short + over.extra + contacts.getValue(cuts.single())
                return listOf(old to listOf(replaced(old, flank)), over.wall to listOf(replaced(over.wall, extension)))
            }

            private fun line(a: Vertex, b: Vertex): Edge {
                val vector = b.position - a.position
                return Edge(Line(a.position, vector.normalized()), 0.0, vector.length, a, b)
            }

            fun body(): Body? {
                val outline = bounds.around.associateWith { outline(it) ?: return null }
                val contacts = cuts.associateWith {
                    val owner = it.beyond?.wall ?: it.side.owner
                    crossing(it.bevel.surface, owner.surface, it.lifted, it.tip) ?: return null
                }
                return assembled(outline, contacts)
            }

            private fun assembled(outline: Map<Border, Edge>, contacts: Map<Cut, Edge>): Body? {
                val walls = cuts.groupBy { it.side }.flatMap { (side, adjacent) ->
                    walls(side, adjacent, contacts, outline.getValue(side))
                }
                val ends = cuts.groupBy { it.end }.flatMap { (end, adjacent) ->
                    joined(adjacent, contacts, end, outline.getValue(end)) ?: return null
                }
                val boundary = outline.values.toList() + cuts.mapNotNull { it.beyond?.extra }
                val band = Face(shape, true, listOf(closedLoop(boundary, shape, true)), strip.name, strip.origins)
                val changes = walls + ends
                if (changes.map { it.first }.toSet().size != changes.size) return null
                val changed = changes.toMap() + (strip to listOf(band))
                val made = carriedBody(this@DraftValley.body, changed, emptyList())
                return made.takeIf { BodyCheck.soundSince(it, listOf(this@DraftValley.body), fit) }
            }

            private fun replaced(old: Face, next: List<Edge>, across: List<Face> = listOf(old)): Face {
                val loop = closedLoop(next, old.surface, old.forward)
                val names = across.flatMapTo(mutableSetOf()) { it.origins }
                return Face(old.surface, old.forward, listOf(loop), old.name, names)
            }

            private fun joined(adjacent: List<Cut>, contacts: Map<Cut, Edge>, end: Border, trim: Edge): List<Pair<Face, List<Face>>>? {
                if (adjacent.size == 2) {
                    val a = adjacent.first()
                    val b = adjacent.last()
                    if (!valley.ordered(end, a.old, b.old, a.lifted, b.lifted)) return null
                }
                val borders = adjacent.map { it.bevel }
                val first = borders.first()
                if (borders.any { !first.surface.coincidesWith(it.surface, fit, end.edge.midpoint) }) return null
                val kept = adjacent.flatMap { it.bevel.edges - listOfNotNull(it.seam, it.beyond?.seam).toSet() }
                val next = kept + adjacent.map(contacts::getValue) + end.edge + trim
                val part = replaced(first, next, borders)
                return listOf(first to listOf(part)) + borders.drop(1).map { it to emptyList() }
            }
        }
    }
}
