// It checks solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.ui.Session
import dittocad.viewport.Camera
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.edgesWith
import kotlin.math.PI
import kotlin.math.abs

/**
 * Where black-dot rendering artifacts occurred (2026-11-16): a hole's rim, looked into from the front at [HOLE_PITCH_DEGREES]
 * above the face it is cut in, that face picked. The flat face facing up that a hole's wall meets at its top, and the
 * camera on it; null where the model has no such hole.
 */
internal fun holeView(session: Session): Pair<FaceKey, Camera>? {
    val faces = session.view.shown.faces
    return faces.firstNotNullOfOrNull { wall ->
        (wall.face.surface as? Cylinder)?.takeIf { abs(abs(it.frame.z.z) - 1.0) <= UPRIGHT }?.let { cylinder ->
            faces.filter { it.body == wall.body }.mapNotNull { face ->
                (face.face.surface as? Plane)?.takeIf { it.frame.z.z > 1 - UPRIGHT }?.let { face to it.frame.origin.z }
            }.maxByOrNull { it.second }?.let { (top, height) ->
                val rim = cylinder.frame.origin.copy(z = height)
                top to Camera(rim, cylinder.radius * HOLE_DISTANCE, -PI / 2, HOLE_PITCH_DEGREES * PI / DEGREES_HALF_TURN)
            }
        }
    }
}

/**
 * An edge of the first volume shown, as a click on it picks it: two of its faces' shared edge. Only that volume's faces
 * are looked through; null where none of them meet.
 */
internal fun anEdge(session: Session): EdgeKey? {
    val faces = session.view.shown.faces.let { all -> all.filter { it.body == all.firstOrNull()?.body } }
    return faces.firstNotNullOfOrNull { one ->
        faces.firstNotNullOfOrNull { other -> if (other == one) null else one.edgesWith(other).firstOrNull() }
    }
}

private const val UPRIGHT = 1e-6
private const val HOLE_DISTANCE = 8.0
private const val HOLE_PITCH_DEGREES = 38.0
private const val DEGREES_HALF_TURN = 180.0
