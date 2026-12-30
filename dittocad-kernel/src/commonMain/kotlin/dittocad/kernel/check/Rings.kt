package dittocad.kernel.check

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.anyFaceMeeting
import dittocad.kernel.topology.box
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.locate
import kotlin.concurrent.Volatile
import kotlin.math.PI

/**
 * Where two faces of one shell, both turned about one axis, cross each other along a ring that lies inside both: a
 * shell passing through itself with no edge passing through a face ([Piercings] finds those). A turned wall folded
 * back on itself does so, as the side of a shell made thicker than a bend it follows turns inside out past the bend's
 * centre and runs back across the wall it came from, in a loop closed by the faces between. Rings where faces not
 * turned about one axis cross are not found here. Where [fresh] faces are given, in the body's order, only pairs holding one are asked.
 * A ring one of [before], the solids the body was made from, crosses along on the same surfaces is carried over.
 */
internal class Rings(private val tolerance: Tolerance) {
    /** Two faces, [faces], crossing along a ring inside both, through the points [at]. */
    class Ring(val at: List<Vec3>, val faces: Pair<Face, Face>)

    /** The first ring along which two faces of one shell of [body] cross inside both; null where none does. */
    fun of(body: Body, fresh: List<Face>? = null, before: List<Body> = emptyList()): Ring? {
        val shellOf = shellsOf(body, fresh)
        // Each face's axis found once, never again for each pair it is asked in.
        val axes = LinkedHashMap<Face, Axis?>()
        val axis = { face: Face -> axes.getOrPut(face) { axisOf(face.surface) } }
        val pairs = if (fresh == null) {
            turnedPairs(body.faces.filter { axis(it) != null })
        } else {
            // The fresh faces in the body's order, each with the turned faces its box meets in that order, as the boxes
            // of every pair would give them.
            val order = body.inBodyOrder
            fresh.asSequence().filter { axis(it) != null }.flatMap { a ->
                body.facesMeeting(a.box, tolerance.linear).asSequence().filter { it !== a && axis(it) != null }
                    .map { b -> if (order.compare(a, b) < 0) a to b else b to a }
            }.distinct()
        }
        val across by lazy(LazyThreadSafetyMode.NONE) { body.facesOf }
        // Whether two faces share an edge, asked of the edges of the one with fewer: a plate's face of many holes is not
        // gone over for each hole's wall it is paired with.
        val apart = { a: Face, b: Face ->
            RingsWork.adjacencyChecks++
            val (fewer, other) = if (a.edges.size <= b.edges.size) a to b else b to a
            fewer.edges.none { edge -> across[edge]?.any { it === other } == true }
        }
        return pairs
            .filter { (a, b) -> (shellOf == null || shellOf(a) == shellOf(b)) && coaxial(checkNotNull(axis(a)), checkNotNull(axis(b))) }
            .filter { (a, b) -> apart(a, b) }
            .firstNotNullOfOrNull { pair ->
                ringOf(pair)?.let { Ring(it, pair) }?.takeUnless { ring -> before.any { crossedIn(it, ring) } }
            }
    }

    // One BoxTree walk emitting each unordered overlapping pair i < j once, in body-index order.
    private fun turnedPairs(turned: List<Face>): Sequence<Pair<Face, Face>> {
        if (turned.size < 2) return emptySequence()
        val tree = BoxTree(turned.map(Face::box))
        val hits = ArrayList<Pair<Int, Int>>()
        tree.overlapping(tree, tolerance.linear) { a, b ->
            if (a < b) hits.add(a to b)
            false
        }
        hits.sortWith(compareBy({ it.first }, { it.second }))
        return hits.asSequence().map { (a, b) -> turned[a] to turned[b] }
    }

    /** Whether [solid] holds faces on the surfaces of [ring]'s two, both reaching a point of it. */
    private fun crossedIn(solid: Body, ring: Ring): Boolean {
        val at = ring.at.first()
        val point = Aabb(at, at)
        val margin = maxOf(tolerance.linear, solid.strayMost)
        return ring.faces.toList().all { face ->
            solid.anyFaceMeeting(point, margin) { it.surface === face.surface && it.locate(at, tolerance) != Containment.OUTSIDE }
        }
    }

    /** The points of a ring the surfaces of [faces] cross along that lies inside both faces; null where none does. */
    private fun ringOf(faces: Pair<Face, Face>): List<Vec3>? {
        val (a, b) = faces
        val met = intersect(a.surface, b.surface, tolerance) as? SurfaceIntersection.Curves ?: return null
        return met.curves.filterIsInstance<Circle>().filterNot { it in met.touching }
            .map { circle -> List(SAMPLES) { circle.point(2 * PI * it / SAMPLES) } }
            .firstOrNull { points ->
                points.all { p -> a.locate(p, tolerance) == Containment.INSIDE && b.locate(p, tolerance) == Containment.INSIDE }
            }
    }

    /** Whether [first] and [second] are turned about one axis: a plane square to it, a ball's centre on it; two balls always are. */
    private fun coaxial(first: Axis, second: Axis): Boolean = one(first, second) || one(second, first)

    /** Whether [y] is turned about [x]: on it, along it or square to it as its kind asks. */
    private fun one(x: Axis, y: Axis): Boolean = when {
        x is Axis.Line && y is Axis.Line -> parallel(x.way, y.way) && on(x, y.through)
        x is Axis.Line && y is Axis.Centre -> on(x, y.at)
        x is Axis.Line && y is Axis.Square -> parallel(x.way, y.way)
        x is Axis.Centre -> y !is Axis.Line
        else -> false
    }

    private fun on(line: Axis.Line, p: Vec3): Boolean = ((p - line.through) cross line.way).length <= tolerance.linear

    private fun parallel(x: Vec3, y: Vec3): Boolean = (x cross y).length <= tolerance.angular

    /** What a surface is turned about: a line, a ball's centre (any line through it), or any line square to a plane. */
    private sealed interface Axis {
        class Line(val through: Vec3, val way: Vec3) : Axis

        class Centre(val at: Vec3) : Axis

        class Square(val way: Vec3) : Axis
    }

    private fun axisOf(surface: Surface): Axis? = when (surface) {
        is Cylinder -> Axis.Line(surface.frame.origin, surface.frame.z)
        is Cone -> Axis.Line(surface.frame.origin, surface.frame.z)
        is Torus -> Axis.Line(surface.frame.origin, surface.frame.z)
        is Sphere -> Axis.Centre(surface.frame.origin)
        is Plane -> Axis.Square(surface.frame.z)
        else -> null
    }

    private companion object {
        /** At how many points round a ring it is asked to lie inside both faces. */
        const val SAMPLES = 16
    }
}

/** Counted edge-adjacency checks in [Rings] for non-coaxial filtering scale tests. */
internal object RingsWork {
    @Volatile
    var adjacencyChecks = 0L
}
