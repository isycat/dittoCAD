package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.PLANE_PLACES

/**
 * One way a tool can be done (docs/ux-standards.md §3): its command [id], named by [marked], its label with the letter
 * that runs it from the hold menu marked by an `&` before it, as a heads-up answer's is, and what it places from the
 * selection of a part, null where the selection places none. Where working that out measures what is picked, [offered]
 * says more cheaply whether it places something: the action bar asks every way at every pick (a B-spline face's
 * centroid measured for each pick of a cup was 100 MB, BenchPickTest).
 */
class Way(
    val id: String,
    val marked: String,
    internal val base: String,
    /** What it waits for while it is open as an operation with its inputs not all picked: "Pick 3 points". */
    val needs: String = "",
    internal val datum: (Session) -> Datum?,
) {
    internal var offered: ((Session) -> Boolean)? = null

    /** What the heads-up place says as it places a datum, where that is more than its [title]: what it was measured from. */
    internal var says: (String, Datum) -> String = { title, _ -> title }

    /** Whether the way can run now, for a way that places nothing from the selection: a sketch tool's, which draws. */
    internal var usable: ((Workspace) -> Boolean)? = null

    /** The way's name as it reads, the same on its menu row, in the palette, the undo list and the heads-up pulse. */
    val title: String = marked.replace("&", "")

    /** The letter that runs it from the hold menu, upper case. */
    val letter: Char = marked[marked.indexOf('&') + 1].uppercaseChar()
}

/** A tool done more than one way: its own command [tool], placing it where nothing picked places it, and its [ways]. */
class HoldTool(val tool: String, val ways: List<Way>) {
    init {
        require(ways.map { it.letter }.toSet().size == ways.size) { "two ways of $tool share a letter" }
    }
}

/** The tools with hold menus, and the commands of their ways. */
object HoldTools {
    const val LINE_FROM_POINTS = "create.line-from-points"
    const val PLANE_THROUGH_LINE_AND_POINT = "create.plane-through-line-and-point"
    const val PLANE_THROUGH_LINES = "create.plane-through-lines"
    const val PLANE_NORMAL_TO_LINE = "create.plane-normal-to-line"
    const val PLANE_PARALLEL_THROUGH_POINT = "create.plane-parallel-through-point"
    const val PLANE_MIDWAY = "create.plane-midway"
    const val PLANE_AT_ANGLE = "create.plane-at-angle"
    const val PLANE_OFFSET = "create.plane-offset"
    const val PLANE_TANGENT = "create.plane-tangent"
    const val LINE_NORMAL = "create.line-normal"
    const val LINE_NORMAL_TO_LINE = "create.line-normal-to-line"
    const val LINE_PARALLEL = "create.line-parallel"
    const val LINE_MIDWAY = "create.line-midway"
    const val PLANE_OF_CIRCLE = "create.plane-of-circle"
    const val POINT_ALONG = "create.point-along"
    const val POINT_WHERE_LINE_MEETS_PLANE = "create.point-where-line-meets-plane"
    const val POINT_WHERE_PLANES_MEET = "create.point-where-planes-meet"

    val PLANE = HoldTool(
        Commands.ADD_PLANE,
        listOf(
            Way(Commands.PLANE_ON_FACE, "Plane on &face", PLANE_BASE, "Pick a flat face", SurfaceWays::planeOnFace),
            Way(Commands.PLANE_THROUGH_POINTS, "Plane from &3 points", PLANE_BASE, "Pick 3 points") { session ->
                session.constructionInputs().takeIf { it.only(points = 3) }?.points?.let(ConstructionPicks::planeThrough)?.let { fixed ->
                    LinkedConstruction.throughCorners(session, PLANE_PLACES) ?: fixed
                }
            },
            Way(PLANE_THROUGH_LINE_AND_POINT, "Plane through &line and point", PLANE_BASE, "Pick a line and a point off it") { session ->
                ConstructionWays.planeThroughLineAndPoint(session)?.let { fixed -> LinkedConstruction.throughEdge(session) ?: fixed }
            },
            Way(
                PLANE_THROUGH_LINES,
                "Plane through &2 lines",
                PLANE_BASE,
                "Pick 2 lines in one plane",
                ConstructionWays::planeThrough2Lines,
            ),
            Way(
                PLANE_NORMAL_TO_LINE,
                "Plane &normal to line at point",
                PLANE_BASE,
                "Pick a line and a point",
                ConstructionWays::planeNormalToLine,
            ),
            Way(
                PLANE_PARALLEL_THROUGH_POINT,
                "Plane parallel through &point",
                PLANE_BASE,
                "Pick a plane or flat face and a point",
                ConstructionWays::planeParallelThroughPoint,
            ),
            Way(
                PLANE_MIDWAY,
                "Plane &midway between 2 planes",
                PLANE_BASE,
                "Pick 2 parallel planes or flat faces",
                ConstructionWays::planeMidway,
            ),
            Way(PLANE_AT_ANGLE, "Plane at &angle about line", PLANE_BASE, "Pick a line or a straight edge", PlaneAtAngle::of).also {
                it.says =
                    PlaneAtAngle::says
            },
            Way(PLANE_OFFSET, "Plane &offset from plane", PLANE_BASE, "Pick a construction plane", SurfaceWays::planeOffset),
            Way(PLANE_TANGENT, "Plane &tangent to cylinder at point", PLANE_BASE, "Pick a cylinder and a point", SurfaceWays::planeTangent),
            Way(PLANE_OF_CIRCLE, "Plane of &circle", PLANE_BASE, "Pick a circle or an arc edge", SurfaceWays::planeOfCircle),
        ),
    )

    val LINE = HoldTool(
        Commands.ADD_LINE,
        lines(
            LineIds(
                Commands.LINE_ALONG_EDGE,
                Commands.LINE_THROUGH_POINT,
                Commands.LINE_WHERE_PLANES_MEET,
                Commands.LINE_FROM_CYLINDER,
                Commands.LINE_FROM_CIRCLE,
                LINE_FROM_POINTS,
            ),
        ) + listOf(
            Way(LINE_NORMAL, "Line &normal to plane at point", LINE_BASE, "Pick a plane or flat face and a point", SurfaceWays::lineNormal),
            Way(LINE_NORMAL_TO_LINE, "Line normal to l&ine at point", LINE_BASE, "Pick a line and a point", PlaneAtAngle::lineNormal)
                .also { it.says = PlaneAtAngle::says },
            Way(LINE_PARALLEL, "Line parallel through poin&t", LINE_BASE, "Pick a line and a point", SurfaceWays::lineParallel),
            Way(LINE_MIDWAY, "Line mi&dway between 2 lines", LINE_BASE, "Pick 2 parallel lines", SurfaceWays::lineMidway),
        ),
    )

    val POINT = HoldTool(
        Commands.ADD_POINT,
        listOf(
            Way(Commands.POINT_AT_CORNER, "Point at &vertex", POINT_BASE, "Pick a vertex") { session ->
                session.pickedPoints().singleOrNull()?.let(ConstructionPicks::pointAt)
            },
            Way(Commands.POINT_AT_MIDPOINT, "Point at &midpoint", POINT_BASE, "Pick 2 points or a straight edge") {
                LinkedConstruction.linkedMidpointOf(it)
            },
            Way(Commands.POINT_AT_CENTRE, "Point at &centre", POINT_BASE, "Pick a round face, a circle or an arc") {
                ConstructionPicks.centreOf(it)?.let(ConstructionPicks::pointAt)
            }.also { it.offered = ConstructionOffers::centreOffered },
            Way(Commands.POINT_AT_CENTROID, "Point at c&entroid", POINT_BASE, "Pick 3 or more points, or faces") {
                LinkedConstruction.linkedCentroidOf(it)
            }.also { it.offered = ConstructionOffers::centroidOffered },
            Way(POINT_WHERE_LINE_MEETS_PLANE, "Point where &line meets plane", POINT_BASE, "Pick a line and a plane") {
                ConstructionWays.pointWhereLineMeetsPlane(it)?.let(ConstructionPicks::pointAt)
            },
            Way(POINT_WHERE_PLANES_MEET, "Point where &3 planes meet", POINT_BASE, "Pick 3 planes or flat faces") {
                ConstructionWays.pointWhere3PlanesMeet(it)?.let(ConstructionPicks::pointAt)
            },
            Way(POINT_ALONG, "Point &along edge", POINT_BASE, "Pick an edge", SurfaceWays::pointAlong),
        ),
    )

    val ALL = listOf(PLANE, LINE, POINT)

    /** The tool [command] is, where it has a hold menu. */
    fun of(command: String): HoldTool? = ALL.firstOrNull { it.tool == command }

    /** The hold menu, construction's or a sketch's, that has way [command] as a row, and that way. */
    fun menuOf(command: String): Pair<HoldTool, Way>? = (ALL + SketchWays.ALL).firstNotNullOfOrNull { tool ->
        tool.ways.firstOrNull { it.id == command }?.let { tool to it }
    }

    /**
     * Each way's command: offered for the selection where it places something, adding it and selecting it; run where it
     * places nothing yet, it opens as an operation that waits for the rest of its picks (owner report 607).
     */
    val COMMANDS: List<Command> = ALL.flatMap { tool ->
        val icon = checkNotNull(iconOfTool(tool.tool))
        tool.ways.map { way ->
            Command(
                way.id,
                way.title,
                CREATE,
                icon,
                forSelection = true,
                available = { workspace -> workspace.places(way) || workspace.front?.opensAsOperation(way) == true },
                offeredFor = { workspace -> workspace.places(way) },
            ) { it.runWay(way) }
        }
    }

    /**
     * A line's ways, by [ids]: along an edge, through a point or two, where two planes meet, on a round axis. Each runs
     * both ways; one that runs one way, a ray, is a line whose Runs is set so in its inspector (report 608).
     */
    private fun lines(ids: LineIds): List<Way> = listOf(
        Way(ids.alongEdge, "Line along &edge", LINE_BASE, "Pick a straight edge") { session ->
            session.pickedEdge()?.let { ConstructionPicks.lineAlong(it, Direction.BOTH) }?.let { fixed ->
                LinkedConstruction.throughEdge(session) ?: fixed
            }
        },
        Way(ids.throughPoint, "Line through &point", LINE_BASE, "Pick a point") { session ->
            session.constructionInputs().takeIf { it.only(points = 1) }?.points?.single()?.let(ConstructionPicks::lineThrough)
        },
        Way(ids.fromPoints, "Line from &2 points", LINE_BASE, "Pick 2 points") { session ->
            ConstructionWays.lineThrough2(session)?.let { fixed -> LinkedConstruction.throughCorners(session, 2) ?: fixed }
        },
        Way(ids.wherePlanesMeet, "Line where 2 planes &meet", LINE_BASE, "Pick 2 planes or flat faces", ConstructionPicks::lineWhereMeet),
        Way(ids.fromCylinder, "Line from &cylinder", LINE_BASE, "Pick a cylinder, a cone or a hole") { session ->
            session.lineFromRoundFace()
        },
        Way(ids.fromCircle, "Line from ci&rcle", LINE_BASE, "Pick a circle or an arc edge") { session -> session.lineFromCircle() },
    )

    private fun iconOfTool(tool: String): ImageVector? = when (tool) {
        Commands.ADD_PLANE -> iconOf(Datum.Plane())
        Commands.ADD_LINE -> iconOf(Datum.Line())
        Commands.ADD_POINT -> iconOf(Datum.Point())
        else -> null
    }
}

/** The commands of a line's ways. */
private class LineIds(
    val alongEdge: String,
    val throughPoint: String,
    val wherePlanesMeet: String,
    val fromCylinder: String,
    val fromCircle: String,
    val fromPoints: String,
)

/** Whether [way] places something from what is picked in the part in front, outside a sketch. */
private fun Workspace.places(way: Way): Boolean = way.usable?.invoke(this) ?: (
    front?.let { it.view.sketch.feature == null && (way.offered?.invoke(it) ?: (way.datum(it) != null)) } == true
    )

/**
 * A tap on [tool] (docs/ux-standards.md §3): with something picked, the one way that can use it runs at once and says
 * so at the heads-up place; otherwise, nothing picked included, its hold menu opens, the ways the picks fill first lit
 * (report 606).
 */
fun Workspace.tapTool(tool: HoldTool) {
    val session = front ?: return
    val valid = tool.ways.filter { places(it) }.takeIf { session.view.selection != Selection.Empty }.orEmpty()
    val way = valid.singleOrNull() ?: return holdMenus.open(tool, this)
    runWay(way)?.let { session.view.announce(way.says(way.title, it)) }
}

/**
 * Runs [way]: where what is picked places something it is placed at once and selected, and that is returned; otherwise
 * the way opens as an operation that waits for its picks (owner report 607).
 */
fun Workspace.runWay(way: Way): Datum? {
    val session = front ?: return null
    val datum = if (places(way)) way.datum(session) else null
    if (datum != null) session.add(way.base, ConstructionFeature(datum)) else session.openConstruct(way)
    return datum
}

/** The hold menu open now, if one is, and the row lit in it, which Enter runs. */
class HoldMenus {
    var open: HoldTool? by mutableStateOf(null)
        private set
    var lit: Int by mutableStateOf(0)
        private set

    /** The tools whose buttons are on a bar now, a menu of theirs opening under the button. */
    val onBar = mutableStateListOf<HoldTool>()

    /** Opens [tool]'s menu, its first way that can run lit. */
    fun open(tool: HoldTool, workspace: Workspace? = null) {
        open = tool
        lit = workspace?.let { tool.ways.indexOfFirst(it::places).coerceAtLeast(0) } ?: 0
    }

    fun close() {
        open = null
    }

    /** Lights the row [steps] from the one lit, round from the last to the first. */
    fun step(steps: Int) {
        val tool = open ?: return
        lit = (lit + steps).mod(tool.ways.size)
    }

    /** Runs [way] of the menu open in [workspace], where it can run or open as an operation, and closes the menu. */
    fun run(workspace: Workspace, way: Way) {
        if (!workspace.available(way.id)) return
        close()
        workspace.runCommand(way.id)
    }

    /**
     * What [keys] do while a menu is open: Up and Down move the lit row, Enter runs it, a row's letter runs that row;
     * returns whether they did anything. Escape is every popup's, closing the newest.
     */
    fun keys(workspace: Workspace, keys: String): Boolean {
        val tool = open ?: return false
        return when (keys) {
            UP -> true.also { step(-1) }
            DOWN -> true.also { step(1) }
            ENTER -> true.also { run(workspace, tool.ways[lit]) }
            else -> keys.singleOrNull()?.let { key -> tool.ways.firstOrNull { it.letter == key } }?.let { way ->
                run(workspace, way)
                true
            } ?: false
        }
    }
}

private const val CREATE = "Create"
private const val PLANE_BASE = "plane"
private const val LINE_BASE = "line"
private const val POINT_BASE = "point"
private const val UP = "Up"
private const val DOWN = "Down"
private const val ENTER = "Enter"
