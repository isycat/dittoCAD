package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.FaceLink
import dittocad.model.document.FixedPlane
import dittocad.model.document.PLANE_PLACES
import dittocad.model.document.PartId
import dittocad.model.evaluation.Tie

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

    /** The link parts it ties what it makes with, to what is picked (CON-03); null where it ties nothing. */
    internal var ties: ((Session) -> List<Tie>?)? = null

    /** What the heads-up place says as it places a datum, where that is more than its [title]: what it was measured from. */
    internal var says: (String, Datum) -> String = { title, _ -> title }

    /**
     * The kind of construction geometry it makes, as it starts, whatever is picked: its values ([values]) are the way's
     * as a tool, so an MCP client sets them as the inspector does. Null for one whose kind depends on what is picked.
     */
    internal var makes: Datum? = null

    /**
     * What it reads from the selection, at most, of each kind: what is picked is a start on it where it is a part of
     * one of these, so its tool is offered for that selection to go on picking in (owner, 2026-11-20).
     */
    internal var takes: List<Takes> = emptyList()
        private set

    /** Sets what it reads, [takes], one set or each of several it reads either of. */
    internal fun taking(vararg takes: Takes): Way = also { this.takes = takes.toList() }

    /** Whether the way can run now, for a way that places nothing from the selection: a sketch tool's, which draws. */
    internal var usable: ((Workspace) -> Boolean)? = null

    /** The way's name as it reads, the same on its menu row, in the palette, the undo list and the heads-up pulse. */
    val title: String = marked.replace("&", "")

    /** The letter that runs it from the hold menu, upper case. */
    val letter: Char = marked[marked.indexOf('&') + 1].uppercaseChar()
}

/** How a tool done more than one way offers its ways (docs/ux-standards.md §3); each tool says which it is. */
enum class HoldKind {
    /** A tap takes its first way; its hold menu lists every way: the sketch's drawing tools. */
    EVERY_WAY,

    /**
     * A tap runs the way the selection infers, or opens the tool, its way chosen in it; its hold menu, by its key or its
     * button held, lists first the tool, "Create ... from ...", then every way: the construction tools.
     */
    INFERRED,
}

/**
 * A tool done more than one way: its own command [tool], its [ways], and how it offers them, [kind]. A tool whose ways are
 * inferred names what it makes, [makes] ("line"), for its [opener], the command that opens it with its way to choose.
 */
class HoldTool(val tool: String, val ways: List<Way>, val kind: HoldKind = HoldKind.EVERY_WAY, makes: String = "") {
    /** The ways by id; the first of an id. */
    val waysById: Map<String, Way> by lazy { ways.asReversed().associateBy { it.id } }

    /** The tool opened with no way chosen yet, as a row of its hold menu and a command: "Create line from ...". */
    val opener: Way? = if (kind == HoldKind.INFERRED) {
        val label = Language.spoken.createFrom(makes)
        // Its letter is one no way of the tool has, as in the tool its ways' letters choose them.
        val at = mnemonicsOf(ways.map { it.letter.toString() } + label).last()
        val needs = Language.spoken.pickWhatToMakeTheFrom(makes)
        Way("$tool$OPENER", markedAt(label, at), ways.first().base, needs) { null }
    } else {
        null
    }

    /** The open tool's name, at the head of its panel: "Construction line". */
    val title: String = "Construction $makes"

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
    const val PLANE_SQUARE_TO_CURVE = "create.plane-square-to-curve"
    const val LINE_NORMAL = "create.line-normal"
    const val LINE_NORMAL_TO_LINE = "create.line-normal-to-line"
    const val LINE_PARALLEL = "create.line-parallel"
    const val LINE_MIDWAY = "create.line-midway"
    const val LINE_TANGENT_TO_CURVE = "create.line-tangent-to-curve"
    const val PLANE_OF_CIRCLE = "create.plane-of-circle"
    const val POINT_ALONG = "create.point-along"
    const val POINT_WHERE_LINE_MEETS_PLANE = "create.point-where-line-meets-plane"
    const val POINT_WHERE_PLANES_MEET = "create.point-where-planes-meet"

    val PLANE by spoken {
        HoldTool(
            Commands.ADD_PLANE,
            listOf(
                Way(
                    Commands.PLANE_ON_FACE,
                    Language.spoken.planeOnFace(),
                    PLANE_BASE,
                    Language.spoken.pickAFlatFace(),
                    SurfaceWays::planeOnFace,
                )
                    .also { it.makes = Samples.ON_FACE }
                    .taking(Takes(planes = 1)),
                Way(
                    Commands.PLANE_THROUGH_POINTS,
                    Language.spoken.planeFrom3Points(),
                    PLANE_BASE,
                    Language.spoken.pick3Points(),
                ) { session ->
                    session.constructionInputs().takeIf {
                        it.only(points = 3)
                    }?.points?.let(ConstructionPicks::planeThrough)?.let { fixed ->
                        LinkedConstruction.throughCorners(session, PLANE_PLACES) ?: fixed
                    }
                }.also { it.ties = MoreConstructionTies::planeThroughPoints }.taking(Takes(points = PLANE_PLACES)),
                Way(
                    PLANE_THROUGH_LINE_AND_POINT,
                    Language.spoken.planeThroughLineAndPoint(),
                    PLANE_BASE,
                    Language.spoken.pickALineAndAPoint(),
                ) { session ->
                    ConstructionWays.planeThroughLineAndPoint(session)?.let { fixed -> LinkedConstruction.throughEdge(session) ?: fixed }
                }.also { it.ties = ConstructionTies::planeThroughLineAndPoint }.taking(Takes(lines = 1, points = 1)),
                Way(
                    PLANE_THROUGH_LINES,
                    Language.spoken.planeThrough2Lines(),
                    PLANE_BASE,
                    Language.spoken.pick2LinesInOnePlane(),
                ) { session ->
                    ConstructionWays.planeThrough2Lines(session)?.let { LinkedWays.throughTwoEdges(session, it) }
                }.also { it.ties = ConstructionTies::planeThrough2Lines }.taking(Takes(lines = 2)),
                Way(
                    PLANE_NORMAL_TO_LINE,
                    Language.spoken.planeNormalToLineAtPoint(),
                    PLANE_BASE,
                    Language.spoken.pickALineAndAPoint2(),
                    ConstructionWays::planeNormalToLine,
                ).also { it.ties = ConstructionTies::planeNormalToLine }.taking(Takes(lines = 1, points = 1)),
                Way(
                    PLANE_PARALLEL_THROUGH_POINT,
                    Language.spoken.planeParallelThroughPoint(),
                    PLANE_BASE,
                    Language.spoken.pickAPlaneOrFlatFace(),
                    ConstructionWays::planeParallelThroughPoint,
                ).also { it.ties = ConstructionTies::planeParallelThroughPoint }.taking(Takes(planes = 1, points = 1)),
                Way(
                    PLANE_MIDWAY,
                    Language.spoken.planeMidwayBetween2Planes(),
                    PLANE_BASE,
                    Language.spoken.pick2ParallelPlanesOrFlat(),
                    ConstructionWays::planeMidway,
                ).also { it.ties = ConstructionTies::planeMidway }.taking(Takes(planes = 2)),
                Way(
                    PLANE_AT_ANGLE,
                    Language.spoken.planeAtAngleAboutLine(),
                    PLANE_BASE,
                    Language.spoken.pickALineOrAStraight(),
                    PlaneAtAngle::of,
                ).also {
                    it.ties = PlaneAtAngle::ties
                    it.says = PlaneAtAngle::says
                    it.makes = Samples.atAngle(PlaneAtAngle.START, line = false)
                }.taking(Takes(lines = 1)),
                Way(
                    PLANE_OFFSET,
                    Language.spoken.planeOffsetFromPlane(),
                    PLANE_BASE,
                    Language.spoken.pickAConstructionPlane(),
                    SurfaceWays::planeOffset,
                )
                    .also {
                        it.ties = SurfaceWays::planeOffsetTies
                        it.makes = Samples.OFFSET
                    }
                    .taking(Takes(planes = 1)),
                Way(
                    PLANE_TANGENT,
                    Language.spoken.planeTangentToCylinderAtPoint(),
                    PLANE_BASE,
                    Language.spoken.pickACylinderAndAPoint(),
                    SurfaceWays::planeTangent,
                )
                    .also { it.ties = SurfaceWays::planeTangentTies }
                    .taking(Takes(round = 1, points = 1)),
                Way(
                    PLANE_SQUARE_TO_CURVE,
                    Language.spoken.planeSquareToCUrveAt(),
                    PLANE_BASE,
                    Language.spoken.pickACurvedEdgeAndA(),
                    CurveWays::planeSquareToCurve,
                ).also { it.ties = CurveWays::planeSquareToCurveTies }.taking(Takes(round = 1, points = 1)),
                Way(
                    PLANE_OF_CIRCLE,
                    Language.spoken.planeOfCircle(),
                    PLANE_BASE,
                    Language.spoken.pickACircleOrAnArc(),
                ) { session -> SurfaceWays.planeOfCircle(session)?.let { LinkedWays.ofCircle(session, it) } }.taking(Takes(round = 1)),
            ),
            HoldKind.INFERRED,
            "plane",
        )
    }

    val LINE by spoken {
        HoldTool(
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
                Way(
                    LINE_NORMAL,
                    Language.spoken.lineNormalToPlaneAtPoint(),
                    LINE_BASE,
                    Language.spoken.pickAPlaneOrFlatFace(),
                    SurfaceWays::lineNormal,
                )
                    .also { it.ties = MoreConstructionTies::lineNormal }
                    .taking(Takes(planes = 1, points = 1)),
                Way(
                    LINE_NORMAL_TO_LINE,
                    Language.spoken.lineNormalToLIneAt(),
                    LINE_BASE,
                    Language.spoken.pickALineAndAPoint2(),
                    PlaneAtAngle::lineNormal,
                )
                    .also {
                        it.ties = PlaneAtAngle::lineNormalTies
                        it.says = PlaneAtAngle::says
                        it.makes = Samples.atAngle(PlaneAtAngle.LINE_START, line = true)
                    }.taking(Takes(lines = 1, points = 1)),
                Way(
                    LINE_PARALLEL,
                    Language.spoken.lineParallelThroughPoinT(),
                    LINE_BASE,
                    Language.spoken.pickALineAndAPoint2(),
                    SurfaceWays::lineParallel,
                )
                    .also { it.ties = MoreConstructionTies::lineParallel }
                    .taking(Takes(lines = 1, points = 1)),
                Way(
                    LINE_MIDWAY,
                    Language.spoken.lineMiDwayBetween2Lines(),
                    LINE_BASE,
                    Language.spoken.pick2ParallelLines(),
                    SurfaceWays::lineMidway,
                )
                    .also { it.ties = MoreConstructionTies::lineMidway }
                    .taking(Takes(lines = 2)),
                Way(
                    LINE_TANGENT_TO_CURVE,
                    Language.spoken.lineTangentToCUrveAt(),
                    LINE_BASE,
                    Language.spoken.pickACurvedEdgeAndA(),
                    CurveWays::lineTangentToCurve,
                ).also { it.ties = CurveWays::lineTangentToCurveTies }.taking(Takes(round = 1, points = 1)),
            ),
            HoldKind.INFERRED,
            "line",
        )
    }

    val POINT by spoken {
        HoldTool(
            Commands.ADD_POINT,
            listOf(
                Way(Commands.POINT_AT_CORNER, Language.spoken.pointAtVertex(), POINT_BASE, Language.spoken.pickAVertex()) { session ->
                    LinkedConstruction.linkedCornerOf(session)
                }.taking(Takes(points = 1)),
                Way(Commands.POINT_AT_MIDPOINT, Language.spoken.pointAtMidpoint(), POINT_BASE, Language.spoken.pick2PointsOrAStraight()) {
                    LinkedConstruction.linkedMidpointOf(it)
                }.also { it.ties = MoreConstructionTies::pointMidway }.taking(Takes(points = 2), Takes(lines = 1)),
                Way(Commands.POINT_AT_CENTRE, Language.spoken.pointAtCentre(), POINT_BASE, Language.spoken.pickARoundFaceACircle()) {
                    LinkedConstruction.linkedCentreOf(it)
                }.also { it.offered = ConstructionOffers::centreOffered }.taking(Takes(round = 1)),
                Way(Commands.POINT_AT_CENTROID, Language.spoken.pointAtCEntroid(), POINT_BASE, Language.spoken.pick3OrMorePointsOr()) {
                    LinkedConstruction.linkedCentroidOf(it)
                }.also {
                    it.offered = ConstructionOffers::centroidOffered
                    it.ties = MoreConstructionTies::pointAtCentroid
                }
                    .taking(Takes(points = Takes.ANY), Takes(planes = Takes.ANY, round = Takes.ANY)),
                Way(
                    POINT_WHERE_LINE_MEETS_PLANE,
                    Language.spoken.pointWhereLineMeetsPlane(),
                    POINT_BASE,
                    Language.spoken.pickALineAndAPlane(),
                ) {
                    ConstructionWays.pointWhereLineMeetsPlane(it)?.let(ConstructionPicks::pointAt)
                }.also { it.ties = ConstructionTies::pointWhereLineMeetsPlane }.taking(Takes(lines = 1, planes = 1)),
                Way(
                    POINT_WHERE_PLANES_MEET,
                    Language.spoken.pointWhere3PlanesMeet(),
                    POINT_BASE,
                    Language.spoken.pick3PlanesOrFlatFaces(),
                ) {
                    ConstructionWays.pointWhere3PlanesMeet(it)?.let { at ->
                        LinkedWays.whereFacesMeet(it, at, ConstructionPicks.pointAt(at))
                    }
                }.also { it.ties = ConstructionTies::pointWhere3PlanesMeet }.taking(Takes(planes = THREE)),
                Way(POINT_ALONG, Language.spoken.pointAlongEdge(), POINT_BASE, Language.spoken.pickAnEdge(), SurfaceWays::pointAlong)
                    .also { it.makes = Samples.ALONG }
                    .taking(Takes(lines = 1), Takes(round = 1)),
            ),
            HoldKind.INFERRED,
            "point",
        )
    }

    val ALL by spoken { listOf(PLANE, LINE, POINT) }

    /** The tool [command] is, where it has a hold menu. */
    fun of(command: String): HoldTool? = ALL.firstOrNull { it.tool == command }

    /** The hold menu of tool [command], construction's or a sketch's, where it has one. */
    fun menuFor(command: String): HoldTool? = (ALL + SketchWays.ALL).firstOrNull { it.tool == command }

    /** The construction tool [way] is a way of. */
    fun toolOf(way: Way): HoldTool? = ALL.firstOrNull { way in it.ways }

    /** The hold menu, construction's or a sketch's, that has way [command] as a row, and that way. */
    fun menuOf(command: String): Pair<HoldTool, Way>? = (ALL + SketchWays.ALL).firstNotNullOfOrNull { tool ->
        tool.waysById[command]?.let { tool to it }
    }

    /**
     * Each way's command: offered for the selection where it places something, adding it and selecting it; run where it
     * places nothing yet, it opens as an operation that waits for the rest of its picks (owner report 607).
     */
    val COMMANDS: List<Command> = ALL.flatMap { tool ->
        val icon = checkNotNull(iconOfTool(tool.tool))
        val opener = checkNotNull(tool.opener)
        // The tool itself, its way chosen in it or inferred from what is picked; offered beside a selection that is a
        // start on one of its ways where none places anything yet: a vertex alone, for a plane (owner, 2026-11-20).
        val opens = Command(
            opener.id,
            opener.title,
            CREATE,
            icon,
            forSelection = true,
            available = { it.front?.opensConstructTool == true },
            offeredFor = { it.startsOn(tool) },
        ) {
            it.front?.openConstruct(tool, null)
        }
        listOf(opens) + tool.ways.map { way ->
            Command(
                way.id,
                way.title,
                CREATE,
                icon,
                forSelection = true,
                available = { workspace -> workspace.places(way) || workspace.front?.opensAsOperation(way) == true },
                offeredFor = { workspace -> workspace.places(way) },
                makes = (way.makes ?: Samples.of(way.base))?.let(::ConstructionFeature),
            ) { it.runWay(way) }
        }
    }

    /**
     * A line's ways, by [ids]: along an edge, through a point or two, where two planes meet, on a round axis. Each runs
     * both ways; one that runs one way, a ray, is a line whose Runs is set so in its inspector (report 608).
     */
    private fun lines(ids: LineIds): List<Way> = listOf(
        Way(ids.alongEdge, Language.spoken.lineAlongEdge(), LINE_BASE, Language.spoken.pickAStraightEdge()) { session ->
            session.pickedEdge()?.let { ConstructionPicks.lineAlong(it, Direction.BOTH) }?.let { fixed ->
                LinkedConstruction.throughEdge(session) ?: fixed
            }
        }.taking(Takes(lines = 1)),
        Way(ids.throughPoint, Language.spoken.lineThroughPoint(), LINE_BASE, Language.spoken.pickAPoint()) { session ->
            session.constructionInputs().takeIf { it.only(points = 1) }?.points?.single()?.let(ConstructionPicks::lineThrough)
        }.also { it.ties = MoreConstructionTies::lineThroughPoint }.taking(Takes(points = 1)),
        Way(ids.fromPoints, Language.spoken.lineFrom2Points(), LINE_BASE, Language.spoken.pick2Points()) { session ->
            ConstructionWays.lineThrough2(session)?.let { fixed -> LinkedConstruction.throughCorners(session, 2) ?: fixed }
        }.also { it.ties = ConstructionTies::lineThrough2 }.taking(Takes(points = 2)),
        Way(ids.wherePlanesMeet, Language.spoken.lineWhere2PlanesMeet(), LINE_BASE, Language.spoken.pick2PlanesOrFlatFaces()) { session ->
            ConstructionPicks.lineWhereMeet(session)?.let { LinkedWays.whereTwoFacesMeet(session, it) }
        }.also { it.ties = ConstructionTies::lineWherePlanesMeet }
            .taking(Takes(planes = 2)),
        Way(ids.fromCylinder, Language.spoken.lineFromCylinder(), LINE_BASE, Language.spoken.pickACylinderAConeOr()) { session ->
            session.lineFromRoundFace()
        }.taking(Takes(round = 1)),
        Way(ids.fromCircle, Language.spoken.lineFromCiRcle(), LINE_BASE, Language.spoken.pickACircleOrAnArc()) { session ->
            session.lineFromCircle()
        }
            .taking(Takes(round = 1)),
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
    front?.let { it.view.sketch.feature == null && (way.offered?.invoke(it) ?: waysPlaced.of(it, way)) } == true
    )

/**
 * Whether each way places a datum from what is picked, found once for each pick in each evaluation: a click asked every
 * way twice over and more, the action bar's and the hold menus' questions, each building its datum, its corners and
 * links found on the window's thread (a 53 ms click frame on the Wabeco support, 2026-11-26). Counted in [built].
 */
internal class WaysPlaced {
    private var asked: Asked? = null
    private val placed = HashMap<Way, Boolean>()

    /** How many datums the ways built to answer whether they place one. */
    var built = 0L
        private set

    fun of(session: Session, way: Way): Boolean {
        val now = Asked(session, session.view.selection, session.evaluation, session.document)
        if (asked?.isAsOf(now) != true) {
            placed.clear()
            asked = now
        }
        return placed.getOrPut(way) {
            built++
            way.datum(session) != null
        }
    }

    /** What the ways are asked about: the same session, picks, evaluation and document, each the very same. */
    private class Asked(val session: Session, val selection: Selection, val evaluation: Any, val document: Any) {
        fun isAsOf(other: Asked) = session === other.session && evaluation === other.evaluation &&
            document === other.document && selection == other.selection
    }
}

/**
 * Whether what is picked is a start on a way of [tool], its first picks, and no way of it places anything from them yet:
 * the tool is offered for it, to go on picking in it (owner, 2026-11-20). One vertex is a start on a plane from 3 points,
 * through a line and a point, parallel through a point and the rest.
 */
fun Workspace.startsOn(tool: HoldTool): Boolean {
    val session = front ?: return false
    if (session.view.sketch.feature != null || session.view.selection == Selection.Empty || tool.ways.any { places(it) }) return false
    val inputs = session.constructionInputs()
    return tool.ways.any { way -> way.takes.any(inputs::startOn) }
}

/** The ways of [tool] what is picked places, in the tool's order: none with nothing picked. */
fun Workspace.inferredWays(tool: HoldTool): List<Way> =
    if (front?.view?.selection == Selection.Empty) emptyList() else tool.ways.filter { places(it) }

/**
 * Whether [tool] has a hold menu now: always, whatever is picked, nothing included (owner, 2026-11-20). Kept as a
 * question so a tool without one says so in one place.
 */
@Suppress("UnusedReceiverParameter")
fun Workspace.hasHoldMenu(tool: HoldTool): Boolean = tool.ways.isNotEmpty()

/**
 * The rows of [tool]'s hold menu: an inferred tool's "Create ... from ...", which opens the tool, first (owner,
 * 2026-11-20), then every way, in the tool's order, so no row moves, vanishes or greys out with what is picked.
 */
@Suppress("UnusedReceiverParameter")
fun Workspace.holdRows(tool: HoldTool): List<Way> = listOfNotNull(tool.opener) + tool.ways

/**
 * A tap on [tool] (docs/ux-standards.md §3): the one method what is picked places runs at once and says so at the
 * heads-up place; where several do, or none, nothing picked included, the tool opens, its method chosen in it or
 * inferred from the picks made in it.
 */
fun Workspace.tapTool(tool: HoldTool) {
    val session = front ?: return
    val way = inferredWays(tool).singleOrNull() ?: return session.openConstruct(tool, null)
    runWay(way)?.let { session.view.announce(way.says(way.title, it)) }
}

/**
 * Runs [way]: where what is picked places something it is placed at once and selected, and that is returned; otherwise
 * the way opens as an operation that waits for its picks (owner report 607).
 */
fun Workspace.runWay(way: Way): Datum? {
    val session = front ?: return null
    val datum = if (places(way)) way.datum(session) else null
    if (datum != null) {
        session.tiedMade(way, datum)?.let { (made, tied) -> session.add(way.base, made, tied = tied) }
            ?: session.add(way.base, session.constructionMade(datum))
    } else {
        HoldTools.toolOf(way)?.let { session.openConstruct(it, way) }
    }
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

    /** Opens [tool]'s menu: an inferred tool's with "Create ... from ..." lit; every method's with its first row the picks place lit. */
    fun open(tool: HoldTool, workspace: Workspace) {
        val rows = workspace.holdRows(tool)
        open = tool
        lit = if (tool.opener != null) 0 else rows.indexOfFirst(workspace::places).coerceAtLeast(0)
    }

    fun close() {
        open = null
    }

    /** Lights the row [steps] from the one lit, of [rows] rows, round from the last to the first. */
    private fun step(steps: Int, rows: Int) {
        lit = (lit + steps).mod(rows)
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
        val rows = open?.let(workspace::holdRows) ?: return false
        return when (keys) {
            UP -> true.also { step(-1, rows.size) }
            DOWN -> true.also { step(1, rows.size) }
            ENTER -> true.also { rows.getOrNull(lit)?.let { run(workspace, it) } }
            else -> keys.singleOrNull()?.let { key -> rows.firstOrNull { it.letter == key } }?.let { way ->
                run(workspace, way)
                true
            } ?: false
        }
    }
}

private val CREATE: String get() = Language.spoken.create()
private const val OPENER = ".from"
private const val PLANE_BASE = "plane"
private const val LINE_BASE = "line"
private const val POINT_BASE = "point"
private const val THREE = 3
private const val UP = "Up"
private val DOWN: String get() = Language.spoken.down()
private val ENTER: String get() = Language.spoken.enter()

/**
 * Construction geometry of each kind a way makes, standing for what it makes from any picks: what it places by is a
 * stand-in, its values (the number it is made around, how a line runs, how a plane cuts) are those it starts with.
 */
private object Samples {
    private val AT_ZERO = listOf(0.0, 0.0, 0.0)
    private val UP = listOf(0.0, 0.0, 1.0)
    private val ACROSS = listOf(1.0, 0.0, 0.0)
    private val FACE = FaceLink(BodyId(""), "")
    private val PLACE = Anchor.Corner(PartId(""), listOf(FACE), AT_ZERO)

    val ON_FACE = Datum.OnFace(FACE, listOf("0 mm", "0 mm", SurfaceWays.ON_FACE))
    val OFFSET = Datum.Fixed(FixedPlane(AT_ZERO, ACROSS, UP), listOf("0 mm", "0 mm", SurfaceWays.FROM_PLANE))
    val ALONG = Datum.Between(listOf(PLACE), along = SurfaceWays.PORTION)

    fun atAngle(angle: String, line: Boolean) = Datum.AtAngle(AT_ZERO, UP, ACROSS, angle, line = line)

    /** What a way of [base] makes where its kind is not set: a plane, a line or a point through places picked. */
    fun of(base: String): Datum? = when (base) {
        PLANE_BASE -> Datum.Through(List(PLANE_PLACES) { PLACE })
        LINE_BASE -> Datum.Through(List(2) { PLACE })
        else -> null
    }
}
