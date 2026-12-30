package dittocad.kernel.blend

import dittocad.kernel.construct.SurfaceMove
import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.localUses
import kotlin.math.abs

// One run of straight fillets and circular bends, with their original walls and the ends of the completed cut.
internal class ChainRails(private val from: Body, private val full: Body, private val bands: Map<Edge, Face>, private val fit: Tolerance) {
    private class Track(val surface: Surface, val rails: List<Curve>)

    private val surfaces = mutableMapOf<Face, Surface>()
    private val curves = mutableMapOf<Edge, Curve>()
    private val ends = mutableMapOf<Vertex, Vec3>()

    fun forRadius(first: Double, radius: Double): SurfaceMove? = tried {
        if (!bands.all { (edge, band) -> roll(edge, band, first, radius) }) return@tried null
        val joints = curves.keys.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
        if (surfaces.none { it.value is Torus } || !surfaces.keys.all { meet(it, radius) }) return@tried null
        if (!joints.all { it in ends } || !curves.all { (edge, curve) -> reaches(edge, curve) }) return@tried null
        Following(surfaces, curves, ends, radius - first)
    }

    private fun roll(edge: Edge, band: Face, first: Double, radius: Double): Boolean = tried {
        val was = track(edge, first) ?: return@tried false
        val next = track(edge, radius) ?: return@tried false
        if (was.surface::class != band.surface::class || next.surface::class != band.surface::class) return@tried false
        val rails = band.edges.mapNotNull { e ->
            val index = was.rails.indexOfFirst { it.coincidesWith(e.curve, fit) }
            if (index < 0) return@mapNotNull null
            val side = full.facesOn(e).singleOrNull { it !== band } ?: return@tried false
            if (!smoothAlong(e, band, side, fit)) return@tried false
            curves[e] = oriented(e.curve, next.rails[index]) ?: return@tried false
            index
        }
        surfaces[band] = next.surface
        rails.size == 2 && rails.distinct().size == rails.size
    } == true

    private fun oriented(was: Curve, now: Curve): Curve? = when {
        was is Circle && now is Circle -> Circle(Frame(now.frame.origin, was.frame.x, was.frame.y), now.radius)
        was is Line && now is Line -> Line(now.origin, if ((was.direction dot now.direction) > 0) now.direction else -now.direction)
        else -> null
    }

    private fun track(edge: Edge, radius: Double): Track? {
        val uses = from.localUses(edge).takeIf { it.isNotEmpty() } ?: return null
        val size = Section.Round(radius, radius, BlendCorner.TOOL_ACCURATE)
        return when {
            edge.curve is Line && uses.all { it.first.surface is Plane } -> {
                val sweep = Sweep(edge, uses.single { it.second.forward }.first, uses.single { !it.second.forward }.first, size, fit)
                Track(sweep.surface, uses.map { sweep.contact(it.first) })
            }
            edge.curve is Circle && Rim.fits(edge, uses, fit) -> {
                val rim = Rim(edge, uses, size, "", fit)
                if (rim.closesToApex || rim.swallows) null else Track(rim.surface, listOf(rim.planeCircle, rim.wallCircle))
            }
            else -> null
        }
    }

    private fun meet(band: Face, radius: Double): Boolean {
        val cross = band.edges.filter { it !in curves || full.facesOn(it).all(surfaces::containsKey) }
        return cross.size == 2 && cross.all { e ->
            val other = full.facesOn(e).singleOrNull { it !== band } ?: return false
            if (other in surfaces) joint(band, other, e, radius) else cap(band, other, e)
        }
    }

    private fun joint(a: Face, b: Face, e: Edge, radius: Double): Boolean = tried {
        if (e in curves) return@tried true
        val sides = listOf(surfaces.getValue(a), surfaces.getValue(b))
        val cylinder = sides.filterIsInstance<Cylinder>().singleOrNull() ?: return@tried false
        if (sides.none { it is Torus } || !smoothAlong(e, a, b, fit)) return@tried false
        val arc = e.curve as? Circle ?: return@tried false
        val axis = Line(cylinder.frame.origin, cylinder.frame.z)
        if ((axis.direction cross arc.frame.z).length > fit.angular) return@tried false
        val center = axis.point(axis.parameter(arc.frame.origin))
        val moved = Circle(Frame(center, arc.frame.x, arc.frame.y), radius)
        curves[e] = moved
        listOf(e.startVertex, e.endVertex).all { v -> place(v, moved.point(arc.parameter(v.position))) }
    } == true

    private fun cap(band: Face, cap: Face, edge: Edge): Boolean {
        if (cap.surface !is Plane || surfaces[band] !is Cylinder) return false
        return listOf(edge.startVertex, edge.endVertex).all { v ->
            val rail = band.edges.singleOrNull { it in curves && (v === it.startVertex || v === it.endVertex) } ?: return@all false
            val line = curves.getValue(rail) as? Line ?: return@all false
            val at = line.parameter(v.position)
            val reach = cap.bounds.size.length
            val roots = curveSurfaceContact(line, at - reach, at + reach, cap.surface, fit)
            roots.parameters.singleOrNull()?.let { place(v, line.point(it)) } == true
        }
    }

    private fun place(vertex: Vertex, p: Vec3): Boolean {
        val around = full.edgesEnding(vertex).flatMapTo(LinkedHashSet(), full::facesOn)
        val onAll = around.all { abs((surfaces[it] ?: it.surface).signedDistance(p)) <= fit.linear }
        return onAll && ends.getOrPut(vertex) { p }.distanceTo(p) <= fit.linear
    }

    private fun reaches(edge: Edge, curve: Curve) = listOf(edge.startVertex, edge.endVertex).all { vertex ->
        val p = ends.getValue(vertex)
        curve.point(curve.parameter(p)).distanceTo(p) <= fit.linear
    }

    private class Following(
        private val surfaces: Map<Face, Surface>,
        private val curves: Map<Edge, Curve>,
        override val railEnds: Map<Vertex, Vec3>,
        private val change: Double,
    ) : SurfaceMove {
        override val followOnly = true

        override fun surfaceOf(face: Face) = surfaces[face] ?: face.surface

        override fun distanceOf(face: Face): Double = if (face in surfaces) change else 0.0

        override fun curveCarried(edge: Edge, a: Face, b: Face) = curves[edge]

        override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3) =
            curves[edge] ?: edge.curve.takeUnless { a in surfaces || b in surfaces }
    }
}
