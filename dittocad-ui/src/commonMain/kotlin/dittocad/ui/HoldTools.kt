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
class Way(val id: String, val marked: String, internal val base: String, internal val datum: (Session) -> Datum?) {
    internal var offered: ((Session) -> Boolean)? = null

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
    const val RAY_FROM_POINTS = "create.ray-from-points"
    const val PLANE_THROUGH_LINE_AND_POINT = "create.plane-through-line-and-point"
    const val PLANE_THROUGH_LINES = "create.plane-through-lines"
    const val PLANE_NORMAL_TO_LINE = "create.plane-normal-to-line"
    const val PLANE_PARALLEL_THROUGH_POINT = "create.plane-parallel-through-point"
    const val PLANE_MIDWAY = "create.plane-midway"
    const val POINT_WHERE_LINE_MEETS_PLANE = "create.point-where-line-meets-plane"
    const val POINT_WHERE_PLANES_MEET = "create.point-where-planes-meet"

    val PLANE = HoldTool(
        Commands.ADD_PLANE,
        listOf(
            Way(Commands.PLANE_ON_FACE, "Plane on &face", PLANE_BASE) { it.pickedFace()?.let(ConstructionPicks::planeOn) },
            Way(Commands.PLANE_THROUGH_POINTS, "Plane from &3 points", PLANE_BASE) { session ->
                session.constructionInputs().takeIf { it.only(points = 3) }?.points?.let(ConstructionPicks::planeThrough)?.let { fixed ->
                    LinkedConstruction.throughCorners(session, PLANE_PLACES) ?: fixed
                }
            },
            Way(PLANE_THROUGH_LINE_AND_POINT, "Plane through &line and point", PLANE_BASE) { session ->
                ConstructionWays.planeThroughLineAndPoint(session)?.let { fixed -> LinkedConstruction.throughEdge(session) ?: fixed }
            },
            Way(PLANE_THROUGH_LINES, "Plane through &2 lines", PLANE_BASE, ConstructionWays::planeThrough2Lines),
            Way(PLANE_NORMAL_TO_LINE, "Plane &normal to line at point", PLANE_BASE, ConstructionWays::planeNormalToLine),
            Way(
                PLANE_PARALLEL_THROUGH_POINT,
                "Plane parallel through &point",
                PLANE_BASE,
                ConstructionWays::planeParallelThroughPoint,
            ),
            Way(PLANE_MIDWAY, "Plane &midway between 2 planes", PLANE_BASE, ConstructionWays::planeMidway),
        ),
    )

    val LINE = HoldTool(
        Commands.ADD_LINE,
        linesNamed(
            "Line",
            LINE_BASE,
            LineIds(
                Commands.LINE_ALONG_EDGE,
                Commands.LINE_THROUGH_POINT,
                Commands.LINE_WHERE_PLANES_MEET,
                Commands.LINE_FROM_CYLINDER,
                Commands.LINE_FROM_CIRCLE,
                LINE_FROM_POINTS,
            ),
            ray = false,
        ),
    )

    val RAY = HoldTool(
        Commands.ADD_RAY,
        linesNamed(
            "Ray",
            RAY_BASE,
            LineIds(
                Commands.RAY_ALONG_EDGE,
                Commands.RAY_THROUGH_POINT,
                Commands.RAY_WHERE_PLANES_MEET,
                Commands.RAY_FROM_CYLINDER,
                Commands.RAY_FROM_CIRCLE,
                RAY_FROM_POINTS,
            ),
            ray = true,
        ),
    )

    val POINT = HoldTool(
        Commands.ADD_POINT,
        listOf(
            Way(Commands.POINT_AT_CORNER, "Point at &vertex", POINT_BASE) { session ->
                session.pickedPoints().singleOrNull()?.let(ConstructionPicks::pointAt)
            },
            Way(Commands.POINT_AT_MIDPOINT, "Point at &midpoint", POINT_BASE) {
                LinkedConstruction.linkedMidpointOf(it)
            },
            Way(Commands.POINT_AT_CENTRE, "Point at &centre", POINT_BASE) {
                ConstructionPicks.centreOf(it)?.let(ConstructionPicks::pointAt)
            }.also { it.offered = ConstructionOffers::centreOffered },
            Way(Commands.POINT_AT_CENTROID, "Point at c&entroid", POINT_BASE) {
                LinkedConstruction.linkedCentroidOf(it)
            }.also { it.offered = ConstructionOffers::centroidOffered },
            Way(POINT_WHERE_LINE_MEETS_PLANE, "Point where &line meets plane", POINT_BASE) {
                ConstructionWays.pointWhereLineMeetsPlane(it)?.let(ConstructionPicks::pointAt)
            },
            Way(POINT_WHERE_PLANES_MEET, "Point where &3 planes meet", POINT_BASE) {
                ConstructionWays.pointWhere3PlanesMeet(it)?.let(ConstructionPicks::pointAt)
            },
        ),
    )

    val ALL = listOf(PLANE, LINE, RAY, POINT)

    /** The tool [command] is, where it has a hold menu. */
    fun of(command: String): HoldTool? = ALL.firstOrNull { it.tool == command }

    /** Each way's command: offered for the selection where it places something, adding it and selecting it. */
    val COMMANDS: List<Command> = ALL.flatMap { tool ->
        val icon = checkNotNull(iconOfTool(tool.tool))
        tool.ways.map { way ->
            Command(way.id, way.title, CREATE, icon, forSelection = true, available = { workspace -> workspace.places(way) }) {
                val session = checkNotNull(it.front)
                way.datum(session)?.let { session.add(way.base, ConstructionFeature(it)) }
            }
        }
    }

    /** A line's ways, or a ray's from its point, by [ids]: along an edge, through a point or two, where two planes meet, on a round axis. */
    private fun linesNamed(word: String, base: String, ids: LineIds, ray: Boolean): List<Way> {
        val runs: (Datum) -> Datum = { line ->
            when {
                !ray -> line
                line is Datum.Line -> line.copy(runs = Direction.ALONG)
                line is Datum.OnAxis -> line.copy(runs = Direction.ALONG)
                line is Datum.FixedLine -> line.copy(runs = Direction.ALONG)
                else -> line
            }
        }
        return listOf(
            Way(ids.alongEdge, "$word along &edge", base) { session ->
                val runs = if (ray) Direction.ALONG else Direction.BOTH
                session.pickedEdge()?.let { ConstructionPicks.lineAlong(it, runs) }?.let { fixed ->
                    LinkedConstruction.throughEdge(session, runs) ?: fixed
                }
            },
            Way(ids.throughPoint, "$word through &point", base) { session ->
                session.constructionInputs().takeIf {
                    it.only(points = 1)
                }?.points?.single()?.let(ConstructionPicks::lineThrough)?.let(runs)
            },
            Way(ids.fromPoints, "$word from &2 points", base) { session ->
                ConstructionWays.lineThrough2(session, ray)?.let { fixed ->
                    LinkedConstruction.throughCorners(session, 2, if (ray) Direction.ALONG else Direction.BOTH) ?: fixed
                }
            },
            Way(ids.wherePlanesMeet, "$word where 2 planes &meet", base) { session -> ConstructionPicks.lineWhereMeet(session)?.let(runs) },
            Way(ids.fromCylinder, "$word from &cylinder", base) { session -> session.lineFromRoundFace()?.let(runs) },
            Way(ids.fromCircle, "$word from ci&rcle", base) { session -> session.lineFromCircle()?.let(runs) },
        )
    }

    private fun iconOfTool(tool: String): ImageVector? = when (tool) {
        Commands.ADD_PLANE -> iconOf(Datum.Plane())
        Commands.ADD_LINE -> iconOf(Datum.Line())
        Commands.ADD_RAY -> iconOf(Datum.Line(runs = Direction.ALONG))
        Commands.ADD_POINT -> iconOf(Datum.Point())
        else -> null
    }
}

/** The commands of a line's or a ray's ways. */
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
 * so at the heads-up place; where several can, the hold menu opens with only those lit; where none can, or nothing is
 * picked, [own] places it the tool's own way.
 */
fun Workspace.tapTool(tool: HoldTool, own: () -> Unit) {
    val session = front ?: return
    val valid = tool.ways.filter { places(it) }
    when {
        session.view.selection == Selection.Empty || valid.isEmpty() -> own()
        valid.size == 1 -> {
            val way = valid.single()
            runCommand(way.id)
            session.view.announce(way.title)
        }
        else -> holdMenus.open(tool)
    }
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

    /** Runs [way] of the menu open in [workspace], where it can run, and closes the menu. */
    fun run(workspace: Workspace, way: Way) {
        if (!workspace.places(way)) return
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
private const val RAY_BASE = "ray"
private const val POINT_BASE = "point"
private const val UP = "Up"
private const val DOWN = "Down"
private const val ENTER = "Enter"
