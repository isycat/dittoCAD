package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val HIGH = 30.0
private const val SINK = 1.75
private const val BORE = 0.8
private const val NEAR = 1e-9
private const val ON = 1e-6
private const val MESHED = 0.01
private const val SAMPLES = 12
private const val STEPS = 2000

/**
 * A fillet round the floor of a shallow counterbore, larger than the counterbore is deep. The wall is lower than the
 * ball's contact on it would be all the way round. The round keeps its surface and ends on the face beyond the wall's
 * top edge, as every blend that grows past a face does: it runs from the floor up to where the top cuts it, smooth
 * into the floor, and nothing of the wall is left. Where the face beyond turns further away, as a countersink does,
 * it cuts the round nowhere: the ball then rolls on the floor and over the wall's top edge.
 *
 * In a curved top the round was refused as reaching outside the part, or stood above it as a collar on the wall's
 * own surface.
 */
class FilletOverAClosedRimTest {
    /** A block with a flat top, or a drum lying on its side, with a counterbore [deep] sunk into the top about a bore right through. */
    private fun sunk(curved: Boolean, deep: Double): Body {
        val base = if (curved) {
            cylinder(HIGH, 20.0, Frame.fromZ(Vec3(-10.0, 0.0, 0.0), Vec3.X), "base")
        } else {
            box(20.0, 20.0, HIGH, Vec3(-10.0, -10.0, 0.0), "base")
        }
        val sink = cylinder(SINK, 5.0, Frame.fromZ(Vec3(0.0, 0.0, HIGH - deep), Vec3.Z), "sink")
        val bore = cylinder(BORE, 40.0, Frame.fromZ(Vec3.ZERO, Vec3.Z), "bore")
        return Booleans.subtract(Booleans.subtract(base, sink).orThrow(), bore).orThrow()
    }

    private fun foot(body: Body, deep: Double): List<Edge> = body.edges.filter { edge ->
        (edge.curve as? Circle)?.let { abs(it.radius - SINK) < NEAR } == true && abs(edge.midpoint.z - (HIGH - deep)) < NEAR
    }

    private fun meshVolume(body: Body): Double = Tessellator().mesh(body).orThrow().faces.sumOf { face ->
        (face.triangles.indices step 3).sumOf { t ->
            val (p, q, w) = (0..2).map { face.positions[face.triangles[t + it]] }
            (p dot (q cross w)) / 6
        }
    }

    private fun rounds(made: Body): List<Face> = made.faces.filter { it.name.value.startsWith("fillet") }

    /**
     * The round of [radius] on [body]'s counterbore, [deep], whose wall stands [wall] high: sound, the wall gone, smooth
     * into the floor, and up to the face [over] the wall along a border the ball of the round passes through as it
     * rests on the floor. Tells the solid and the border's edges.
     */
    private fun rounded(body: Body, deep: Double, radius: Double, over: String): Pair<Body, List<Edge>> {
        val said = "$deep deep at $radius"
        val made = Blends.filletMade(body, foot(body, deep), radius, "fillet").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made), "$said: a sound solid")
        assertTrue(made.faces.none { it.name.value == "sink.side0" }, "$said: nothing of the wall")
        val floor = made.faces.single { it.name.value == "sink.bottom" }
        val top = made.faces.single { it.name.value == over }
        val edges = rounds(made).flatMap { it.edges }.distinct()
        val low = edges.filter { floor in made.facesOn(it) }
        assertTrue(low.isNotEmpty(), "$said: the round reaches the floor")
        low.forEach { edge ->
            val (a, b) = made.facesOn(edge)
            assertTrue((a.normalAt(edge.midpoint) cross b.normalAt(edge.midpoint)).length < ON, "$said: smooth into the floor")
        }
        val border = edges.filter { top in made.facesOn(it) }
        assertTrue(border.isNotEmpty(), "$said: the round reaches the face beyond the wall")
        border.forEach { edge ->
            val round = made.facesOn(edge).single { it in rounds(made) }
            (0..SAMPLES).map { edge.curve.point(edge.start + (edge.end - edge.start) * it / SAMPLES) }.forEach { p ->
                val centre = centreOf(round, p)
                assertTrue(abs(centre.distanceTo(p) - radius) < ON, "$said: the ball passes through the border")
                assertTrue(abs(centre.z - (HIGH - deep) - radius) < ON, "$said: the ball rests on the floor")
            }
        }
        assertTrue(abs(meshVolume(made) / made.properties.volume - 1) < MESHED, "$said: its mesh holds the solid")
        // Each triangle of a round faces the way the round does.
        Tessellator().mesh(made).orThrow().faces.zip(made.faces).filter { it.second in rounds(made) }.forEach { (mesh, face) ->
            (mesh.triangles.indices step 3).forEach { t ->
                val (p, q, w) = (0..2).map { mesh.positions[mesh.triangles[t + it]] }
                assertTrue((((q - p) cross (w - p)) dot face.normalAt((p + q + w) / 3.0)) > 0.0, "$said: ${face.name} is meshed facing out")
            }
        }
        return made to border
    }

    /** How far the ball's centre at the border point [p] of [round] is from the counterbore's axis. */
    private fun fromAxis(round: Face, p: Vec3): Double = centreOf(round, p).let { sqrt(it.x * it.x + it.y * it.y) }

    private fun centreOf(round: Face, at: Vec3): Vec3 = when (val surface = round.surface) {
        is Pipe -> surface.spine.point(surface.spine.parameter(at))
        is Torus -> (at - surface.frame.origin).let { off ->
            val out = off - surface.frame.z * (off dot surface.frame.z)
            surface.frame.origin + out.normalized() * surface.major
        }
        else -> error("a round that is no ball's surface: $surface")
    }

    /** What the ordinary round of [radius] fills round a counterbore of radius [SINK], no higher than its wall, [high]. */
    private fun endedOnTheTop(high: Double, radius: Double): Double {
        // At the angle a from the floor contact the arc is at height r(1 - cos a), r(1 - sin a) from the wall.
        val last = acos(1 - high / radius)
        val ring = { a: Double -> (SINK * SINK - (SINK - radius * (1 - sin(a))).pow(2)) * radius * sin(a) }
        val step = last / STEPS
        return PI * step / 3 * (0..STEPS).sumOf {
            ring(step * it) * (
                if (it == 0 || it == STEPS) {
                    1
                } else if (it % 2 == 1) {
                    4
                } else {
                    2
                }
                )
        }
    }

    /** What a ball of [radius] through the top of a wall [high], resting on the floor, fills round a counterbore of radius [SINK]. */
    private fun rolledOver(high: Double, radius: Double): Double {
        val reach = sqrt(high * (2 * radius - high))
        val low = radius - high
        // The section under the arc from the floor contact to the wall's top, and its moment about the wall.
        val area = radius * reach - (reach * low + radius * radius * asin(reach / radius)) / 2
        val moment = radius * reach * reach / 2 - (radius * radius * radius - low * low * low) / 3
        return 2 * PI * ((SINK - reach) * area + moment)
    }

    @Test
    fun aRoundLargerThanAFlatToppedCounterboreIsDeepEndsOnTheTop() {
        for ((deep, radius) in listOf(0.3 to 0.5, 0.3 to 0.45, 0.1 to 0.5, 0.25 to 0.9)) {
            val body = sunk(curved = false, deep)
            val (made, border) = rounded(body, deep, radius, over = "base.top")
            assertEquals(
                2,
                rounds(made).count {
                    (it.surface as? Torus)?.minor?.let { r -> abs(r - radius) < NEAR } == true
                },
                "a torus in two pieces",
            )
            // The ordinary ball: its centre its radius from the wall's surface.
            border.forEach {
                assertEquals(
                    SINK - radius,
                    fromAxis(
                        made.facesOn(it).single { face ->
                            face in rounds(made)
                        },
                        it.midpoint,
                    ),
                    ON,
                    "the ball touches the wall's surface",
                )
            }
            assertEquals(
                endedOnTheTop(deep, radius),
                made.properties.volume - body.properties.volume,
                ON,
                "$deep deep at $radius: what the round fills",
            )
        }
    }

    @Test
    fun aRoundLargerThanACounterboreInACurvedTopEndsOnTheTop() {
        // The wall is 0.35 to 0.4 mm high round the first, 0.05 to 0.1 mm round the second.
        for ((deep, radius) in listOf(0.4 to 0.5, 0.4 to 0.45, 0.1 to 0.5, 0.1 to 0.2)) {
            val body = sunk(curved = true, deep)
            val (made, border) = rounded(body, deep, radius, over = "base.side0")
            border.forEach {
                assertEquals(
                    SINK - radius,
                    fromAxis(
                        made.facesOn(it).single { face ->
                            face in rounds(made)
                        },
                        it.midpoint,
                    ),
                    ON,
                    "the ball touches the wall's surface",
                )
            }
            val grew = made.properties.volume - body.properties.volume
            // Less than round a wall as high as its highest all round, more than round one as low as its lowest.
            val lowest = deep - (HIGH - sqrt(HIGH * HIGH - SINK * SINK))
            assertTrue(grew < endedOnTheTop(deep, radius) && grew > endedOnTheTop(lowest, radius), "$deep deep at $radius: fills $grew")
        }
    }

    @Test
    fun aRoundLargerThanTheWallUnderACountersinkRollsOverTheWallsTopEdge() {
        // A counterbore 0.5 deep whose top edge is cut back 0.3: its wall stands 0.2 high under a cone that opens upward.
        val plain = sunk(curved = false, 0.5)
        val rim = plain.edges.filter { edge ->
            (edge.curve as? Circle)?.let { abs(it.radius - SINK) < NEAR } == true &&
                abs(edge.midpoint.z - HIGH) < NEAR
        }
        val body = Blends.chamfer(plain, rim, 0.3, "sunk").orThrow()
        val cone = body.faces.single { it.name.value.startsWith("sunk") }.name.value
        // The cone, run on down into the counterbore, passes clear of the arc of a ball this large.
        for (radius in listOf(0.5, 0.4)) {
            val (made, border) = rounded(body, 0.5, radius, over = cone)
            val wall = body.faces.single { it.name.value == "sink.side0" }.surface
            border.forEach {
                assertTrue(
                    abs(wall.signedDistance(it.midpoint)) < ON,
                    "at $radius: the border is the wall's own top edge, ${wall.signedDistance(it.midpoint)} off at ${it.midpoint}",
                )
            }
            assertEquals(rolledOver(0.2, radius), made.properties.volume - body.properties.volume, ON, "at $radius: what the ball fills")
        }
    }

    @Test
    fun aRoundSmallerThanTheCounterboreIsDeepIsTheOrdinaryOne() {
        val body = sunk(curved = false, 0.3)
        val made = Blends.filletMade(body, foot(body, 0.3), 0.2, "fillet").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made), "a sound solid")
        assertTrue(made.faces.any { it.name.value == "sink.side0" }, "the wall stands above the round")
        assertEquals(1, rounds(made).size, "one round")
    }
}
