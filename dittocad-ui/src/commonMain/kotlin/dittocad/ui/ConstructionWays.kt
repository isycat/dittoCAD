package dittocad.ui

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.ConstructionPick
import dittocad.model.document.Direction
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.SketchPoints
import dittocad.model.evaluation.facingWay
import dittocad.model.evaluation.laidOutView
import dittocad.model.evaluation.point
import kotlin.math.abs

/**
 * Construction geometry placed from points, straight lines and flat planes picked in any mix (docs/ux-standards.md §3):
 * a vertex and a construction point read alike, a straight edge and a construction line, a flat face and a construction
 * plane. Each is placed by numbers read off the geometry as it is now, as [ConstructionPicks] places its own.
 */
internal object ConstructionWays {
    /**
     * The line through the two points picked, vertices and construction points in any mix, both ways, pointing from the
     * first to the second; null where two points apart are not all that is picked.
     */
    fun lineThrough2(session: Session): ConstructionPick? =
        session.constructionInputs().takeIf { it.only(points = 2) }?.points?.let { (a, b) ->
            if (a.distanceTo(b) <= APART) null else lineAt(a, b - a, Direction.BOTH)
        }

    /** The plane through the straight line and the point picked, the point off the line; null otherwise. */
    fun planeThroughLineAndPoint(session: Session): ConstructionPick? =
        session.constructionInputs().takeIf { it.only(points = 1, lines = 1) }?.let {
            val line = it.lines.single()
            ConstructionPicks.planeThrough(listOf(line.origin, line.origin + line.direction * STEP, it.points.single()))
        }

    /** The plane through the two straight lines picked, where they lie in one plane and are not one line; null otherwise. */
    fun planeThrough2Lines(session: Session): ConstructionPick? =
        session.constructionInputs().takeIf { it.only(lines = 2) }?.lines?.let { (a, b) ->
            val across = a.direction cross b.direction
            val between = b.origin - a.origin
            val apart = if (across.length <= ON_ONE_LINE) 0.0 else abs(between dot across.normalized())
            if (apart > APART) return null
            val third = listOf(b.origin, b.origin + b.direction * STEP).maxBy { ((it - a.origin) cross a.direction).length }
            ConstructionPicks.planeThrough(listOf(a.origin, a.origin + a.direction * STEP, third))
        }

    /** The plane through the point picked, square to the straight line picked; null where those two are not all that is picked. */
    fun planeNormalToLine(session: Session): ConstructionPick? =
        session.constructionInputs().takeIf { it.only(points = 1, lines = 1) }?.let {
            planeWithNormal(it.points.single(), it.lines.single().direction)
        }

    /** The plane through the point picked, parallel to the flat face or plane picked; null otherwise. */
    fun planeParallelThroughPoint(session: Session): ConstructionPick? =
        session.constructionInputs().takeIf { it.only(points = 1, planes = 1) }?.let {
            planeWithNormal(it.points.single(), it.planes.single().z)
        }

    /**
     * The plane midway between the two flat faces or planes picked: between parallel ones apart from each other, or
     * halving the angle between two that cross; null otherwise.
     */
    fun planeMidway(session: Session): ConstructionPick? =
        session.constructionInputs().takeIf { it.only(planes = 2) }?.planes?.let { (a, b) ->
            val normal = a.z.normalized()
            val apart = (b.origin - a.origin) dot normal
            if ((normal cross b.z.normalized()).length > ON_ONE_LINE) return planeHalving(session)
            if (abs(apart) <= APART) return null
            planeWithNormal(a.origin + normal * (apart / 2), normal)
        }

    private fun planeHalving(session: Session): ConstructionPick? = ConstructionTies.halfway(session)?.let { place ->
        val (bodies, datums) = session.evaluation.let { it.bodies.laidOutView() to it.datums }
        planeWithNormal(place.point(bodies, datums) ?: return null, place.facingWay(bodies, datums) ?: return null)
    }

    /** The point where the straight line picked meets the flat face or plane picked; null where it runs along it. */
    fun pointWhereLineMeetsPlane(session: Session): Vec3? = session.constructionInputs().takeIf { it.only(lines = 1, planes = 1) }?.let {
        val line = it.lines.single()
        val plane = it.planes.single()
        val normal = plane.z.normalized()
        val square = line.direction dot normal
        if (abs(square) <= ON_ONE_LINE) null else line.origin + line.direction * (((plane.origin - line.origin) dot normal) / square)
    }

    /** The point where the three flat faces or planes picked meet; null where two of them never cross. */
    fun pointWhere3PlanesMeet(session: Session): Vec3? =
        session.constructionInputs().takeIf { it.only(planes = THREE) }?.planes?.let { (a, b, c) ->
            val (na, nb, nc) = listOf(a.z, b.z, c.z).map(Vec3::normalized)
            val volume = na dot (nb cross nc)
            if (abs(volume) <= ON_ONE_LINE) {
                null
            } else {
                ((nb cross nc) * (na dot a.origin) + (nc cross na) * (nb dot b.origin) + (na cross nb) * (nc dot c.origin)) / volume
            }
        }

    // How far, in millimetres, a second point along a line lies from its first; how far apart two points or planes lie
    // to be two; how near a line or a plane runs along another, as the sine between them, to never meet it.
    private const val STEP = 10.0
    private const val APART = 1e-9
    private const val ON_ONE_LINE = 1e-9
    private const val THREE = 3
}

/** A straight line picked: through [origin], along the unit [direction]. */
internal data class LineAt(val origin: Vec3, val direction: Vec3)

/**
 * What is picked, read as construction reads it: [points] (vertices and construction points), straight [lines] (straight
 * edges and construction lines), flat [planes] (flat faces and construction planes), and how many picks are [others],
 * none of those, as a round face or a volume; of those, [round] are faces or edges that are not flat or straight.
 */
internal class ConstructionInputs(
    val points: List<Vec3>,
    val lines: List<LineAt>,
    val planes: List<Frame>,
    val others: Int,
    val round: Int = 0,
) {
    /** Whether exactly these are picked, and nothing else. */
    fun only(points: Int = 0, lines: Int = 0, planes: Int = 0): Boolean =
        others == 0 && this.points.size == points && this.lines.size == lines && this.planes.size == planes

    /** Whether something is picked and all of it is a start on what [takes] reads: its first picks, in any order. */
    fun startOn(takes: Takes): Boolean = points.size + lines.size + planes.size + others > 0 && others == round &&
        points.size <= takes.points && lines.size <= takes.lines && planes.size <= takes.planes && round <= takes.round
}

/**
 * What a construction way reads, at most, of each kind of pick: [points], straight [lines], flat [planes] and [round]
 * faces or edges (round, curved: neither flat nor straight). A way that reads either of two sets has a [Takes] for each.
 */
class Takes(val points: Int = 0, val lines: Int = 0, val planes: Int = 0, val round: Int = 0) {
    companion object {
        /** As many as are picked: a centroid's points or faces. */
        const val ANY = Int.MAX_VALUE
    }
}

/**
 * What [Session.view]'s selection gives construction to place from: faces, edges, vertices and construction geometry,
 * picked on the model or as rows of the elements panel, one or several (report 613); a vertex and a construction point
 * are the same to it however they were picked.
 */
internal fun Session.constructionInputs(): ConstructionInputs {
    val rows = view.selection.rows
    val picks = rows.map { it.picks }.let { all ->
        Selection.Mixed(all.flatMap { it.faces }, all.flatMap { it.edges }, all.flatMap { it.vertices }, all.flatMap { it.datums })
    }
    val datumIds = (picks.datums + rows.mapNotNull { (it as? Selection.Feature)?.id }.filter { it in evaluation.datums }).distinct()
    // An image is none either: what is drawn over it starts with a sketch on it.
    val datums = datumIds.map { id -> evaluation.datums[id].takeIf { imageOf(id) == null } }
    val straight = picks.edges.filter { it.isAlong(Line::class) }
    val flat = picks.faces.filter { it.isOn(Plane::class) }
    // A volume, an element or a part picked: nothing construction places from.
    val whole = rows.count { row ->
        row != Selection.Empty && row !is Selection.SketchedPoints && row.picks.each().isEmpty() && row.picks.datums.isEmpty() &&
            (row as? Selection.Feature)?.id !in datumIds
    }
    // Each pick where it is drawn: a part placed among others draws its solid's own volume moved.
    val scene = view.shown
    return ConstructionInputs(
        points = picks.vertices.map { scene.asDrawn(it).position } + datums.filterIsInstance<DatumGeometry.Point>().map { it.at } +
            sketchedPoints(),
        lines =
        straight.map {
            scene.asDrawn(it).let { edge -> LineAt(edge.startPosition, (edge.endPosition - edge.startPosition).normalized()) }
        } +
            datums.filterIsInstance<DatumGeometry.Line>().map { LineAt(it.origin, it.direction.normalized()) },
        planes = flat.map { checkNotNull(scene.asDrawn(it).plane).frame } + datums.filterIsInstance<DatumGeometry.Plane>().map { it.frame },
        others = picks.faces.size - flat.size + picks.edges.size - straight.size + datums.count { it == null } + whole,
        round = picks.faces.size - flat.size + picks.edges.size - straight.size,
    )
}

/** Where the points of sketches picked on the model stand, each solved and placed on its sketch's plane. */
private fun Session.sketchedPoints(): List<Vec3> = view.selection.rows.filterIsInstance<Selection.SketchedPoints>().flatMap { picked ->
    picked.points.mapNotNull { SketchPoints.of(evaluation.sketches).at(picked.sketch, it) }
}

/**
 * Whether nothing is picked but faces, where [faces], and edges, where [edges]: an action that takes those takes every
 * pick, ignoring none, as a vertex or construction geometry picked with them.
 */
internal fun Session.onlyPicked(faces: Boolean = false, edges: Boolean = false): Boolean {
    val picks = view.selection.picks
    return picks.vertices.isEmpty() && pickedDatums().isEmpty() && (faces || picks.faces.isEmpty()) && (edges || picks.edges.isEmpty())
}
