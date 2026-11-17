package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val END = 10.0
private const val CENTRE_X = 20.0
private const val WALL_Y = 20.0
private const val FLOOR = 5.0
private const val STEP_HIGH = 12.0

// How far the step face stands inside the wall the slot's round end touches, in millimetres.
private const val STEP_IN = 0.07

// How far apart the slot's walls turn, in radians: four degrees.
private const val TAPER = 0.06981317007977318

/**
 * Report: on the Wabeco Boitier, a tapered slot's side (Enlèv. mat.-Extru.19.face75) moved in 0.05 mm and back left
 * the corner of the slot's round end and two flat faces that stay 2.04 mm off, at the other place where those two
 * faces' line crosses the round. The two walls part by a few degrees, so the round end, made anew touching both, slides
 * along the slot many times as far as the wall moves, past the corner it bounds; steps towards where the three meet,
 * started from the corner moved with the wall, settled on the crossing on the far side of the round's axis.
 */
class TaperedSlotStepTest {
    /** A plate with a slot whose walls part by [TAPER], its narrow end rounded [END], and a step [STEP_IN] inside one wall. */
    private fun plate(): Body {
        val plate = Solids.box(Vec3(80.0, 60.0, 20.0), "plate").orThrow()
        val tangent = Vec2(CENTRE_X - END * sin(TAPER), WALL_Y + END + END * cos(TAPER))
        val far = Vec2(70.0, tangent.y + (70.0 - tangent.x) * sin(TAPER) / cos(TAPER))
        val outline = ProfileLoop.Path(
            Vec2(CENTRE_X, WALL_Y),
            listOf(
                Segment.LineTo(Vec2(70.0, WALL_Y)),
                Segment.LineTo(far),
                Segment.LineTo(tangent),
                Segment.ArcTo(Vec2(CENTRE_X, WALL_Y), Vec2(CENTRE_X, WALL_Y + END), counterclockwise = true),
            ),
        )
        val slot = Solids.extrude(Profile(outline), Frame(Vec3(0.0, 0.0, FLOOR), Vec3.X, Vec3.Y), 20.0, "slot").orThrow()
        val step = Solids.box(Vec3(26.0, WALL_Y + STEP_IN + 1.0, STEP_HIGH + 1.0), "step", Frame(Vec3(-1.0, -1.0, -1.0), Vec3.X, Vec3.Y))
        return Booleans.subtract(Booleans.subtract(plate, slot).orThrow(), step.orThrow()).orThrow()
    }

    @Test
    fun theWallMovedAndBackKeepsTheRoundEndsCornerOnItsSide() {
        val body = plate()
        val wall = body.faces.single { face ->
            val on = Vec3(50.0, WALL_Y, 16.0)
            val plane = face.surface as? Plane
            plane != null && abs(plane.signedDistance(on)) < 1e-9 && abs(plane.frame.z.y) > 0.99
        }.name
        val volume = MassProperties.of(body).volume
        listOf(0.05, -0.05, 0.03).forEach { by ->
            val moved = Shells.moveFace(body, wall, by).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "the wall moved $by: the check")
            val back = Shells.moveFace(moved, wall, -by).orThrow()
            body.vertices.forEach { vertex ->
                val nearest = back.vertices.minOf { it.position.distanceTo(vertex.position) }
                assertTrue(nearest <= 1e-6, "the wall moved $by and back: a corner at ${vertex.position} is $nearest off")
            }
            assertEquals(volume, MassProperties.of(back).volume, 1e-6, "the wall moved $by and back: the volume")
        }
    }
}
