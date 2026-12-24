package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Prisms
import dittocad.kernel.construct.RoundWalls
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A flat beside a round bar pushed in, or on one pulled out: what it sweeps ends at the bar's side, run on. */
class SweepUnderRoundWallTest {
    private val plate = Solids.box(Vec3(BAR_AT, WIDE, HIGH), "plate").orThrow()

    /** [plate] and the bar at its end, its axis [DEEP] below the plate's top. */
    private fun body(): Body {
        val bar = Solids.cylinder(RADIUS, WIDE, "bar", Frame.fromZ(Vec3(BAR_AT, 0.0, HIGH - DEEP), Vec3.Y)).orThrow()
        return Booleans.union(plate, bar).orThrow()
    }

    private fun Body.floor(): Face = faces.single { face ->
        face.surface is Plane && face.edges.all { it.midpoint.z in HIGH - CLOSE..HIGH + CLOSE }
    }

    private fun left(body: Body, distance: Double): Double? {
        val floor = body.floor()
        val slab = Prisms.of(floor, distance, "slab", Tolerance.DEFAULT).orThrow()
        return RoundWalls(body, floor, distance, Tolerance.DEFAULT).trimmed(slab)?.properties?.volume
    }

    @Test
    fun aFloorPushedInStopsAtTheRoundWallThatLeansUnderIt() {
        // Going down to the bar's axis its side comes in from its half chord at the floor to its radius.
        val chord = sqrt(RADIUS * RADIUS - DEEP * DEEP)
        val under = (DEEP * chord + RADIUS * RADIUS * asin(DEEP / RADIUS)) / 2 - chord * DEEP
        assertEquals(((BAR_AT - chord) * DEEP - under) * WIDE, left(body(), -DEEP)!!, CLOSE)
    }

    @Test
    fun aWallThatLeansAwayLeavesTheSweepAsItIs() = assertNull(left(body(), DEEP))

    @Test
    fun aFlatOnABarPulledOutNarrowsAsTheBarDoes() {
        val bar = Solids.cylinder(RADIUS, WIDE, "bar", Frame.fromZ(Vec3(BAR_AT, 0.0, HIGH - DEEP), Vec3.Y)).orThrow()
        val above = Solids.box(Vec3(BAR_AT, WIDE, HIGH), "above", Frame(Vec3(BAR_AT / 2, 0.0, HIGH), Vec3.X, Vec3.Y)).orThrow()
        val flat = Booleans.subtract(bar, above).orThrow()
        val half = { h: Double -> (h * sqrt(RADIUS * RADIUS - h * h) + RADIUS * RADIUS * asin(h / RADIUS)) * WIDE }
        assertEquals(half(DEEP + DEEP / 2) - half(DEEP), left(flat, DEEP / 2)!!, CLOSE)
    }

    private companion object {
        const val BAR_AT = 8.0
        const val WIDE = 10.0
        const val HIGH = 4.0
        const val RADIUS = 2.0
        const val DEEP = 1.0
        const val CLOSE = 1e-6
    }
}
