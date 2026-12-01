package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A pin standing out of a disk's rim, as a drive dog's (KB-34): its wall pulled out until the pin is thicker than the
 * disk rises past the disk's top and bottom edges. The pin stands proud of the disk's faces as far in as the disk's
 * edge and no further, its wall meeting the rim where it would moved alone: the disk joined with the thicker pin, less
 * what of that pin lies over the disk's top and under its bottom. Moved alone the faces could not follow, and the move
 * was refused.
 */
class PinPulledPastEdgeTest {
    /** The disk [THICK] thick and [RIM] across from its axis, z, with a pin of [radius] along x standing out of its rim. */
    private fun pinned(radius: Double): Body = Booleans.union(disk(THICK), pin(radius, RIM / 2.0)).orThrow()

    private fun disk(thick: Double): Body =
        Solids.cylinder(RIM, thick, "disk", Frame(Vec3(0.0, 0.0, -thick / 2.0), Vec3.X, Vec3.Y)).orThrow()

    /** A pin of [radius] along x from [start] out to [LONG]. */
    private fun pin(radius: Double, start: Double): Body =
        Solids.cylinder(radius, LONG - start, "pin", Frame(Vec3(start, 0.0, 0.0), Vec3.Y, Vec3.Z)).orThrow()

    @Test
    fun aPinPulledThickerThanItsDiskStandsProudOfTheDiskBesideItsRim() {
        val body = pinned(PIN)
        val wall = body.faces.single { (it.surface as? Cylinder)?.let { c -> c.radius == PIN } == true }.name
        listOf(0.05, 0.2, 0.5).forEach { by ->
            // Over the disk's faces, inside its rim, the pin rises no higher than the disk.
            val outside = Booleans.subtract(pin(PIN + by, 0.0), disk(THICK * 2.0)).orThrow()
            val expected = Booleans.union(disk(THICK), outside).orThrow()
            val moved = Shells.moveFace(body, wall, by).orThrow()
            assertNear(MassProperties.of(expected).volume, checkedProperties(moved).volume, 1e-9, "pulled $by:")
            assertTrue(moved.facesCalled(wall).isNotEmpty(), "pulled $by: the wall keeps its name")
        }
    }

    private companion object {
        const val RIM = 20.0
        const val THICK = 10.0
        const val PIN = 4.9
        const val LONG = 30.0
    }
}
