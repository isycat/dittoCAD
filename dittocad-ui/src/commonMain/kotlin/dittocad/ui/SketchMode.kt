package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.EquationCurve
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.SolvedSketch
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * What draws in a sketch being edited: picking, or one of the curves. A tool not [listed] has no button of its own: it is
 * another way of one that has, on that one's hold menu ([way] its row there, with the letter that runs it marked by
 * an `&`). One that [places] points takes a size typed for its second where it [types]. One [commanded] is a command of
 * its own, with its key.
 */
enum class SketchTool(
    private val titleSaid: () -> String,
    val places: Boolean = false,
    val listed: Boolean = true,
    val way: String? = null,
    val types: Boolean = places,
    val commanded: Boolean = listed || way != null,
) {
    SELECT({ Language.spoken.select() }),
    LINE({ Language.spoken.line() }, places = true),
    RECTANGLE({ Language.spoken.rectangle() }, places = true, way = Language.spoken.rectangleFrom2Corners()),
    CENTRE_RECTANGLE({ Language.spoken.centreRectangle() }, places = true, listed = false, way = Language.spoken.cEntreRectangle()),

    /** A regular polygon by its centre and a corner, its sides typed with its size (report 503). */
    POLYGON({ Language.spoken.polygon() }, places = true, listed = false, way = "&Polygon"),
    CIRCLE({ Language.spoken.circle() }, places = true, way = Language.spoken.circleByCentreAndRadius()),
    CIRCLE_2_POINTS(
        { Language.spoken.circleFrom2Points() },
        places = true,
        listed = false,
        way = Language.spoken.circleFrom2Points2(),
    ),
    CIRCLE_3_POINTS(
        { Language.spoken.circleFrom3Points() },
        places = true,
        listed = false,
        way = Language.spoken.circleFrom3Points2(),
        types = false,
    ),
    ARC({ Language.spoken.arc() }, places = true, way = Language.spoken.arcByCEntre()),
    ARC_3_POINTS({
        Language.spoken.arcFrom3Points()
    }, places = true, listed = false, way = Language.spoken.arcFrom3Points2(), types = false),

    /** Draws an arc on from the end of a line or an arc, touching it there, and on from each arc's end. */
    TANGENT_ARC({ Language.spoken.tangentArc() }, places = true, listed = false, way = Language.spoken.tangentArc2()),
    SLOT({ Language.spoken.slot() }, places = true),
    TEXT({ Language.spoken.text() }, places = true, types = false),
    TRIM({ Language.spoken.trim() }, way = "&Trim"),

    /** Parts the curve clicked in two at the point clicked, by the trim tool's hold menu. */
    SPLIT({ Language.spoken.split() }, listed = false, way = Language.spoken.splitAtAPoint()),

    /** Lengthens the curve clicked from its end nearer the click to the next curve on, by the trim tool's hold menu. */
    EXTEND({ Language.spoken.extend() }, listed = false, way = Language.spoken.extendToTheNextCurve()),
    FILLET({ Language.spoken.fillet() }, way = Language.spoken.filletWay()),
    CHAMFER({ Language.spoken.chamfer() }, listed = false, way = Language.spoken.chamferWay()),

    /** Offsets the chain or loop of curves clicked; its button is the Offset command's, which offsets what is picked. */
    OFFSET({ Language.spoken.offset() }, listed = false),

    /**
     * Draws the model's edge clicked into the sketch as the curve it is, held on it as the model changes: by its key and
     * the command palette, the bar being full.
     */
    USE_EDGE({ Language.spoken.useEdge() }, listed = false, commanded = true),
    ;

    /** The words, in the language spoken now. */
    val title: String get() = titleSaid()
}

/**
 * How a sketch tool was taken (docs/ux-standards.md §2): by a tap of its key or button, for one use; by holding its key,
 * for as long as it is held; or by the program, until another tool is taken.
 */
enum class Taking { ONCE, HELD, KEPT }

/** A point or a curve of a sketch, as picked or under the pointer. */
sealed interface SketchItem {
    data class Point(val id: SketchPointId) : SketchItem

    data class Curve(val id: SketchCurveId) : SketchItem

    /** A constraint, by its place among the sketch's constraints. */
    data class Constraint(val index: Int) : SketchItem

    /** A region the curves enclose, by its name. */
    data class Region(val name: String) : SketchItem

    /** Text written in the sketch, by its id (report 509). */
    data class Text(val id: String) : SketchItem
}

/** A drag of points across a sketch's plane: where it started, and where each point it moves was then. */
class SketchDrag(val from: Vec2, val starts: Map<SketchPointId, Vec2>, val radius: SketchCurveRadius? = null)

/** A circle's or an arc's radius being dragged: the curve, round [centre]. */
class SketchCurveRadius(val curve: SketchCurveId, val centre: Vec2)

/** A box drawn over a sketch to pick in, [from] where the drag began [to] where it is, on the screen. */
data class SketchBox(val from: androidx.compose.ui.geometry.Offset, val to: androidx.compose.ui.geometry.Offset) {
    /** Drawn leftwards, it takes what it crosses as well as what it holds. */
    val crossing: Boolean get() = to.x < from.x

    fun holds(point: androidx.compose.ui.geometry.Offset): Boolean =
        point.x in minOf(from.x, to.x)..maxOf(from.x, to.x) && point.y in minOf(from.y, to.y)..maxOf(from.y, to.y)

    /** Whether the straight piece from [a] to [b] passes through the box anywhere. */
    fun crosses(a: androidx.compose.ui.geometry.Offset, b: androidx.compose.ui.geometry.Offset): Boolean {
        if (holds(a) || holds(b)) return true
        val (left, right) = minOf(from.x, to.x) to maxOf(from.x, to.x)
        val (top, bottom) = minOf(from.y, to.y) to maxOf(from.y, to.y)
        // Clipped to the box's span across and then its span down, the piece keeps some length only if it passes through.
        val (enter, leave) = listOf(a.x to b.x to (left to right), a.y to b.y to (top to bottom)).fold(0f to 1f) { (low, high), span ->
            val (ends, limits) = span
            val (p, q) = ends
            if (p == q) return@fold if (p in limits.first..limits.second) low to high else 1f to 0f
            val (one, other) = (limits.first - p) / (q - p) to (limits.second - p) / (q - p)
            maxOf(low, minOf(one, other)) to minOf(high, maxOf(one, other))
        }
        return enter <= leave
    }
}

/** Where a drawing tool was clicked: on a point of the sketch, which the new curve then shares, or at a new place. */
sealed interface Placed {
    val at: Vec2

    data class OnPoint(val id: SketchPointId, override val at: Vec2) : Placed

    /** On [curve] of the sketch, a new point held on it, at [at] or wherever on the curve the solver puts it. */
    data class OnCurve(val curve: SketchCurveId, override val at: Vec2) : Placed

    /** Halfway along [line], at [at]: a new point held there. */
    data class OnMiddle(val line: SketchCurveId, override val at: Vec2) : Placed

    data class Free(override val at: Vec2) : Placed
}

/**
 * The sketch being edited in place, if any, and what is happening in it: the tool drawing, the points the tool was
 * clicked at so far, the pointer's place on the sketch's plane, and what is picked and under the pointer. [changed] hears of
 * each sketch opened or closed and each change of what is picked.
 */
class SketchMode(private val changed: () -> Unit = {}) {
    var feature: FeatureId? by mutableStateOf(null)
        private set
    var tool: SketchTool by mutableStateOf(SketchTool.SELECT)
        private set

    internal var corners by mutableStateOf<SketchCorners?>(null)

    /** How the tool in use was taken (docs/ux-standards.md §2): for one use, while its key is held, or until another is. */
    var taking: Taking by mutableStateOf(Taking.KEPT)
        private set

    /**
     * Whether a line or tangent arc tool taken for one use keeps drawing the chain on until Escape or another tool; the
     * setting's, on at first.
     */
    var lineRepeats: Boolean by mutableStateOf(true)

    /**
     * The constraint waiting for what it needs, picked with the selection tool, while one is: it is added as soon as the
     * picks make it and waits again for the next, until another tool is taken or Escape.
     */
    var arming: ConstraintKind? by mutableStateOf(null)
        private set

    /** Where the tool has been clicked for the curve it is drawing; empty between curves. */
    var placed: List<Placed> by mutableStateOf(emptyList())
    var pointer: Vec2? by mutableStateOf(null)

    internal var drawingInput: DrawingInput? by mutableStateOf(null)
    internal var madeInput: MadeInput? by mutableStateOf(null)
    internal val sizeInput: SizeInput? get() = drawingInput ?: madeInput

    /** The size being typed, for the next point the tool places or for what it just made, while one is. */
    val typed: String? get() = sizeInput?.text

    /** How many sides the polygon tool draws: as last typed after its size, "20, 8", else [FIRST_SIDES]. */
    var sides: Int by mutableStateOf(FIRST_SIDES)

    /**
     * The angle typed third after the polygon's size, "20, 8, 15": its first corner held that far round from the sketch's
     * x axis, for the polygon placed next only. Null, as it is unless typed, leaves the polygon free to turn.
     */
    val polygonAngle: String? get() = drawingInput?.angle?.written.takeIf { tool == SketchTool.POLYGON }

    internal var slotLength: String? by mutableStateOf(null)

    /** The pattern just made, by its place among the sketch's constraints, while its count and step can be typed. */
    var patterning: Int? by mutableStateOf(null)

    /** The size a fillet or a chamfer just made holds, by its place among the sketch's constraints, while it can be typed. */
    var sizing: Int? by mutableStateOf(null)

    /** The pattern picked whose size was closed, which takes no more keys until it is picked again. */
    internal var closed: SketchItem.Constraint? = null

    /** The offset being placed, while one is, following the pointer until it is placed. */
    var offsetting: OffsetPlacing? by mutableStateOf(null)

    /** The radius typed for the arc being drawn, which holds it once it is drawn. */
    var arcRadius: String? by mutableStateOf(null)
    var hovered: SketchItem? by mutableStateOf(null)

    /**
     * Whether the Line tool draws in 3D: its points leave the sketch's plane for the model's corners, edges and faces,
     * the sketch's own points, X, Y or Z from the last point, or space.
     */
    var threeD: Boolean by mutableStateOf(false)

    /** In 3D, where the Line tool would put its next point, as the pointer shows it before the click. */
    var spaceAim: SpaceAim? by mutableStateOf(null)

    /** In 3D, the axis tapped to hold the next segment along, until it is placed or the axis is tapped again. */
    var spaceLock: dittocad.model.document.Axis? by mutableStateOf(null)

    /** In 3D, the flat face picked to draw on: points over nothing land on its plane; null draws in space. */
    var spacePlane: SpacePlane? by mutableStateOf(null)

    /** In 3D, whether the next click picks a flat face, or a point of three, to draw on. */
    var pickingPlane: Boolean by mutableStateOf(false)

    /** In 3D, the sketch's points picked so far for a plane made on the fly through three. */
    var planeThrough: List<SketchPointId> = emptyList()

    /** In 3D, the round edge the pointer was last on, whose centre it then snaps to, as the pointer comes near it. */
    var spaceRound: dittocad.viewport.EdgeKey? = null

    /** In 3D, where the pointer was last over the view, so a lock tapped shows at once where the point would go. */
    var spacePointer: androidx.compose.ui.geometry.Offset? by mutableStateOf(null)

    /** Clicks made on the open sketch before the evaluation that first solves it came, in order: given then ([giveHeld]). */
    internal var held: List<() -> Unit> = emptyList()

    /** The view as it was before Look at plane turned it square to the sketch's plane, to go back to; null otherwise. */
    var lookedFrom: dittocad.viewport.Camera? by mutableStateOf(null)

    /** In 3D, the point the line being drawn goes on from: the last clicked, until the line ends. */
    var chainedFrom: SketchPointId? by mutableStateOf(null)

    /** In a sketch in space, the drag under way, if any. */
    var spaceDragged: SpaceDrag? by mutableStateOf(null)

    /** Whether the list of what can still move is open: every free point then shows which ways it can go. */
    var showingFreedom by mutableStateOf(false)

    /** Whether the list under how defined the sketch is was asked for: what can still move, or what cannot all hold. */
    var listingFreedom by mutableStateOf(false)

    // What is picked, as [picked] sets it.
    internal var pickedAt: Map<SketchCurveId, Vec2> = emptyMap()
        private set
    private var pickedNow: List<SketchItem> by mutableStateOf(emptyList())

    /** What is picked in the sketch; each change of it, as opening a sketch, is a step to come back to. */
    var picked: List<SketchItem>
        get() = pickedNow
        set(items) {
            pickedNow = items
            if (pickedAt.isNotEmpty()) {
                val kept = items.filterIsInstance<SketchItem.Curve>().mapTo(HashSet()) { it.id }
                pickedAt = pickedAt.filterKeys { it in kept }
            }
            changed()
        }

    /** Points being dragged, a point or a curve's, with where the drag and each point started. */
    var dragged: SketchDrag? by mutableStateOf(null)

    /** Whether the curves drawn from here on are construction curves, which bound no region. */
    var construction: Boolean by mutableStateOf(false)

    /** With a tool that places points, where a click would place the next: on a point, held on a curve, or free. */
    var snap: Placed? by mutableStateOf(null)

    /** Where a drag with the Line tool from its chain's end is, on the screen, drawing a tangent arc: null while none is. */
    var arcing: androidx.compose.ui.geometry.Offset? by mutableStateOf(null)

    /** With the trim tool, the drag under way that trims each piece of a curve it crosses: null while none is. */
    var sweeping: TrimSweep? by mutableStateOf(null)

    /** With the trim tool, the piece of the curve under the pointer a click would take. */
    var trimming: TrimPiece? by mutableStateOf(null)

    /** The box being drawn to pick in, while it is drawn. */
    var box: SketchBox? by mutableStateOf(null)

    /** The constraint just added, by its place in the sketch, until its conflict, if it makes one, is settled. */
    var added: Int? by mutableStateOf(null)

    /** Whether a new sketch is waiting for its place: a plane through the origin or a flat face, picked in the view. */
    var placing: Boolean by mutableStateOf(false)

    /** The place a click would give the new sketch, as the pointer is now. */
    var aimed: SketchPlace? by mutableStateOf(null)

    /** Waits for a new sketch's place, or with [waiting] false stops waiting. */
    fun place(waiting: Boolean) {
        placing = waiting
        aimed = null
    }

    /** Opens [sketch] for editing, or with null closes the one open; each starts picking, with nothing picked. */
    fun open(sketch: FeatureId?) {
        feature = sketch
        held = emptyList()
        place(false)
        added = null
        use(SketchTool.SELECT)
        picked = emptyList()
        construction = false
        threeD = false
        lookedFrom = null
    }

    /**
     * [next] chosen by its button or its key: taken for one use, or where it is the tool taken now, put down, back to
     * picking.
     */
    fun choose(next: SketchTool) = if (tool == next && next != SketchTool.SELECT) use(SketchTool.SELECT) else use(next, Taking.ONCE)

    /** Draws with [next] from here on, from its first click, as [taking] says: until another tool is taken unless it says otherwise. */
    fun use(next: SketchTool, taking: Taking = Taking.KEPT) {
        stopTyping()
        corners = null
        offsetting?.let {
            offsetting = null
            it.finish()
        }
        patterning = null
        sizing = null
        // A line's chain goes on as a tangent arc from its end, and an arc's as a line, when the other tool is taken.
        val chained = placed.lastOrNull().takeIf { setOf(tool, next) == CHAINING }
        tool = next
        this.taking = taking
        arming = null
        placed = listOfNotNull(chained)
        chainedFrom = null
        spaceAim = null
        spaceLock = null
        spaceRound = null
        spacePlane = null
        pickingPlane = false
        planeThrough = emptyList()
        // Only lines are drawn in 3D: another drawing tool draws on the sketch's plane.
        if (next.places && next != SketchTool.LINE) threeD = false
        arcRadius = null
        slotLength = null
        hovered = null
        trimming = null
        sweeping = null
        arcing = null
    }

    /** The tool's key is still down at the long-press time: the tool stays while it is held, used as often as wanted. */
    fun holding() {
        if (tool.places) taking = Taking.HELD
    }

    /** The key of a tool kept while held is let go: the tool ends, leaving what it drew. */
    fun letGo() {
        if (taking == Taking.HELD) use(SketchTool.SELECT)
    }

    /** The tool drew a whole curve: a tool taken for one use ends, but for a line that repeats as the setting says. */
    fun drawn() {
        if (taking == Taking.ONCE && !(tool in CHAINING && lineRepeats)) use(SketchTool.SELECT)
    }

    /** Waits for what a constraint of [kind] needs, picking with the selection tool; null stops waiting. */
    fun arm(kind: ConstraintKind?) {
        use(SketchTool.SELECT)
        arming = kind
    }

    /**
     * Stops the tool in use, as a right click does: a constraint waiting for its picks lets go of them, a drawing tool
     * keeps what it drew and leaves its half-drawn curve; true where a tool was in use.
     */
    fun stopTool(): Boolean {
        val waiting = arming != null
        if (!waiting && tool == SketchTool.SELECT) return false
        use(SketchTool.SELECT)
        if (waiting) picked = emptyList()
        return true
    }

    /** Picks [item], or with [adding] adds it to what is picked or takes it out; null picks nothing. */
    fun pick(item: SketchItem?, adding: Boolean, at: Vec2? = null) {
        closed = null
        picked = when {
            item == null -> if (adding) picked else emptyList()
            adding -> if (item in picked) picked - item else picked + item
            else -> listOf(item)
        }
        if (item is SketchItem.Curve && at != null && item in picked) pickedAt = pickedAt + (item.id to at)
    }
}

/** The sketch [feature] defines in [session]'s document, if it is a sketch. */
fun sketchOf(session: Session, feature: FeatureId?): SketchDefinition? =
    session.part.featureOrNull(feature)?.let { (it.definition as? SketchFeature)?.sketch }

/** Where the ray through [pixel] meets the plane of [frame], in the plane's own coordinates; null where it runs along it. */
fun onPlane(camera: Camera, frame: Frame, pixel: Vec2, width: Int, height: Int): Vec2? {
    val ray = camera.ray(pixel.x, pixel.y, width, height)
    val across = ray.direction dot frame.z
    if (abs(across) < GRAZING) return null
    val distance = ((frame.origin - ray.origin) dot frame.z) / across
    val local = frame.toLocal(ray.origin + ray.direction * distance)
    return Vec2(local.x, local.y)
}

/** The points a curve is drawn through on screen: a line's ends, a circle's or an arc's run in short steps. */
fun curvePoints(curve: SketchCurve, solved: SolvedSketch): List<Vec2> {
    val points = solved.geometry.points
    return when (curve) {
        is SketchCurve.Line -> listOfNotNull(points[curve.start], points[curve.end])
        is SketchCurve.Circle -> points[curve.centre]?.let { centre ->
            val radius = solved.geometry.radii[curve.id] ?: curve.radius
            (0..STEPS).map { centre + direction(2 * PI * it / STEPS) * radius }
        }.orEmpty()
        is SketchCurve.Arc -> arcPoints(
            points[curve.centre],
            points[curve.start],
            points[curve.end],
            solved.geometry.radii[curve.id] ?: curve.radius,
        )
        is EquationCurve, is SketchCurve.Spline -> solved.geometry.traces[curve.id].orEmpty()
    }
}

/** An arc's run counterclockwise from [start] to [end] around [centre], in short steps; nothing where a point is missing. */
internal fun arcPoints(centre: Vec2?, start: Vec2?, end: Vec2?, radius: Double): List<Vec2> {
    if (centre == null || start == null || end == null) return emptyList()
    val from = atan2(start.y - centre.y, start.x - centre.x)
    val to = atan2(end.y - centre.y, end.x - centre.x).let { if (it <= from) it + 2 * PI else it }
    return (0..STEPS).map { centre + direction(from + (to - from) * it / STEPS) * radius }
}

private fun direction(angle: Double) = Vec2(cos(angle), sin(angle))

// How finely a circle or an arc is drawn and picked, and how nearly along the plane a view must look to find no point on it.
private const val STEPS = 72
private const val GRAZING = 1e-9

// The tools whose chains go on into each other's.
private val CHAINING = setOf(SketchTool.LINE, SketchTool.TANGENT_ARC)

/** 3D drawing on, with the Line tool, or off, back to the sketch's plane. */
fun SketchMode.toggleThreeD() {
    val on = !threeD
    use(if (on) SketchTool.LINE else SketchTool.SELECT)
    threeD = on
}

/** Gives the clicks [SketchMode.held], in the order they were made, now the evaluation that solves the sketch came. */
internal fun SketchMode.giveHeld() {
    val clicks = held
    held = emptyList()
    clicks.forEach { it() }
}
