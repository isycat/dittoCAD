package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The upright fillet between a wall and a rib whose steep top runs out level with the wall's own top, the rib's edge
 * rounded on over that fillet: made smaller, the edge's round ends where its touching line crosses the rib's top, a
 * corner at which all the faces round it all but touch.
 */
class RoundUnderASteepEdgeRoundTest {
    private fun ribbed(upright: Double): Body {
        val wall = box(12.0, 4.0, WALL, Vec3(-6.0, -4.0, 0.0), "wall")
        val side = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(TOP / STEEP, 0.0), Vec2(0.0, TOP)))
        val rib = Solids.extrude(side, Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), 3.0, "rib").orThrow()
        val sharp = Booleans.union(wall, rib).orThrow()
        val corner = sharp.edges.single { edge ->
            abs(edge.midpoint.x) < NEAR && abs(edge.midpoint.y) < NEAR && edge.midpoint.z in 1.0..TOP - 1.0
        }
        val filled = Blends.fillet(sharp, listOf(corner), upright, "upright").orThrow()
        val slope = filled.faces.single { face -> face.normalAt(face.edges.first().midpoint).let { it.y > 0.5 && it.z in 0.1..0.5 } }
        val rim = slope.edges.filter { it.midpoint.x < upright && it.midpoint.z > NEAR && it.midpoint.z < TOP - NEAR }
        return Blends.fillet(filled, rim, EDGE, "edge").orThrow()
    }

    @Test
    fun theUprightFilletIsMadeSmallerUnderTheEdgesRound() {
        val body = ribbed(UPRIGHT)
        val upright = body.faces.single { it.surface is Cylinder && it.name.value.startsWith("upright") }.name
        val resized = Rounds.resize(body, setOf(upright), SMALLER, alone = true).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(resized).map { it.message })
        val made = resized.faces.single { it.name == upright }.surface as Cylinder
        assertNear(SMALLER, made.radius, NEAR, "the fillet's radius")
        assertNear(checkedProperties(ribbed(SMALLER)).volume, checkedProperties(resized).volume, what = "as drawn at that size")
        assertTrue(checkedProperties(resized).volume < checkedProperties(body).volume)
    }

    private companion object {
        const val TOP = 14.0
        const val WALL = 16.0
        const val STEEP = 6.75
        const val UPRIGHT = 0.3
        const val EDGE = 0.3
        const val SMALLER = 0.15
        const val NEAR = 1e-6
    }
}
