package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.exchange.picture.Picture
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.DatumGeometry
import dittocad.viewport.Raster
import dittocad.viewport.Sheet
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.round

/**
 * Where construction geometry shows: about the model's [middle], a plane as a square [half] its width each way of its
 * point nearest the middle, a line [REACH] times that each way.
 */
data class DatumReach(val middle: Vec3, val half: Double) {
    /** The point of [plane] the view draws it about: an image's middle, else the one nearest the model's middle. */
    fun centreOf(plane: DatumGeometry.Plane): Vec3 {
        if (plane.image != null) return plane.frame.origin
        val normal = plane.frame.z
        return middle - normal * ((middle - plane.frame.origin) dot normal)
    }

    /**
     * [plane] as the model view paints it in depth with the model: a flat square sheet about [centreOf], with no outline;
     * an image's as large as the image, where the image lies, showing the pixels [rasterOf] gives, over the faded model
     * where a sketch open in the plane [sketched] is drawn over it.
     */
    fun sheetOf(plane: DatumGeometry.Plane, rasterOf: (Picture) -> Raster? = { null }, sketched: Frame? = null): Sheet {
        val image = plane.image ?: return Sheet.square(centreOf(plane), plane.frame.x, plane.frame.y, half)
        val (right, up) = plane.frame.x * (image.width / 2) to plane.frame.y * (image.height / 2)
        return Sheet.rectangle(plane.frame.origin, right, up, rasterOf(image.picture), sketched?.sharesPlane(plane.frame) == true)
    }

    /** Whether [point], on [plane], is where its sheet shows: within its square or its image, out to its edges. */
    fun shows(plane: DatumGeometry.Plane, point: Vec3): Boolean {
        plane.image?.let { image ->
            val at = plane.frame.toLocal(point)
            return abs(at.x) <= image.width / 2 && abs(at.y) <= image.height / 2
        }
        val out = point - centreOf(plane)
        return abs(out dot plane.frame.x) <= half && abs(out dot plane.frame.y) <= half
    }

    /** How far along [line] from its point the view draws it, from and to: a ray from its point on. */
    fun spanOf(line: DatumGeometry.Line): Pair<Double, Double> {
        val reach = half * REACH
        val nearest = (middle - line.origin) dot line.direction
        return (if (line.ray) 0.0 else nearest - reach) to maxOf(nearest, 0.0) + reach
    }

    companion object {
        /** How far a line reaches, as many times a plane's half. */
        const val REACH = 1.5

        /** Where [session]'s construction geometry shows, held while a handle is ([PartView.datumReach]). */
        fun of(session: Session): DatumReach = session.view.datumReach

        /**
         * Where construction geometry shows about a model within [bounds]: a plane at least [ACROSS] as wide each way as
         * the model is across, in steps that double, about the model's middle to a quarter of that, so an edit moves or grows it only
         * when the model outgrows it, never as a size changes by a little; never under a least size.
         */
        fun around(bounds: Aabb?): DatumReach {
            if (bounds == null) return DatumReach(Vec3.ZERO, LEAST)
            val half = LEAST * 2.0.pow(ceil(log2(maxOf(bounds.size.length * ACROSS, LEAST) / LEAST)))
            val step = half * SNAP
            fun snapped(value: Double) = round(value / step) * step + 0.0
            return DatumReach(bounds.center.let { Vec3(snapped(it.x), snapped(it.y), snapped(it.z)) }, half)
        }

        // A plane shows at least this share of the model's size each way, and at least so many millimetres, about a
        // middle snapped to this share of that.
        private const val ACROSS = 0.5
        private const val LEAST = 20.0
        private const val SNAP = 0.25
    }
}

/**
 * A construction plane, line, ray or point the pointer is on, or an [image]: the [feature] that places it, how far along the
 * pointer's ray.
 */
class DatumHit(val feature: FeatureId, val depth: Double, val sheet: Boolean, val image: Boolean = false) {
    /** Whether it is met before a face [depth] along the ray: an image lying on the face covers it. */
    fun covers(depth: Double): Boolean = if (image) this.depth <= depth * (1 + ON_FACE) else this.depth < depth

    private companion object {
        // How far into a face, as a share of the way to it, an image is still on it.
        const val ON_FACE = 1e-6
    }
}

internal class DatumIndex(val shown: Map<FeatureId, DatumGeometry>, val reach: DatumReach) {
    private val ids = shown.keys.toList()
    private val tree = BoxTree(
        ids.map { id ->
            when (val geometry = shown.getValue(id)) {
                is DatumGeometry.Point -> Aabb(geometry.at, geometry.at)
                is DatumGeometry.Line -> reach.spanOf(geometry).let { (from, to) ->
                    Aabb.of(listOf(from, to).map { geometry.origin + geometry.direction * it })
                }
                is DatumGeometry.Plane -> Aabb.of(reach.sheetOf(geometry).corners)
            }
        },
    )

    fun near(aim: Aim, at: Offset, pixels: Float): Map<FeatureId, DatumGeometry> {
        if (ids.isEmpty()) return emptyMap()
        return tree.where { PathCurves.projectsWithin(aim.screen, it, at, pixels) }.associate { ids[it] to shown.getValue(ids[it]) }
    }
}

/**
 * The construction geometry of [datums] the pointer at [pixel] is on, as [aim] shows it and [reach] draws it: a point,
 * else a line or ray, within [near] pixels of where it is drawn and where it is seen, or also where it is hidden behind
 * the model with [hidden] (a held press's list); else the nearest plane the pointer's ray meets where its sheet shows
 * ([DatumReach.shows]).
 */
fun datumAt(
    datums: Map<FeatureId, DatumGeometry>,
    reach: DatumReach,
    aim: Aim,
    pixel: Offset,
    near: Float,
    hidden: Boolean = false,
): DatumHit? = datumsAt(datums, reach, aim, pixel, near, hidden).firstOrNull()

/** Every one of [datums] under [pixel], as [datumAt] finds the first: points, then lines and rays, then planes, nearest first. */
fun datumsAt(
    datums: Map<FeatureId, DatumGeometry>,
    reach: DatumReach,
    aim: Aim,
    pixel: Offset,
    near: Float,
    hidden: Boolean = false,
): List<DatumHit> {
    val (width, height) = aim.size
    val ray = aim.camera.ray(pixel.x.toDouble(), pixel.y.toDouble(), width, height)
    fun onScreen(point: Vec3) = aim.camera.project(point, width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
    // A point, else a line or ray, nearest the pointer where it is drawn and seen.
    val lines = datums.mapNotNull { (id, geometry) ->
        val point = when (geometry) {
            is DatumGeometry.Point -> geometry.at
            is DatumGeometry.Line -> reach.spanOf(geometry).let { (from, to) ->
                closestToRay(
                    geometry.origin + geometry.direction * from,
                    geometry.origin + geometry.direction * to,
                    ray.origin,
                    ray.direction,
                )
            }
            is DatumGeometry.Plane -> null
        } ?: return@mapNotNull null
        val off = onScreen(point)?.let { (it - pixel).getDistance() }?.takeIf { it <= near } ?: return@mapNotNull null
        // A point before a line it lies on.
        val isPoint = geometry is DatumGeometry.Point
        Triple(id, point, off + (if (isPoint) 0 else 1) * near).takeIf { hidden || aim.visible(point) }
    }.sortedBy { it.third }.map { (id, point) -> DatumHit(id, (point - ray.origin) dot ray.direction, sheet = false) }
    return lines + datums.mapNotNull { (id, geometry) ->
        val plane = geometry as? DatumGeometry.Plane ?: return@mapNotNull null
        val normal = plane.frame.z
        val towards = ray.direction dot normal
        if (abs(towards) < GRAZING) return@mapNotNull null
        val depth = ((plane.frame.origin - ray.origin) dot normal) / towards
        val point = ray.origin + ray.direction * depth
        DatumHit(id, depth, sheet = true, image = plane.image != null).takeIf { depth >= ray.from && reach.shows(plane, point) }
    }.sortedBy { it.depth }
}

// A ray this nearly along a plane meets it nowhere.
private const val GRAZING = 1e-6

/** Whether [other] lies in the plane of this, whichever way it faces, to within rounding. */
private fun Frame.sharesPlane(other: Frame): Boolean =
    (z cross other.z).length < IN_PLANE_NEAR && abs((other.origin - origin) dot z) < IN_PLANE_NEAR

private const val IN_PLANE_NEAR = 1e-6
