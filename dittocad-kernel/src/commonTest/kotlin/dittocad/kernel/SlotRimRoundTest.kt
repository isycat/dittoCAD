package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.SectionCut
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val ROUND = 0.6
private const val TOP = -8.0
private const val WALL = -12.5
private const val FOOT = -22.0
private const val TIP = -12.0
private const val HALF = 2.0
private const val BORE = 5.0
private const val BORE_AT = -20.0
private const val BORE_Y = 12.0
private const val SLIT = 1.0
private const val FILE_RESOLUTION = 4e-4

/**
 * A clamp's bore, its rim broken by a slit out to the side (Wabeco's drill stand arm, Congé3), rounded with a gusset's
 * edges whose cut runs on past their ends into an upright ([FilletIntoAWallTest]), so every round's cut is made again
 * held at its edge's ends: the rim, more than half a turn, is held at the slit's two walls. Each wall alone keeps the
 * side of the slit it stands on, and the two sides hold nothing in common: the rim's cutter was taken away whole and the
 * next step asked it for its bounds. What the rim's cut leaves out is the gap between its ends, the slit.
 */
class SlotRimRoundTest {
    private fun clamp(): Body {
        val upright = box(5.0, 40.0, 14.5, Vec3(0.0, -20.0, FOOT - 0.5), "upright")
        val bottom = upright.edges.single { edge ->
            edge.curve is Line && abs(edge.midpoint.x) < 1e-9 && abs(edge.midpoint.z - (FOOT - 0.5)) < 1e-9
        }
        val step = Booleans.union(
            Booleans.union(
                box(40.0, 40.0, TOP - WALL, Vec3(-30.0, -20.0, WALL), "wall"),
                Blends.fillet(upright, listOf(bottom), 0.5, "rim").orThrow(),
            ).orThrow(),
            Solids.extrude(
                Profile.polygon(listOf(Vec2(TIP, WALL + 1.0), Vec2(TIP, WALL), Vec2(0.0, FOOT - 0.2), Vec2(0.0, WALL + 1.0))),
                Frame(Vec3(0.0, HALF, 0.0), Vec3.X, Vec3.Z),
                2 * HALF,
                "gusset",
            ).orThrow(),
        ).orThrow()
        val bore = Solids.revolve(
            Profile.polygon(listOf(Vec2(0.0, WALL - 1), Vec2(BORE, WALL - 1), Vec2(BORE, TOP + 1), Vec2(0.0, TOP + 1))),
            Frame(Vec3(BORE_AT, BORE_Y, 0.0), Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "bore",
        ).orThrow()
        val slit = box(20.0, 2 * SLIT, TOP - WALL + 2, Vec3(-40.0, BORE_Y - SLIT, WALL - 1), "slit")
        return Booleans.subtract(Booleans.subtract(step, bore).orThrow(), slit).orThrow()
    }

    @Test
    fun aBoresRimBrokenByASlitIsCutUpToTheSlitsWalls() {
        val body = clamp()
        val rim = body.edges.filter { edge ->
            (edge.curve as? Circle)?.let { abs(it.radius - BORE) < 1e-9 && abs(it.frame.origin.z - TOP) < 1e-9 } == true
        }
        val slope = body.edges.filter { edge ->
            edge.curve is Line && abs((edge.curve as Line).direction.y) < 1e-9 && abs(abs(edge.midpoint.y) - HALF) < 1e-9 &&
                edge.midpoint.z < WALL - 1.0 && edge.midpoint.x < -1.0
        }
        assertEquals(1, rim.size, "the bore's top rim, one arc")
        assertEquals(2, slope.size, "the gusset's two sloping edges")
        val cut = assertNotNull(SectionCut.of(body, rim + slope, Section.Round(ROUND), "round", Tolerance(FILE_RESOLUTION))).result()
        assertEquals(emptyList(), BodyCheck.findingsSince(cut, listOf(body), Tolerance(FILE_RESOLUTION)).map { it.message })
        // The rim's round takes its corner all along the arc: the section's area turned round the bore's axis at its centroid.
        val area = ROUND * ROUND * (1 - PI / 4)
        val c = ROUND * (10 - 3 * PI) / (12 - 3 * PI)
        val turn = 2 * PI - 2 * asin(SLIT / BORE)
        val rimTaken = area * (BORE + c) * turn
        val taken = body.properties.volume - cut.properties.volume
        assertTrue(taken > rimTaken * (1 - 1e-2), "the rim's round taken: $taken against $rimTaken for the rim alone")
        // Taken right across from the slit and beside the slit's wall; the solid a little further in is kept.
        val corner = ROUND / 10
        val besideSlit = BORE_AT - BORE * cos(asin(2 * SLIT / BORE)) - corner
        listOf(Vec3(BORE_AT + BORE + corner, BORE_Y, TOP - corner), Vec3(besideSlit, BORE_Y + 2 * SLIT, TOP - corner))
            .forEach { p -> assertEquals(Containment.OUTSIDE, cut.locate(p, Tolerance(FILE_RESOLUTION)), "taken at $p") }
        val kept = Vec3(BORE_AT + BORE + 2 * ROUND, BORE_Y, TOP - 2 * ROUND)
        assertEquals(Containment.INSIDE, cut.locate(kept, Tolerance(FILE_RESOLUTION)), "kept at $kept")
    }
}
