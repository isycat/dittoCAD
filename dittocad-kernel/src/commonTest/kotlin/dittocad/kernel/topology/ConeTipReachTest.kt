package dittocad.kernel.topology

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A cone's face up to its tip, bounded by its rim alone: the tip is a point of the face, so along a slanted axis the
 * face reaches down to it, and a rod through the cone's side is not taken to stand apart from it.
 */
class ConeTipReachTest {
    private fun turned(vararg outline: Vec2): Body = Solids.revolve(
        Profile.polygon(outline.toList()),
        Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        2 * PI,
        "cone",
    ).orThrow()

    private val Body.cone: Face get() = faces.single { it.surface is Cone }

    private val slanted = Vec3(0.02, 0.01, 1.0).normalized()

    @Test
    fun aConeHoldsItsTip() {
        val upward = turned(Vec2(0.0, 0.0), Vec2(TALL, TALL), Vec2(0.0, TALL)).cone
        val downward = turned(Vec2(0.0, -TALL), Vec2(TALL, -TALL), Vec2(0.0, 0.0)).cone
        assertEquals(Containment.INSIDE, upward.locate(Vec3.ZERO, Tolerance.DEFAULT))
        assertEquals(Containment.INSIDE, downward.locate(Vec3.ZERO, Tolerance.DEFAULT))
        assertEquals(0.0, assertNotNull(upward.spanAlong(slanted)).start, Tolerance.DEFAULT.linear)
        assertEquals(0.0, assertNotNull(downward.spanAlong(slanted)).endInclusive, Tolerance.DEFAULT.linear)
    }

    @Test
    fun aConeCutShortOfItsTipDoesNotHoldIt() {
        val cut = turned(Vec2(0.0, 1.0), Vec2(1.0, 1.0), Vec2(TALL, TALL), Vec2(0.0, TALL)).cone
        assertEquals(Containment.OUTSIDE, cut.locate(Vec3.ZERO, Tolerance.DEFAULT))
    }

    @Test
    fun aSlantedRodThroughAConesSideIsCut() {
        val solid = turned(Vec2(0.0, 0.0), Vec2(TALL, TALL), Vec2(0.0, TALL))
        val rod = Solids.cylinder(0.5, 10.0, "rod", Frame.fromZ(Vec3(6.0, 0.0, 1.0), slanted)).orThrow()
        val side = rod.faces.single { it.surface is Cylinder }
        assertEquals(false, solid.cone.apartAlong(side, slanted, Tolerance.DEFAULT.linear))
        val volumes = listOf(rod, Booleans.subtract(rod, solid).orThrow(), Booleans.intersect(rod, solid).orThrow())
            .map { MassProperties.of(it).volume }
        assertTrue(volumes[1] < volumes[0] - 1.0 && volumes[2] > 1.0, "the cone cuts the rod in two")
        assertEquals(volumes[0], volumes[1] + volumes[2], 1e-4)
    }

    private companion object {
        const val TALL = 20.0
    }
}
