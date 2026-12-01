package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

private const val SMALL = 10.0
private const val LARGE = 14.5
private const val STEP = 20.0
private const val RADIUS = 0.3
private const val NEAR = 0.05
private val DRAFT = tan(PI / 180)

/**
 * Fillets on both edges of a counterbore's shoulder at once, the ring between them wider than either (Wabeco Pièce de
 * serrage's Fillet 2 at 0.3 mm or 0.7 mm): each is an ordinary round of its own edge. It stopped on a fault of dittoCAD's
 * own: the build tried the ball of the counterbore's foot between its wall and the face past the ring, the hole's wall
 * beside it, and the two walls, side by side, gave it no direction to start from.
 */
class FilletOnAShouldersBothEdgesTest {
    // A block with a hole 10 in radius at the shoulder through it and a counterbore 14.5 in radius there down to z = 20,
    // both drafted 1° wider upwards: the shoulder a ring facing up at z = 20.
    private val shaft = Booleans.subtract(
        box(60.0, 60.0, 40.0, Vec3(-30.0, -30.0, 0.0), "block"),
        Solids.revolve(
            Profile.polygon(
                listOf(
                    Vec2(0.0, -1.0),
                    Vec2(SMALL - (STEP + 1) * DRAFT, -1.0),
                    Vec2(SMALL, STEP),
                    Vec2(LARGE, STEP),
                    Vec2(LARGE + (STEP + 1) * DRAFT, 2 * STEP + 1),
                    Vec2(0.0, 2 * STEP + 1),
                ),
            ),
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "hole",
        ).orThrow(),
    ).orThrow()

    @Test
    fun bothEdgesOfACounterboresShoulderAreRounded() {
        val edges = shaft.edges.filter { it.isClosed && abs(it.midpoint.z - STEP) < 1e-9 }
        assertEquals(2, edges.size, "the shoulder's two edges")
        val filleted = Blends.fillet(shaft, edges, RADIUS, "fillet").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(filleted), "a sound solid")
        // Pappus: the corner's area r²(1 - π/4) about its centroid, r(10 - 3π)/(12 - 3π) off the corner either way, filled
        // in at the counterbore's foot and taken off at the hole's mouth.
        val corner = RADIUS * RADIUS * (1 - PI / 4)
        val off = RADIUS * (10 - 3 * PI) / (12 - 3 * PI)
        val added = corner * 2 * PI * (LARGE - off)
        val taken = corner * 2 * PI * (SMALL + off)
        // The draft turns each corner a degree off square, which this leaves out: near, not exact.
        assertNear(added - taken, filleted.properties.volume - shaft.properties.volume, relative = NEAR, what = "what it adds:")
    }
}
