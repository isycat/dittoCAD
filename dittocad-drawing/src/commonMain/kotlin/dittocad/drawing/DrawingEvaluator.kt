package dittocad.drawing

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.model.document.CuttingLine
import dittocad.model.document.Drawing
import dittocad.model.document.DrawingView
import dittocad.model.document.SheetPoint
import dittocad.model.document.ViewId
import dittocad.model.document.ViewKind
import dittocad.model.document.ViewSide
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.HalfSpace
import dittocad.model.evaluation.evaluateExpression
import dittocad.numbers.Notation
import kotlin.math.abs

/**
 * Makes drawings from their parts as evaluated. Each body is meshed once, and each view projected again only when what
 * it shows or how changed: the bodies it sees, being the same bodies, are the part's evaluation unchanged where the
 * edit did not reach them. It keeps the meshes of the last bodies it drew and the last projection of each view, nothing
 * more. Meshes are within [chord] millimetres of the faces, and say where lines run; where they are hidden is decided on
 * the exact faces.
 */
class DrawingEvaluator(private val chord: Double = DEFAULT_CHORD, private val tolerance: Tolerance = Tolerance.DEFAULT) {
    private val tessellator = Tessellator(chord)
    private var meshes: Map<Body, BodyMesh> = emptyMap()
    private var projections: Map<ViewId, Kept> = emptyMap()

    /** The work the drawings made so far cost, counted. */
    var work = DrawingWork()
        private set

    /**
     * [drawing] made from [evaluation], its part as evaluated, or null where the drawing's part is not in the document;
     * lengths written in [notation].
     */
    fun evaluate(drawing: Drawing, evaluation: Evaluation?, notation: Notation = Notation.ON_MODEL): DrawnDrawing {
        // Each volume the one solid it is read from, carried where it is: nothing laid out, one mesh for every placing of it.
        val bodies = evaluation?.bodies?.values?.filterNot { it.isEmpty }
            ?.map { SeenSolid(it.solidRead(), it.movedBy().takeUnless { motion -> motion == Transform.IDENTITY }) }.orEmpty()
        val box = bodies.map { it.bounds }.reduceOrNull(Aabb::union)
        val unmade = when {
            evaluation == null -> DrawingProblem("its part ${drawing.part} is not in the document", fix = "choose a part to draw")
            box == null -> DrawingProblem("its part has no volumes to draw", fix = "make a volume in the part")
            else -> null
        }
        if (evaluation == null || box == null) return DrawnDrawing(drawing, emptyList(), emptyList(), listOfNotNull(unmade))
        meshes = bodies.map { it.solid }.distinct().mapNotNull { solid -> (meshes[solid] ?: meshOf(solid))?.let { solid to it } }.toMap()
        val run = Run(drawing, evaluation, bodies, (box.min + box.max) * HALF, projections)
        projections = emptyMap()
        drawing.views.forEach { run.made(it, emptySet()) }
        val measured = drawing.dimensions.map { dimension ->
            run.views[dimension.view]?.let { Measuring(dimension, it, evaluation, notation, tolerance).measured() }
                ?: (
                    null to
                        DrawingProblem("its view ${dimension.view} is not drawn", dimension = dimension.id, fix = "remove the dimension")
                    )
        }
        val views = drawing.views.mapNotNull { run.views[it.id] }
        return DrawnDrawing(drawing, views, measured.mapNotNull { it.first }, run.problems + measured.mapNotNull { it.second })
    }

    private fun meshOf(body: Body): BodyMesh? {
        work = work.copy(meshed = work.meshed + 1)
        return (tessellator.mesh(body) as? Outcome.Done)?.value
    }

    /** Where a body lies from a section's cut: wholly this side, wholly beyond, or across it. */
    private enum class Side { KEPT, GONE, CROSSED }

    /** A view's projection as last made: what it depended on, what it shows, and each body's lines before they were placed. */
    private class Kept(val key: ProjectionKey, val shown: Projected, val lines: Map<SeenSolid, List<ViewLine>>)

    /** What a view's projection depends on: if all of it is the same, so is the projection. */
    private data class ProjectionKey(
        val frame: ViewFrame,
        val middle: Vec3,
        val bodies: List<SeenSolid>,
        val scale: Double,
        val hidden: Boolean,
        val cut: Cut?,
    ) {
        /** Whether [other] sees as this does, so the lines of the bodies both see, and nothing near changed, are the same. */
        infix fun seesAs(other: ProjectionKey): Boolean = frame == other.frame && hidden == other.hidden && cut == null && other.cut == null
    }

    /** One evaluation of [drawing]: the views made so far and the problems found, each view's last projection [kept]. */
    private inner class Run(
        val drawing: Drawing,
        val evaluation: Evaluation,
        val bodies: List<SeenSolid>,
        val middle: Vec3,
        val kept: Map<ViewId, Kept>,
    ) {
        val views = LinkedHashMap<ViewId, DrawnView>()
        val problems = ArrayList<DrawingProblem>()
        val sheetScale = scaleOf(drawing.scale) ?: 1.0.also {
            problem<Unit>(DrawingProblem("its scale '${drawing.scale}' is not a ratio", fix = "write it as two numbers, as 1:2"))
        }

        fun <T> problem(problem: DrawingProblem): T? = null.also { problems += problem }

        /** [view] made, after the view it is made from; null, with the problem, where it cannot be. */
        fun made(view: DrawingView, path: Set<ViewId>): DrawnView? = views[view.id] ?: when {
            view.id in path -> problem(DrawingProblem("it is made from itself", view.id, fix = "remove the view"))
            else -> {
                val from = view.kind.from
                val source = from?.let { id -> drawing.viewsById[id] }
                when {
                    from == null -> ViewMaker(this, view, null).make()
                    source == null -> problem(
                        DrawingProblem("the view it is made from, $from, is not there", view.id, fix = "remove the view and make it again"),
                    )
                    else -> made(source, path + view.id)?.let { ViewMaker(this, view, it).make() }
                }
            }
        }?.also { views[view.id] = it }
    }

    /** Makes [view] in [run], the view it is made from, [parent], made already. */
    private inner class ViewMaker(val run: Run, val view: DrawingView, val parent: DrawnView?) {
        fun <T> problem(said: String, fix: String? = null): T? = run.problem(DrawingProblem(said, view.id, fix = fix))

        private val own: Double? = view.scale?.let { scale ->
            scaleOf(scale) ?: problem("its scale '$scale' is not a ratio", "write it as two numbers, as 2:1")
        }

        fun make(): DrawnView? = when (val kind = view.kind) {
            is ViewKind.Base -> projectedView(
                ViewPlace(ViewFrame.of(kind.direction), run.middle, own ?: run.sheetScale, view.at.seen),
                null,
                null,
            )
            is ViewKind.Projected -> parent?.let { from ->
                projectedView(
                    ViewPlace(from.frame.projected(kind.side), run.middle, own ?: from.scale, aligned(from, kind.side)),
                    null,
                    null,
                )
            }
            is ViewKind.Section -> parent?.let { from -> section(from, kind) }
            is ViewKind.Detail -> parent?.let { from -> detail(from, kind) }
        }

        private fun section(from: DrawnView, kind: ViewKind.Section): DrawnView? {
            val offset = length(kind.offset, "its cut's offset") ?: return null
            val across = if (kind.line == CuttingLine.UPRIGHT) from.frame.right else from.frame.up
            val frame = from.frame.sectioned(kind.line, kind.flipped)
            val place = ViewPlace(frame, run.middle, own ?: from.scale, aligned(from, ViewFrame.sideOf(kind.line, kind.flipped)))
            return projectedView(place, Cut(from.middle + across * offset, frame.toward), "SECTION ${kind.label}-${kind.label}")
        }

        /** What [from] shows within the detail's circle, drawn larger. */
        private fun detail(from: DrawnView, kind: ViewKind.Detail): DrawnView? {
            val radius = length(kind.radius, "its circle's radius") ?: return null
            if (radius <=
                0.0
            ) {
                return problem("its circle's radius '${kind.radius}' is not more than nothing", "write a length more than 0 mm")
            }
            val centre = kind.centre.seen
            val scale = own ?: (from.scale * DETAIL_ENLARGEMENT)
            val lines = from.lines.flatMap { line -> clipped(line, centre, radius) }
            val cuts = from.cuts.map { region -> region.map { loop -> loop.map { it - centre } } }
            val middle = from.middle + from.frame.right * centre.x + from.frame.up * centre.y
            val place = ViewPlace(from.frame, middle, scale, view.at.seen)
            val shown = Projected(lines, cuts, from.shown.picks.within(centre, radius))
            return DrawnView(view, place, shown, radius, "DETAIL ${kind.label} (${ratioOf(scale)})")
        }

        /** Where a view on [side] of [from] goes: in line with it, at the place it was dragged to along that line. */
        private fun aligned(from: DrawnView, side: ViewSide): Vec2 = when (side) {
            ViewSide.LEFT, ViewSide.RIGHT -> Vec2(view.at.x, from.at.y)
            ViewSide.ABOVE, ViewSide.BELOW -> Vec2(from.at.x, view.at.y)
        }

        private fun length(expression: String, what: String): Double? {
            val quantity: Quantity = evaluateExpression(expression, run.evaluation.parameters.inScope).valueOrNull()
                ?: return problem("$what '$expression' cannot be worked out", "write a length, as 10 mm")
            return when {
                quantity.dimension != Dimension.LENGTH -> problem(
                    "$what '$expression' is ${quantity.dimension}, not a length",
                    "write a length, as 10 mm",
                )
                !quantity.value.isFinite() -> problem("$what '$expression' has no finite value")
                else -> quantity.value
            }
        }

        /** The part seen from [place]; where it is [cut], the part beyond the cut taken away and the faces the cut leaves hatched. */
        private fun projectedView(place: ViewPlace, cut: Cut?, title: String?): DrawnView? {
            val hidden = view.hiddenEdges && cut == null
            val key = ProjectionKey(place.frame, place.middle, run.bodies, place.scale, hidden, cut)
            val last = run.kept[view.id]
            val kept = last?.takeIf { it.key == key } ?: project(key, last?.takeIf { it.key seesAs key }) ?: return null
            projections = projections + (view.id to kept)
            return DrawnView(view, place, kept.shown, title = title, cut = cut)
        }

        /** The view [key] says, keeping what can be kept of [last], the same view as it was last seen the same way. */
        private fun project(key: ProjectionKey, last: Kept?): Kept? {
            val seen = if (key.cut == null) run.bodies else cutBodies(key.cut) ?: return null
            val cutFaces = key.cut?.let { cut ->
                seen.flatMap { body -> body.solid.faces.filter { face -> onPlane(face, body, cut) } }.toSet()
            }.orEmpty()
            val meshed = seen.mapNotNull { body -> (meshes[body.solid] ?: meshOf(body.solid))?.let { body to it } }
            val projection = Projection(meshed, key.frame, tolerance, key.hidden, cutFaces, last?.lines.orEmpty())
            val made = projection.project()
            work += projection
            val by = key.frame.seen(Vec3.ZERO, key.middle)
            val picks = if (key.cut == null) ViewPicks.of(run.evaluation.bodies, key.frame, key.middle) else ViewPicks.NONE
            val shown = Projected(
                made.lines.values.flatten().map { it.moved(by) },
                made.cuts.map { region -> region.map { loop -> loop.map { it + by } } },
                picks,
            )
            return Kept(key, shown, made.lines)
        }

        /**
         * The bodies with what lies beyond [cut] taken away. A body wholly this side of it is kept as it is, and one
         * wholly beyond is gone, without a Boolean: only those the cut crosses are cut.
         */
        private fun cutBodies(cut: Cut): List<SeenSolid>? {
            val sides = run.bodies.groupBy { body ->
                val reach = corners(body.bounds).map { (it - cut.point) dot cut.away }
                when {
                    reach.all { it < -tolerance.linear } -> Side.KEPT
                    reach.all { it > tolerance.linear } -> Side.GONE
                    else -> Side.CROSSED
                }
            }
            val crossed = sides[Side.CROSSED].orEmpty()
            if (crossed.isEmpty()) return sides[Side.KEPT].orEmpty()
            work = work.copy(cut = work.cut + crossed.size)
            // Each cut where its solid stands, the cut's plane carried there.
            val left = crossed.map { body ->
                when (
                    val made = HalfSpace.beyond(
                        body.back(cut.point),
                        body.backAlong(cut.away),
                        listOf(body.solid),
                        CUT_NAME,
                        tolerance,
                    )
                ) {
                    is Outcome.Done -> Booleans.subtract(body.solid, made.value, tolerance)
                    is Outcome.Failed -> return problem("the cut could not be made: ${made.failure.message}")
                }
            }
            val failed = left.filterIsInstance<Outcome.Failed>().firstOrNull()
            return if (failed != null) {
                problem("the cut could not be made through the part: ${failed.failure.message}")
            } else {
                // In the part's order, so a section lists its bodies as the part does.
                val made = crossed.zip(left.map { cut -> cut.orNull() }).toMap()
                val kept = sides[Side.KEPT].orEmpty().toSet()
                run.bodies.mapNotNull { body ->
                    when (body) {
                        in made -> made[body]?.takeIf { !it.isEmpty }?.let(body::with)
                        in kept -> body
                        else -> null
                    }
                }
            }
        }

        private fun onPlane(face: Face, on: SeenSolid, cut: Cut): Boolean {
            val plane = face.surface as? Plane ?: return false
            return abs(abs(on.direction(plane.frame.z) dot cut.away) - 1.0) <= tolerance.angular &&
                abs((on.point(plane.frame.origin) - cut.point) dot cut.away) <= tolerance.linear
        }
    }

    companion object {
        /** How far, in millimetres, meshes for drawings stray from the faces at most. */
        const val DEFAULT_CHORD = 0.01

        /** How much larger than its view a detail is drawn where it has no scale of its own. */
        const val DETAIL_ENLARGEMENT = 2.0

        private const val HALF = 0.5
        private const val CUT_NAME = "cut"

        /** A ratio as `a:b`, a and b positive numbers; null for anything else. */
        fun scaleOf(text: String): Double? {
            val parts = text.split(':').map { it.trim().toDoubleOrNull()?.takeIf { value -> value > 0.0 } }
            val (a, b) = parts.takeIf { it.size == 2 }?.let { it[0] to it[1] } ?: return null
            return if (a == null || b == null) null else (a / b).takeIf { it.isFinite() }
        }

        /** [scale] as a ratio, as the sheet writes it: `2:1` for an enlargement, `1:5` for a reduction. */
        fun ratioOf(scale: Double): String = if (scale >= 1.0) "${plain(scale)}:1" else "1:${plain(1 / scale)}"

        private fun plain(value: Double): String = Notation.DEFAULT.number(value)
    }
}

/** [this] as a point on the sheet, or across and up in a view. */
internal val SheetPoint.seen: Vec2 get() = Vec2(x, y)
