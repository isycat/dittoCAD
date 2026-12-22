package dittocad.viewport

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3

/** Whether the body at [at] among [Scene.bodies] is one of those drawn [Scene.after] its own. */
fun Scene.isAfter(at: Int): Boolean = at >= own.size

/** A point of a body [Scene.after] its own, as it stands, where it is drawn: carried by [Scene.afterSeen]. */
@MeshPlacing
fun Scene.seenAfter(point: Vec3): Vec3 = afterSeen?.point(point) ?: point

/** A box about some of the bodies [Scene.after] its own, as they stand, where they are drawn: carried by [Scene.afterSeen]. */
@MeshPlacing
fun Scene.seenAfter(box: Aabb): Aabb = afterSeen?.let(box::movedBy) ?: box

/** The motion a mesh of a body of [Scene.after] is drawn under: its own, [motion], then [Scene.afterSeen]'s. */
@MeshPlacing
fun Scene.seenAfter(motion: Transform?): Transform? = afterSeen?.let { seen -> motion?.let(seen::after) ?: seen } ?: motion

/** This scene with [own] for its own bodies, those drawn after them as they are. */
fun Scene.withOwn(own: List<SceneBody>): Scene = Scene(own, after, afterSeen, aside)

/** This scene with [own], as found, for its own bodies, those drawn after them as they are. */
fun Scene.withOwn(own: SceneBodies): Scene = Scene(own, after, afterSeen, aside)

/** This scene with only the bodies [keep] takes, those after its own kept apart, as they are where [keep] takes all of them. */
fun Scene.keeping(keep: (SceneBody) -> Boolean): Scene {
    val kept = afterDrawn.filter(keep)
    return if (kept.size ==
        afterDrawn.size
    ) {
        Scene(own.filter(keep), after, afterSeen, aside)
    } else {
        Scene(own.filter(keep), SceneBodies(kept), afterSeen)
    }
}

/** A point of the body at [at] among [Scene.bodies], of its volume or mesh, where it is drawn: through its placement. */
@MeshPlacing
fun Scene.drawnAt(at: Int, point: Vec3): Vec3 = bodies[at].placed(point).let { if (isAfter(at)) seenAfter(it) else it }

/** A direction in the body at [at] among [Scene.bodies], of its volume or mesh, as it is drawn: through its placement. */
@MeshPlacing
fun Scene.drawnAlong(at: Int, direction: Vec3): Vec3 =
    bodies[at].placedAlong(direction).let { placed -> afterSeen?.takeIf { isAfter(at) }?.direction(placed) ?: placed }

/** The box of the mesh of the body at [at] among [Scene.bodies], where it is drawn; null where it has no point. */
@MeshPlacing
fun Scene.drawnBox(at: Int): Aabb? = bodies[at].box?.let { if (isAfter(at)) seenAfter(it) else it }
