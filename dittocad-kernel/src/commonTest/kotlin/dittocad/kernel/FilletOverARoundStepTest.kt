package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A fillet wider than the step it fills, on a shaft from 5 to 8 mm radius and in a bore stepped the same way: the ball
 * touches the wall and rolls over the step's edge, as it does over a straight step's. It is one face all the way round,
 * so the edge it leaves is one too, and a fillet of that edge runs all the way round and smoothly into the first.
 */
class FilletOverARoundStepTest {
    private val shaft: Body = Booleans.union(about(WIDE, FOOT, 0.0, "wide"), about(THIN, FOOT, FOOT, "thin")).orThrow()

    private val bore: Body = run {
        val block = box(40.0, 40.0, 2 * FOOT, Vec3(-20.0, -20.0, 0.0), "block")
        val narrow = Booleans.subtract(block, about(THIN, 2 * FOOT + 2, -1.0, "narrow")).orThrow()
        Booleans.subtract(narrow, about(WIDE, FOOT + 1, FOOT, "wide")).orThrow()
    }

    private fun about(radius: Double, high: Double, from: Double, name: String): Body =
        cylinder(radius, high, Frame.fromZ(Vec3(0.0, 0.0, from), Vec3.Z), name)

    private fun ring(body: Body, radius: Double): Edge = body.edges.single {
        abs(it.midpoint.z - FOOT) < NEAR && (it.curve as? Circle)?.let { circle -> abs(circle.radius - radius) < NEAR } == true
    }

    private fun filled(body: Body, at: Double, name: String): Body {
        val made = Blends.fillet(body, listOf(ring(body, at)), RADIUS, name).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made), "a sound solid")
        assertEquals(1, made.faces.count { it.name.value.startsWith(name) }, "one face all the way round")
        return made
    }

    /** What lies between the step's flat and a surface [high] over it at each distance from the axis, from the thin radius to the wide. */
    private fun ringOf(high: (Double) -> Double): Double {
        val step = (WIDE - THIN) / PARTS
        return step * (0 until PARTS).sumOf { i -> (THIN + (i + 0.5) * step).let { 2 * PI * it * high(it) } }
    }

    /** How high over the step the ball stands that touches the wall and passes through the step's edge. */
    private val centre = sqrt(RADIUS * RADIUS - (RADIUS - WIDE + THIN) * (RADIUS - WIDE + THIN))

    private fun arc(off: Double) = sqrt(RADIUS * RADIUS - off * off)

    @Test
    fun theOutsideRoundEndsAtTheInsideEdge() {
        listOf(shaft to WIDE, bore to THIN).forEach { (body, at) ->
            val inner = if (body === shaft) THIN else WIDE
            val major = if (body === shaft) WIDE - RADIUS else THIN + RADIUS
            val edge = ring(body, at)
            listOf(filled(body, at, "outer"), Blends.filletMade(body, listOf(edge), RADIUS, "outer").orThrow()).forEach { made ->
                assertEquals(emptyList(), BodyCheck.findings(made))
                val rim = ring(made, inner)
                val torus = made.facesOn(rim).single { it.surface is Torus }.surface as Torus
                assertEquals(major, torus.major, NEAR)
                assertEquals(FOOT - centre, torus.frame.origin.z, NEAR)
                val taken = ringOf { centre - arc(it - major) }
                assertEquals(taken, body.properties.volume - made.properties.volume, CLOSE)
            }
        }
    }

    @Test
    fun anOutsideRoundWhoseCentreReachesOrPassesTheAxisEndsOnTheSameRim() {
        val width = WIDE - THIN
        val edge = ring(shaft, WIDE)
        listOf(WIDE, WIDE + width).forEach { radius ->
            val made = Blends.filletMade(shaft, listOf(edge), radius, "outer").orThrow()
            assertEquals(emptyList(), BodyCheck.findings(made))
            val rim = ring(made, THIN)
            val torus = made.facesOn(rim).single { it.surface is Torus }.surface as Torus
            assertEquals(WIDE - radius, torus.major, NEAR)
            assertEquals(FOOT - sqrt(width * (2 * radius - width)), torus.frame.origin.z, NEAR)
        }
    }

    @Test
    fun theBallRollsOverTheEdgeOfAShaftsStep() {
        val exact = ringOf { centre - arc(THIN + RADIUS - it) }
        assertEquals(exact, filled(shaft, THIN, "fillet").properties.volume - shaft.properties.volume, CLOSE)
    }

    @Test
    fun theBallRollsOverTheEdgeOfABoresStep() {
        val exact = ringOf { centre - arc(it - WIDE + RADIUS) }
        assertEquals(exact, filled(bore, WIDE, "fillet").properties.volume - bore.properties.volume, CLOSE)
    }

    @Test
    fun aFilletOfTheEdgeLeftRunsSmoothlyIntoTheFirst() {
        val made = filled(filled(shaft, THIN, "inner"), WIDE, "outer")
        // The outer ball touches the shaft from inside and the inner ball, halfway between their centres.
        val (inner, outer) = THIN + RADIUS to WIDE - RADIUS
        val low = centre - sqrt(4 * RADIUS * RADIUS - (inner - outer) * (inner - outer))
        val exact = ringOf { r -> if (r < (inner + outer) / 2) centre - arc(inner - r) else low + arc(r - outer) }
        assertEquals(exact, made.properties.volume - shaft.properties.volume, CLOSE)
    }

    private companion object {
        const val THIN = 5.0
        const val WIDE = 8.0
        const val FOOT = 20.0
        const val RADIUS = 5.0
        const val PARTS = 20_000
        const val NEAR = 1e-9
        const val CLOSE = 1e-4
    }
}
