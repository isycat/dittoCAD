package dittocad.model.document

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline

/** A drawing's identity in its document: assigned once, never reused, kept through every edit and every save. */
@Serializable
@JvmInline
value class DrawingId(val value: String) {
    override fun toString(): String = value
}

/** A view's identity within its drawing: assigned once, never reused. */
@Serializable
@JvmInline
value class ViewId(val value: String) {
    override fun toString(): String = value
}

/** A dimension's identity within its drawing: assigned once, never reused. */
@Serializable
@JvmInline
value class DimensionId(val value: String) {
    override fun toString(): String = value
}

/** The paper sizes a drawing's sheet can have, [width] by [height] in millimetres, upright. */
@Serializable
enum class SheetSize(val width: Int, val height: Int) {
    @SerialName("A4")
    A4(A4_WIDTH, A4_HEIGHT),

    @SerialName("A3")
    A3(A3_WIDTH, A3_HEIGHT),

    @SerialName("A2")
    A2(A2_WIDTH, A2_HEIGHT),

    @SerialName("A1")
    A1(A1_WIDTH, A1_HEIGHT),

    @SerialName("A0")
    A0(A0_WIDTH, A0_HEIGHT),
}

// ISO 216's A sizes, in millimetres.
private const val A4_WIDTH = 210
private const val A4_HEIGHT = 297
private const val A3_WIDTH = 297
private const val A3_HEIGHT = 420
private const val A2_WIDTH = 420
private const val A2_HEIGHT = 594
private const val A1_WIDTH = 594
private const val A1_HEIGHT = 841
private const val A0_WIDTH = 841
private const val A0_HEIGHT = 1189

/**
 * Where a view projected from another is placed: in first-angle projection, used across Europe (ISO 128), a view from the
 * left stands on the right; in third-angle, used in North America (ASME Y14.3), it stands on the left.
 */
@Serializable
enum class ProjectionAngle {
    @SerialName("first")
    FIRST,

    @SerialName("third")
    THIRD,
}

/** Which way a base view looks at the part, along the part's own axes. */
@Serializable
enum class ViewDirection {
    /** Looking along +Y, Z up. */
    @SerialName("front")
    FRONT,

    @SerialName("back")
    BACK,

    /** Looking down along -Z, Y away. */
    @SerialName("top")
    TOP,

    @SerialName("bottom")
    BOTTOM,

    /** Looking along +X from its left side, Z up. */
    @SerialName("left")
    LEFT,

    @SerialName("right")
    RIGHT,

    /** Looking down the diagonal from +X, -Y, +Z, Z up. */
    @SerialName("isometric")
    ISOMETRIC,
}

/** The side of its view a projected view looks at the part from: the part turned a quarter towards it. */
@Serializable
enum class ViewSide {
    @SerialName("left")
    LEFT,

    @SerialName("right")
    RIGHT,

    @SerialName("above")
    ABOVE,

    @SerialName("below")
    BELOW,
}

/** Which way a section's cutting line runs across the view it is drawn on. */
@Serializable
enum class CuttingLine {
    @SerialName("across")
    ACROSS,

    @SerialName("upright")
    UPRIGHT,
}

/**
 * Where a drawing's view is on its sheet: its middle, in millimetres from the sheet's bottom left corner. A place on the
 * paper the user dragged it to, never a size, so not exact.
 */
@Serializable
data class SheetPoint(val x: Double, val y: Double)

/** What a view shows of its drawing's part and from where. */
@Serializable
sealed interface ViewKind {
    /** The view it is made from, if any: it follows that view's changes and goes with it. */
    val from: ViewId? get() = null

    /** The part seen along [direction]. */
    @Serializable
    @SerialName("base")
    data class Base(val direction: ViewDirection) : ViewKind

    /** The part as view [from] shows it turned a quarter towards [side], kept in line with that view. */
    @Serializable
    @SerialName("projected")
    data class Projected(override val from: ViewId, val side: ViewSide) : ViewKind

    /**
     * The part cut along a line across view [from], [line] across or upright, [offset] from the part's middle in that
     * view as a length expression, and seen square to the cut from the side the arrows on the line point to: the part on
     * the far side of the cut is kept. [flipped] looks the other way. The faces the cut leaves are hatched.
     */
    @Serializable
    @SerialName("section")
    data class Section(
        override val from: ViewId,
        val line: CuttingLine = CuttingLine.UPRIGHT,
        val offset: String = "0 mm",
        val flipped: Boolean = false,
        val label: String = "A",
    ) : ViewKind

    /**
     * What view [from] shows within the circle about [centre] of [radius], drawn larger: [centre] is in millimetres of the
     * part, across and up from the part's middle in that view, and [radius] a length expression.
     */
    @Serializable
    @SerialName("detail")
    data class Detail(override val from: ViewId, val centre: SheetPoint, val radius: String = "10 mm", val label: String = "B") : ViewKind
}

/**
 * One view of a drawing: what it shows, [kind], at [at] on the sheet, at its own [scale] or the drawing's where null, a
 * ratio such as `1:2` or `5:1`. [hiddenEdges] draws the edges hidden behind faces dashed; a section never shows them.
 */
@Serializable
data class DrawingView(val id: ViewId, val kind: ViewKind, val at: SheetPoint, val scale: String? = null, val hiddenEdges: Boolean = true)

/** A point of the part a dimension measures from: an end of an edge, its middle, or a round edge's centre. */
@Serializable
enum class EdgePoint {
    /** The end of the edge first in the order of x, then y, then z. */
    @SerialName("first")
    FIRST,

    /** Its other end. */
    @SerialName("last")
    LAST,

    @SerialName("middle")
    MIDDLE,

    @SerialName("centre")
    CENTRE,
}

/** A point of the part by the edge it lies on and where on it, followed through every edit as the edge is. */
@Serializable
data class EdgeAnchor(val edge: UsedEdge, val point: EdgePoint)

/** Along which way a distance between two points is measured in its view. */
@Serializable
enum class DistanceWay {
    /** Straight from one to the other. */
    @SerialName("aligned")
    ALIGNED,

    @SerialName("across")
    ACROSS,

    @SerialName("upright")
    UPRIGHT,
}

/** What a dimension on a drawing measures; each names the model's edges, so it measures them as they are made. */
@Serializable
sealed interface DimensionKind {
    /** How far apart [from] and [to] are, seen in the view, measured [way]. */
    @Serializable
    @SerialName("distance")
    data class Distance(val from: EdgeAnchor, val to: EdgeAnchor, val way: DistanceWay = DistanceWay.ALIGNED) : DimensionKind

    /** A round edge's radius. */
    @Serializable
    @SerialName("radius")
    data class Radius(val edge: UsedEdge) : DimensionKind

    /** A round edge's diameter. */
    @Serializable
    @SerialName("diameter")
    data class Diameter(val edge: UsedEdge) : DimensionKind
}

/**
 * A dimension on view [view] of a drawing: it measures the part, so it changes as the part does. Where it stands is
 * where the user dragged it, never a size, in millimetres of paper: a distance's line stands [offset] off what it
 * measures, to the left of the way from its first point to its second, its value [slide] along the line from its
 * middle; a radius or diameter's leader runs [offset] past the circle, turned [turn] radians counterclockwise from the
 * way up and to the right.
 */
@Serializable
data class DrawingDimension(
    val id: DimensionId,
    val view: ViewId,
    val kind: DimensionKind,
    val offset: Double = DEFAULT_OFFSET,
    val slide: Double = 0.0,
    val turn: Double = 0.0,
) {
    companion object {
        /** How far, in millimetres of paper, a new dimension's line stands off what it measures. */
        const val DEFAULT_OFFSET = 10.0
    }
}

/**
 * What a drawing's title block says that the user writes, as ISO 7200 asks: the drawing's [number] and [revision], the
 * [date] it was issued, who it was [drawnBy] and [approvedBy], and the part's [material]. Each is kept as written, and
 * left blank until it is.
 */
@Serializable
data class TitleBlock(
    val number: String = "",
    val revision: String = "",
    val date: String = "",
    val drawnBy: String = "",
    val approvedBy: String = "",
    val material: String = "",
)

/**
 * A drawing of part [part]: views of it on a sheet of [size], [landscape] or upright, at [scale] unless a view has its
 * own, with views projected from others placed by [projection], and dimensions on them, and its [titleBlock]. Nothing in
 * it is a copy of the part: every view and dimension is made again from the part as it is evaluated.
 */
@Serializable
data class Drawing(
    val id: DrawingId,
    val name: String,
    val part: PartId,
    val size: SheetSize = SheetSize.A3,
    val landscape: Boolean = true,
    val scale: String = "1:1",
    val projection: ProjectionAngle = ProjectionAngle.FIRST,
    val views: List<DrawingView> = emptyList(),
    val dimensions: List<DrawingDimension> = emptyList(),
    val nextView: Int = 1,
    val nextDimension: Int = 1,
    val titleBlock: TitleBlock = TitleBlock(),
) {
    /** The sheet's width and height in millimetres, as it is turned. */
    val sheet: Pair<Int, Int> get() = if (landscape) size.height to size.width else size.width to size.height

    /** The views by id, found once a drawing; the first of an id. */
    val viewsById: Map<ViewId, DrawingView> by lazy { views.asReversed().associateBy { it.id } }

    fun view(id: ViewId): DrawingView = viewsById[id] ?: throw NoSuchElementException("no view $id")

    /** Adds view [kind] at [at] with a new id; returns the drawing and the id. */
    fun addingView(kind: ViewKind, at: SheetPoint, scale: String? = null): Pair<Drawing, ViewId> {
        val id = ViewId("V$nextView")
        return copy(views = views + DrawingView(id, kind, at, scale), nextView = nextView + 1) to id
    }

    /** Adds a dimension measuring [kind] on [view] with a new id; returns the drawing and the id. */
    fun addingDimension(view: ViewId, kind: DimensionKind, offset: Double = DrawingDimension.DEFAULT_OFFSET): Pair<Drawing, DimensionId> {
        val id = DimensionId("M$nextDimension")
        return copy(dimensions = dimensions + DrawingDimension(id, view, kind, offset), nextDimension = nextDimension + 1) to id
    }

    /** The drawing with view [id] changed by [change], which keeps its id. */
    fun updatingView(id: ViewId, change: (DrawingView) -> DrawingView): Drawing = copy(
        views = views.map { view ->
            if (view.id ==
                id
            ) {
                change(view).also { require(it.id == id) { "view $id cannot become ${it.id}" } }
            } else {
                view
            }
        },
    )

    /** The drawing without view [id], the views made from it, and every dimension on any of them. */
    fun removingView(id: ViewId): Drawing {
        val gone = madeFrom(id)
        return copy(views = views.filterNot { it.id in gone }, dimensions = dimensions.filterNot { it.view in gone })
    }

    /** The drawing with dimension [id] changed by [change], which keeps its id. */
    fun updatingDimension(id: DimensionId, change: (DrawingDimension) -> DrawingDimension): Drawing = copy(
        dimensions = dimensions.map { dimension ->
            if (dimension.id ==
                id
            ) {
                change(dimension).also { require(it.id == id) { "dimension $id cannot become ${it.id}" } }
            } else {
                dimension
            }
        },
    )

    fun removingDimension(id: DimensionId): Drawing = copy(dimensions = dimensions.filterNot { it.id == id })

    /** [id] and every view made from it, however many steps away. */
    fun madeFrom(id: ViewId): Set<ViewId> = views.filter { it.kind.from == id }.flatMap { madeFrom(it.id) }.toSet() + id
}
