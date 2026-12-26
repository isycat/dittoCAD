package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals

/** A disk hollowed out with its rounded rim open: the rim goes all the way round, wherever the disk lies. */
class RoundedRimOpenedTest {
    @Test
    fun noStripOfTheRimIsLeftStanding() {
        val disk = cylinder(RADIUS, HEIGHT)
        val rim = disk.edges.filter { it.isClosed && it.midpoint.z > HEIGHT / 2 }
        val rounded = Blends.fillet(disk, rim, ROUND, "f").orThrow()
        val opened = rounded.faces.single { it.surface is Torus }
        // The lid and the wall stand apart, the lid as wide as the flat it is under.
        val lid = PI * (RADIUS - ROUND) * (RADIUS - ROUND) * WALL
        val inner = RADIUS - WALL
        val cup = PI * RADIUS * RADIUS * (HEIGHT - ROUND) - PI * inner * inner * (HEIGHT - ROUND - WALL)
        for (by in PLACES) {
            val there = Body(rounded.transformed(by).faces.map { Face(it.surface, it.forward, it.loops, it.name, it.origins) })
            val made = Shells.shell(there, WALL, setOf(opened.name), "s").orThrow()
            assertEquals(emptyList(), made.faces.filter { it.surface is Torus }.map { it.name })
            assertNear(lid + cup, MassProperties.of(made).volume, relative = 1e-9, what = "the walls")
            assertEquals(emptyList(), BodyCheck.findings(made))
        }
    }

    private companion object {
        const val RADIUS = 10.0
        const val HEIGHT = 8.0
        const val ROUND = 2.0
        const val WALL = 0.5
        val PLACES = listOf(
            Transform.IDENTITY,
            Transform.rotation(Vec3(3.0, 1.0, 2.0), 0.7, Vec3(1.0, 2.0, 0.5).normalized()),
            Transform.reflection(Vec3.ZERO, Vec3.X),
        )
    }
}
