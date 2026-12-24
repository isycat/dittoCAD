package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FaceOffsets
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An inner fillet cut deeper than the shaft past its ends is set back: the groove runs on through that shaft. */
class FilletRunOnTest {
    private fun block(from: Vec2, to: Vec2, low: Double, high: Double, name: String): Body {
        val outline = Profile.polygon(listOf(from, Vec2(to.x, from.y), to, Vec2(from.x, to.y)))
        return Solids.extrude(outline, Frame(Vec3(0.0, 0.0, low), Vec3.X, Vec3.Y), high - low, name).orThrow()
    }

    /** A step with a fillet in its corner, from 0 to [HIGH]. */
    private fun step(): Body {
        val outline = listOf(Vec2(-WIDE, -WIDE), Vec2(WIDE, -WIDE), Vec2(WIDE, 0.0), Vec2(0.0, 0.0), Vec2(0.0, WIDE), Vec2(-WIDE, WIDE))
        val sharp = Solids.extrude(Profile.polygon(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), HIGH, "step").orThrow()
        val corner = sharp.edges.single { it.midpoint.distanceTo(Vec3(0.0, 0.0, HIGH / 2)) < 1e-9 }
        return Blends.fillet(sharp, listOf(corner), RADIUS, "corner").orThrow()
    }

    private fun cutDeeper(body: Body): Body {
        val fillet = body.faces.single { it.surface is Cylinder }
        val made = FaceOffsets.offset(body, fillet.name, -DEEPER).orThrow()
        assertTrue(BodyCheck.findings(made).isEmpty())
        assertEquals(RADIUS + DEEPER, (made.faceNamed(fillet.name)?.surface as Cylinder).radius, 1e-9)
        val had = body.faces.map { it.name }.toSet()
        val walls = made.faces.filter { it.name !in had && it.origins.none(had::contains) }
        assertEquals(2, walls.size, "a wall along each side, and none across an end")
        return made
    }

    /** What the groove takes a unit of length: a quarter ring in the step, and past its ends the half segment beyond [BACK]. */
    private val ring = PI / 4 * ((RADIUS + DEEPER) * (RADIUS + DEEPER) - RADIUS * RADIUS)
    private val past = (RADIUS + DEEPER).let { reach ->
        val away = RADIUS + BACK
        (reach * reach * acos(away / reach) - away * sqrt(reach * reach - away * away)) / 2
    }

    @Test
    fun aGrooveRunsOnThroughBothEndsAndStopsOnTheFaceAcrossItsWay() {
        val shaft = block(Vec2(-WIDE, -WIDE), Vec2(-BACK, WIDE), -SHORT, HIGH + LONG, "shaft")
        val collar = block(Vec2(-WIDE, -WIDE), Vec2(WIDE, WIDE), -2 * SHORT, -SHORT, "collar")
        val body = Booleans.union(Booleans.union(step(), shaft).orThrow(), collar).orThrow()
        val made = cutDeeper(body)
        assertEquals(ring * HIGH + past * (SHORT + LONG), body.properties.volume - made.properties.volume, 1e-6)
        assertEquals(ring - past, body.areaAt(HIGH) - made.areaAt(HIGH), 1e-6)
        assertEquals(past, made.areaAt(-SHORT) - body.areaAt(-SHORT), 1e-6)
        assertEquals(past, body.areaAt(HIGH + LONG) - made.areaAt(HIGH + LONG), 1e-6)
    }

    /** A floor the fillet itself stands on closes the groove at that end, as it did. */
    @Test
    fun aGrooveStaysOnTheFloorTheFilletStandsOn() {
        val shaft = block(Vec2(-WIDE, -WIDE), Vec2(-BACK, WIDE), HIGH, HIGH + LONG, "shaft")
        val floor = block(Vec2(-WIDE, -WIDE), Vec2(WIDE, WIDE), -SHORT, 0.0, "floor")
        val body = Booleans.union(Booleans.union(step(), shaft).orThrow(), floor).orThrow()
        val made = cutDeeper(body)
        assertEquals(ring * HIGH + past * LONG, body.properties.volume - made.properties.volume, 1e-6)
        assertEquals(ring, made.areaAt(0.0) - body.areaAt(0.0), 1e-6)
    }

    private fun Body.areaAt(height: Double): Double =
        faces.filter { face -> face.edges.all { abs(it.midpoint.z - height) < 1e-9 } }.sumOf { abs(it.measure.area) }

    private companion object {
        const val WIDE = 10.0
        const val HIGH = 10.0
        const val LONG = 7.0
        const val SHORT = 3.0

        /** The fillet's radius, how much deeper it is cut, and how far behind the step's wall the shaft's stands. */
        const val RADIUS = 2.0
        const val DEEPER = 1.0
        const val BACK = 0.5
    }
}
