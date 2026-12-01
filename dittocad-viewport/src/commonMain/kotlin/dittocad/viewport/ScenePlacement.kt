package dittocad.viewport

import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3

/** The motion the source of the mesh of the body at [at] among [Scene.bodies] is drawn under ([SceneBody.meshMotion]). */
fun Scene.drawnMotion(at: Int): Transform? = bodies[at].meshMotion.let { if (isAfter(at)) seenAfter(it) else it }

/** How a point of the body at [at] among [Scene.bodies], of its volume or mesh, is carried to where it is drawn; null: not at all. */
fun Scene.drawnPlacement(at: Int): Transform? = bodies[at].placement.let { if (isAfter(at)) seenAfter(it) else it }

/**
 * How a point of the body of id [body], of its volume or mesh, is carried to where the scene draws it: its placement
 * ([SceneBody.placement]), then where the scene carries the bodies after its own; null where it is drawn where it stands.
 * What a pick or a selection holds of a body, its faces, edges and vertices, stands where the body's volume does.
 */
fun Scene.placementOf(body: String): Transform? {
    val at = indexOf(body) ?: return null
    return drawnPlacement(at)
}

/** [point], of the body of id [body], where the scene draws it ([placementOf]). */
fun Scene.drawnAt(body: String, point: Vec3): Vec3 = placementOf(body)?.point(point) ?: point

/** [direction], in the body of id [body], as the scene draws it ([placementOf]). */
fun Scene.drawnAlong(body: String, direction: Vec3): Vec3 = placementOf(body)?.direction(direction) ?: direction

/**
 * [face]'s surface where the scene draws it ([placementOf]): the volume's own where it stands where drawn, else that
 * one surface carried there, as read. Whatever takes a plane, an axis or a centre from a pick reads it so, never the
 * volume's own where the body is placed (a part placed in an assembly draws its solid's one volume moved).
 */
fun Scene.drawnSurface(face: FaceKey): Surface = placementOf(face.body)?.let(face.face.surface::transformed) ?: face.face.surface

/** [edge]'s curve where the scene draws it ([placementOf]), as [drawnSurface] a face's. */
fun Scene.drawnCurve(edge: EdgeKey): Curve = placementOf(edge.body)?.let(edge.edge.curve::transformed) ?: edge.edge.curve

/** [vertex]'s point where the scene draws it ([placementOf]). */
fun Scene.drawnPosition(vertex: VertexKey): Vec3 = drawnAt(vertex.body, vertex.vertex.position)

/** [box], about points of the body of id [body], about the same points where the scene draws them ([placementOf]). */
fun Scene.drawnBox(body: String, box: Aabb): Aabb = placementOf(body)?.placed(box) ?: box
