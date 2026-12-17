package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

private const val LONG = 30.0
private const val WIDE = 20.0
private const val TALL = 10.0
private const val LEDGE = 5.0
private const val FOOT = 15.0
private const val HEAD = 13.0
private const val WALL = 1.0

/**
 * A bar whose top runs smoothly into a round along one edge and, along the other, meets a flat face leaning down onto
 * a ledge, the two meeting in a hollow edge, as a spring tower's leaning web meets its foot. Shelled open at the top,
 * the hollow is every point inside at least the walls' thickness from every face but the top, sharp where two faces'
 * offsets meet: no wall is kept under the leaning face by a block standing on the ledge, and the shell was refused.
 */
class ShellBesideLeaningOntoLedgeTest {
    @Test
    fun theHollowIsEveryPointAWallsThicknessFromEveryFaceKept() {
        val section = listOf(
            Vec2(0.0, 0.0),
            Vec2(WIDE, 0.0),
            Vec2(WIDE, LEDGE),
            Vec2(FOOT, LEDGE),
            Vec2(HEAD, TALL),
            Vec2(0.0, TALL),
        )
        val bar = Solids.extrude(Profile.polygon(section), Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), LONG, "p").orThrow()
        val rim = bar.edges.single { edge ->
            edge.curve is Line && abs(edge.midpoint.y) < 1e-9 && abs(edge.midpoint.z - TALL) < 1e-9
        }
        val rounded = Blends.fillet(bar, listOf(rim), WALL, "r").orThrow()
        val top = rounded.faces.single { face ->
            face.surface is Plane && abs(face.bounds.min.z - TALL) < 1e-9 && abs(face.bounds.max.z - TALL) < 1e-9
        }
        val shelled = when (val shell = Shells.shell(rounded, WALL, setOf(top.name), "s")) {
            is Outcome.Done -> checkedProperties(shell.value).volume
            is Outcome.Failed -> fail(shell.failure.message)
        }
        assertEquals(sectionArea() * LONG - hollowArea() * (LONG - 2 * WALL), shelled, 1e-6)
    }

    /** The bar's section: the polygon less what the round takes off its corner. */
    private fun sectionArea(): Double = WIDE * LEDGE + (FOOT + HEAD) / 2 * (TALL - LEDGE) - WALL * WALL * (1.0 - QUARTER)

    /**
     * The hollow's section, between the floor's offset and the faces' offsets that meet sharp, the round, no wider than
     * the wall, closing up: under the open top, then the leaning face's offset from where it reaches the top to where it
     * meets the ledge's, then the ledge's offset.
     */
    private fun hollowArea(): Double {
        val slant = sqrt((FOOT - HEAD) * (FOOT - HEAD) + (TALL - LEDGE) * (TALL - LEDGE))
        val atTop = HEAD - WALL * slant / (TALL - LEDGE)
        val atLedge = FOOT - WALL * (slant - (FOOT - HEAD)) / (TALL - LEDGE)
        val openArea = (TALL - WALL) * (atTop - WALL)
        val lineArea = (TALL + LEDGE - 3 * WALL) / 2 * (atLedge - atTop)
        val ledgeArea = (LEDGE - 2 * WALL) * (WIDE - WALL - atLedge)
        return openArea + lineArea + ledgeArea
    }

    private companion object {
        const val QUARTER = kotlin.math.PI / 4
    }
}
