package dittocad.viewport

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.reflect.KClass

/*
 * What the view hands out of a body: its faces, edges and vertices as keys. A key answers where its body is drawn: a
 * placed part's solid is read through its placement, and nothing of the solid is copied for it. A plane, a cylinder, a
 * cone, a sphere, a torus, a line, a circle or an ellipse is moved on the spot, a few numbers made when asked and never
 * kept; any other surface or curve is asked at its source, the point carried back and the answer carried out. Its kind,
 * its name and its topology are the solid's own: a placement changes none of them. A value written back into a part's
 * features is turned into the part's own frame by `inPart`, and nowhere else.
 *
 * Two keys are equal where they name the same element of the same body, wherever each was drawn, so a selection is
 * the same through a drag that moves its part; a scene draws a key held so where it now draws its body ([current]).
 */

/** One face of one scene body: what a pick returns and a selection holds. */
class FaceKey internal constructor(
    val body: String,
    /** The face where its solid stands, unplaced. */
    @property:InPart
    val face: Face,
    /** How the solid's points are carried to where they are drawn; null where they stand where drawn. */
    internal val drawn: Transform?,
    /**
     * How the solid's points are carried into its part's own frame, where values written into the part's features
     * stand ([inPart]); null where the solid stands there.
     */
    internal val own: Transform? = null,
) {
    /** The key of [face] of body [body], drawn where it stands. */
    constructor(body: String, face: Face) : this(body, face, null)

    operator fun component1(): String = body

    @InPart
    operator fun component2(): Face = face

    override fun equals(other: Any?): Boolean = other is FaceKey && other.body == body && other.face == face

    override fun hashCode(): Int = body.hashCode() * HASH + face.hashCode()

    override fun toString(): String = "FaceKey($body, ${face.name})"

    /** Its face's name. */
    val name: FaceName get() = face.name

    /** Whether its face's outward side is its surface's natural one. */
    val forward: Boolean get() = face.forward

    /** The names of the faces its face was made from, its own among them. */
    val origins: Set<FaceName> get() = face.origins

    /** What kind of surface it lies on: the same wherever it is drawn. */
    val shape: KClass<out Surface> get() = face.surface::class

    /** Whether it lies on a surface of [kind], a kind of surface: the same wherever it is drawn. */
    fun isOn(kind: KClass<out Surface>): Boolean = kind.isInstance(face.surface)

    /**
     * Its surface where drawn, where it is a plane, a cylinder, a cone, a sphere or a torus, moved on the spot when
     * asked; null for any other, which is asked a point at a time ([normalAt], [nearest], [signedDistance]).
     */
    val analytic: Surface? get() = face.surface.takeIf(::isAnalytic)?.let { surface -> drawn?.let(surface::transformed) ?: surface }

    /** Its surface where drawn where it is a plane; null for any other. */
    val plane: Plane? get() = analytic as? Plane

    /** A box round it where drawn. */
    val bounds: Aabb get() = drawn?.placed(face.bounds) ?: face.bounds

    /** The outward unit normal at [point], a point of it where drawn. */
    fun normalAt(point: Vec3): Vec3 = drawn?.let { it.direction(face.normalAt(it.back(point))) } ?: face.normalAt(point)

    /** The point of its surface nearest [point], where drawn. */
    fun nearest(point: Vec3): Vec3 {
        val surface = face.surface
        return surface.point(surface.parameters(standingAt(point))).let(::drawnAt)
    }

    /** How far [point] lies from its surface, where drawn: positive on the side the surface's natural normal points to. */
    fun signedDistance(point: Vec3): Double = face.surface.signedDistance(standingAt(point))

    private companion object {
        const val HASH = 31
    }
}

/**
 * One edge of one scene body, as a pick of an edge returns it and a selection holds it, with the names of the [faces]
 * it bounds: by them it is found again once an edit has made the body anew.
 */
class EdgeKey internal constructor(
    val body: String,
    /** The edge where its solid stands, unplaced. */
    @property:InPart
    val edge: Edge,
    val faces: Set<FaceName>,
    /** How the solid's points are carried to where they are drawn; null where they stand where drawn. */
    internal val drawn: Transform?,
    /**
     * How the solid's points are carried into its part's own frame, where values written into the part's features
     * stand ([inPart]); null where the solid stands there.
     */
    internal val own: Transform? = null,
) {
    /** The key of [edge] of body [body], bounding [faces], drawn where it stands. */
    constructor(body: String, edge: Edge, faces: Set<FaceName>) : this(body, edge, faces, null)

    operator fun component1(): String = body

    @InPart
    operator fun component2(): Edge = edge

    operator fun component3(): Set<FaceName> = faces

    override fun equals(other: Any?): Boolean = other is EdgeKey && other.body == body && other.edge == edge && other.faces == faces

    override fun hashCode(): Int = (body.hashCode() * HASH + edge.hashCode()) * HASH + faces.hashCode()

    override fun toString(): String = "EdgeKey($body, $faces)"

    /** What kind of curve it runs along: the same wherever it is drawn. */
    val shape: KClass<out Curve> get() = edge.curve::class

    /** Whether it runs along a curve of [kind], a kind of curve: the same wherever it is drawn. */
    fun isAlong(kind: KClass<out Curve>): Boolean = kind.isInstance(edge.curve)

    /**
     * Its curve where drawn, where it is a line, a circle or an ellipse, moved on the spot when asked; null for any
     * other, which is asked a point at a time ([pointAt], [derivativeAt], [parameterOf]).
     */
    val analytic: Curve? get() = edge.curve.takeIf(::isAnalytic)?.let { curve -> drawn?.let(curve::transformed) ?: curve }

    /** Its curve's parameter at its start. */
    val start: Double get() = edge.start

    /** Its curve's parameter at its end. */
    val end: Double get() = edge.end

    /** Whether it closes on itself, its start its end. */
    val isClosed: Boolean get() = edge.isClosed

    /** Its middle, halfway along its parameters, where drawn. */
    val midpoint: Vec3 get() = drawnAt(edge.midpoint)

    /** Where it starts, where drawn. */
    val startPosition: Vec3 get() = drawnAt(edge.startVertex.position)

    /** Where it ends, where drawn. */
    val endPosition: Vec3 get() = drawnAt(edge.endVertex.position)

    /** A box round it where drawn. */
    val bounds: Aabb get() = drawn?.placed(edge.bounds) ?: edge.bounds

    /** The point of its curve at parameter [t], where drawn. */
    fun pointAt(t: Double): Vec3 = drawnAt(edge.curve.point(t))

    /** Its curve's derivative at parameter [t], as drawn. */
    fun derivativeAt(t: Double): Vec3 = drawnAlong(edge.curve.derivative(t))

    /** The parameter of its point nearest [point], where drawn. */
    fun parameterOf(point: Vec3): Double = edge.parameterOf(standingAt(point))

    /** How far [point] lies from it, where drawn. */
    fun distanceTo(point: Vec3): Double = edge.distanceTo(standingAt(point))

    private companion object {
        const val HASH = 31
    }
}

/** One vertex of one scene body, as a pick of a vertex returns it and a selection holds it, with the [faces] that meet there. */
class VertexKey internal constructor(
    val body: String,
    /** The vertex where its solid stands, unplaced. */
    @property:InPart
    val vertex: Vertex,
    val faces: Set<FaceName>,
    /** How the solid's points are carried to where they are drawn; null where they stand where drawn. */
    internal val drawn: Transform?,
    /**
     * How the solid's points are carried into its part's own frame, where values written into the part's features
     * stand ([inPart]); null where the solid stands there.
     */
    internal val own: Transform? = null,
) {
    /** The key of [vertex] of body [body], where [faces] meet, drawn where it stands. */
    constructor(body: String, vertex: Vertex, faces: Set<FaceName>) : this(body, vertex, faces, null)

    operator fun component1(): String = body

    @InPart
    operator fun component2(): Vertex = vertex

    operator fun component3(): Set<FaceName> = faces

    override fun equals(other: Any?): Boolean = other is VertexKey && other.body == body && other.vertex == vertex && other.faces == faces

    override fun hashCode(): Int = (body.hashCode() * HASH + vertex.hashCode()) * HASH + faces.hashCode()

    override fun toString(): String = "VertexKey($body, $faces)"

    /** Where it is drawn. */
    val position: Vec3 get() = drawn?.point(vertex.position) ?: vertex.position

    /** Where it stands in its part's own frame, exactly as the solid holds it carried there: what a part's features name. */
    fun inPart(): Vec3 = own?.point(vertex.position) ?: vertex.position

    private companion object {
        const val HASH = 31
    }
}

// A plane, a cylinder, a cone, a sphere or a torus: a few numbers, moved on the spot.
private fun isAnalytic(surface: Surface): Boolean = surface is Plane || surface is Cylinder || surface is Cone || surface is Sphere ||
    surface is Torus

// A line, a circle or an ellipse: a few numbers, moved on the spot.
private fun isAnalytic(curve: Curve): Boolean = curve is Line || curve is Circle || curve is Ellipse

/** [point], carried by this rigid motion, carried back: its rows' transpose, no inverse made. */
internal fun Transform.back(point: Vec3): Vec3 = backAlong(point - translation)

/** [direction], as this rigid motion carries it, carried back. */
internal fun Transform.backAlong(direction: Vec3): Vec3 = Vec3(
    row0.x * direction.x + row1.x * direction.y + row2.x * direction.z,
    row0.y * direction.x + row1.y * direction.y + row2.y * direction.z,
    row0.z * direction.x + row1.z * direction.y + row2.z * direction.z,
)
