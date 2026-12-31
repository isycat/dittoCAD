package dittocad.kernel

import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.boundedArea
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.EasedSpine
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import kotlin.math.abs

/**
 * What the operations promise about the shape they make, measured on it: a closed, valid body can still be another shape
 * than the one asked for. Each check lists the promises broken, with the place and by how much, and nothing where all
 * are kept. The points measured are those of the mesh the screen draws and the middles of its triangles.
 */
internal object Promises {
    /** How far a shape may lie from the exact one, in mm. */
    const val EXACT = 1e-4

    private const val FLAT_END = ".end"
    private const val FINE = 0.01
    private const val COARSE = 0.1
    private const val LEAN = 0.1
    private const val NEAR = 1e-3

    /**
     * [made] is [before] with fillets of [radii]: one on an outside edge only takes away and one on an inside edge only
     * adds, and at every point of a fillet's face a ball of its radius touches both faces it rounds and passes neither.
     * A face is measured against the faces its own name says it lies between. Where fillets of different radii share a
     * face of a corner, no one ball fits it, and only the first promise is asked of it, as of the flat face a fillet stops on.
     */
    fun ofFillet(before: Body, made: Body, radii: Map<Edge, Double>): List<String> =
        ofBlend(before, made, radii.keys.toList()) { on, sign, p, face ->
            val radius = on.mapNotNull { radii[it] }.distinct().singleOrNull()
            if (radius == null || face.name.value.endsWith(FLAT_END)) return@ofBlend null
            val faces = on.flatMap { before.facesOn(it) }.distinct()
            val centre = p - face.normalAt(p) * (radius * sign)
            val off = faces.minOf { depth(it, centre, sign) } - radius
            if (abs(off) > EXACT) "a ball of $radius mm lies $off mm off the faces it rounds" else null
        }

    /** [made] is [before] with its [edges] blended: on outside edges nothing is added, on inside ones nothing taken away. */
    fun ofBlend(
        before: Body,
        made: Body,
        edges: List<Edge>,
        also: (on: List<Edge>, sign: Int, p: Vec3, face: Face) -> String? = { _, _, _, _ -> null },
    ): List<String> {
        val signs = edges.associateWith { if (outside(before, it)) 1 else -1 }
        val old = before.faces.mapTo(LinkedHashSet()) { it.name }
        return points(made) { it.name !in old }.mapNotNull { (face, points) ->
            val between = namedIn(face, before)
            val on = edges.filter { edge -> before.facesOn(edge).let { it.isNotEmpty() && between.containsAll(it) } }
            val sign = on.ifEmpty { edges }.map(signs::getValue).distinct().singleOrNull() ?: return@mapNotNull null
            points.firstNotNullOfOrNull { p ->
                val wrong = if (sign > 0) Containment.OUTSIDE else Containment.INSIDE
                val gone = if (before.locate(p, Tolerance.DEFAULT) == wrong) distance(before, p) else 0.0
                val what = if (gone > EXACT) {
                    if (sign > 0) "stands $gone mm out of the solid" else "lies $gone mm inside the solid"
                } else if (on.isEmpty()) {
                    null
                } else {
                    also(on, sign, p, face)
                }
                what?.let { "${face.name.value} at $p: $it" }
            }
        }
    }

    /** [made] is [before] with only the size of [changed] another: no new face, and every face not beside them as large as it was. */
    fun onlyChanged(before: Body, made: Body, changed: Set<FaceName>): List<String> {
        val held = before.faces.associateBy { it.name }
        val beside = before.faces.filter {
            it.name in changed
        }.flatMap { face -> face.edges.flatMap { before.facesOn(it) } }.map { it.name }.toSet()
        val added = made.faces.filter { it.name !in held }.map { "${it.name.value} is new" }
        val gone = held.keys.filter { name -> name !in changed && made.faceCalled(name) == null }.map { "${it.value} is gone" }
        val other = made.faces.filter { it.name in held && it.name !in beside }.mapNotNull { face ->
            val by = face.boundedArea() - held.getValue(face.name).boundedArea()
            if (abs(by) > EXACT) "${face.name.value} is $by mm² larger" else null
        }
        return added + gone + other
    }

    // A normal can meet the continued wall above the rim, but no trimmed face may be closer.
    fun ofWall(made: Body, outer: List<Face>, thickness: Double, wall: (Face) -> Surface?): List<String> =
        points(made, COARSE) { wall(it) != null }.mapNotNull { (face, points) ->
            val surface = checkNotNull(wall(face))
            val (p, width) = points.map { p ->
                val normal = p.distanceTo(surface.point(surface.parameters(p)))
                val clearance = outer.minOf { distance(it, p) }
                p to if (clearance < thickness - EXACT) clearance else normal
            }.maxBy { abs(it.second - thickness) }
            if (abs(width - thickness) > EXACT) "the wall is $width mm at $p on ${face.name.value}" else null
        }

    /**
     * The faces of [made] that [before] doesn't have and that no one exact shape gives: a free-form patch, or a canal whose
     * ball eases from one size or path to another. Each is a choice of ours, so it belongs only where no single plane,
     * cylinder, cone, ball, ring or canal of one radius fits.
     */
    fun blended(before: Body, made: Body): List<String> {
        val old = before.faces.mapTo(LinkedHashSet()) { it.name }
        return made.faces.filter { it.name !in old && !isExact(it.surface) }.map { "${it.name.value} is a ${it.surface::class.simpleName}" }
    }

    private fun isExact(surface: Surface): Boolean = when (surface) {
        is Plane, is Cylinder, is Cone, is Sphere, is Torus, is Ruled -> true
        is Pipe -> !surface.varies && surface.spine !is EasedSpine && surface.spine !is BSplineCurve
        else -> false
    }

    /** [one] and [other] are the same shape however it was asked for: both refused, or as many faces and as much volume. */
    fun same(one: Body?, other: Body?, what: String): List<String> {
        if (one == null ||
            other == null
        ) {
            return if (one == other) emptyList() else listOf("$what is ${if (other == null) "refused" else "made"}")
        }
        val by = MassProperties.of(other).volume - MassProperties.of(one).volume
        return listOfNotNull(
            "$what differs by $by mm³".takeIf { abs(by) > EXACT },
            "$what has ${other.faces.size} faces, not ${one.faces.size}".takeIf { one.faces.size != other.faces.size },
        )
    }

    /** Whether the solid lies within the corner of [edge]'s two faces, so that a blend of it takes away. */
    fun outside(body: Body, edge: Edge): Boolean {
        val at = edge.midpoint
        val (one, other) = body.facesOn(edge).map { it.normalAt(at) }.also { if (it.size < 2) return true }
        val turn = one dot other
        // Out along the one face's normal, leaning just enough to lie behind the other's plane.
        val beside = one - other * (turn + LEAN * (1.0 - turn * turn))
        return body.locate(at + beside * NEAR, Tolerance.DEFAULT) == Containment.OUTSIDE
    }

    private fun namedIn(face: Face, body: Body): Set<Face> {
        val names = face.name.value.substringAfter('[', "").substringBeforeLast(']').split('|').toSet()
        return body.faces.filterTo(LinkedHashSet()) { it.name.value in names }
    }

    private fun points(body: Body, chord: Double = FINE, which: (Face) -> Boolean): List<Pair<Face, List<Vec3>>> =
        Tessellator(chord).mesh(body).orThrow().faces.filter { which(it.face) }.map { mesh ->
            val middles = (mesh.triangles.indices step 3).map { t ->
                val flat = (0..2).fold(Vec3.ZERO) { sum, k -> sum + mesh.positions[mesh.triangles[t + k]] } / 3.0
                mesh.face.surface.let { it.point(it.parameters(flat)) }
            }
            mesh.face to mesh.positions + middles
        }

    /** How deep [p] lies behind [face], on the solid's side for [sign] 1 and out of it for -1; a flat face is taken as its whole plane. */
    private fun depth(face: Face, p: Vec3, sign: Int): Double {
        if (face.surface !is Plane) return distance(face, p)
        val on = face.edges.first().midpoint
        return ((on - p) dot face.normalAt(on)) * sign
    }

    private fun distance(body: Body, p: Vec3): Double = body.faces.minOf { distance(it, p) }

    /** From [p] to [face]: to the nearest of its edges, or of the feet of [p] on its surface that lie in it. */
    private fun distance(face: Face, p: Vec3): Double {
        val surface = face.surface
        val feet = buildList {
            add(surface.point(surface.parameters(p)))
            if (surface is Cylinder) {
                val along = surface.frame.origin + surface.frame.z * ((p - surface.frame.origin) dot surface.frame.z)
                if (p.distanceTo(along) > Tolerance.DEFAULT.linear) add(along - (p - along).normalized() * surface.radius)
            }
        }
        val within = feet.filter { face.locate(it, Tolerance.DEFAULT) != Containment.OUTSIDE }.minOfOrNull { it.distanceTo(p) }
        return minOf(within ?: Double.POSITIVE_INFINITY, face.edges.minOf { it.distanceTo(p) })
    }
}
