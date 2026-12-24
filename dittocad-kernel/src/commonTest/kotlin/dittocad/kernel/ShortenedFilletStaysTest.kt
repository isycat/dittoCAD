package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FaceMoves
import dittocad.kernel.construct.Resurfacing
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.written
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A shaft with a flat, rounded where the two meet and round its top, the fillet along the flat's top a file's B-spline. */
class ShortenedFilletStaysTest {
    private fun part(): Pair<Body, Face> {
        val shaft = Solids.cylinder(RADIUS, HIGH, "shaft").orThrow()
        val beyond = Solids.box(Vec3(RADIUS, 4 * RADIUS, 2 * HIGH), "beyond", Frame.WORLD.copy(origin = Vec3(FLAT, -2 * RADIUS, -HIGH / 2)))
        val sharp = Booleans.subtract(shaft, beyond.orThrow()).orThrow()
        val corners = sharp.edges.filter { edge -> abs(edge.midpoint.z - HIGH / 2) < 1e-9 && abs(edge.midpoint.x - FLAT) < 1e-9 }
        val upright = Blends.fillet(sharp, corners, CORNER, "corner").orThrow()
        val top = upright.faces.single { face -> face.edges.all { abs(it.midpoint.z - HIGH) < 1e-9 } }
        val rounded = Blends.fillet(upright, top.edges, RIM, "rim").orThrow()
        val along = rounded.faces.single { face -> (face.surface as? Cylinder)?.let { abs(it.frame.z.y) > 0.5 } == true }
        val written = Face(splineOf(along), true, along.loops, along.name, along.origins)
        return Body(rounded.faces.map { if (it === along) written else it }) to written
    }

    private fun splineOf(face: Face): BSplineSurface = (face.surface as Cylinder).let { round ->
        val heights = face.edges.map { (it.startVertex.position - round.frame.origin) dot round.frame.z }
        round.written(face.edges.first().midpoint, heights.min(), heights.max(), face.forward)
    }

    /**
     * The part's volume, less a constant: its outline is the shaft's, less the flat, drawn in by CORNER and out again, and the
     * rim's fillet takes its section along the whole outline, which turns once round whatever the radius.
     */
    private fun volume(radius: Double): Double {
        val (reach, flat) = (radius - CORNER) to (FLAT - CORNER)
        val (turn, half) = (PI - acos(flat / reach)) to sqrt(reach * reach - flat * flat)
        val round = 2 * (reach * turn + half)
        return (reach * reach * turn + flat * half + round * CORNER) * HIGH - round * RIM * RIM * (1 - PI / 4)
    }

    /** The shaft moved out draws the fillet along the flat longer, and moved in shorter: only the longer one is rolled anew. */
    @Test
    fun theFilletMadeShorterKeepsItsSurface() {
        val (body, along) = part()
        val shaft = body.faces.single { face -> (face.surface as? Cylinder)?.let { abs(it.radius - RADIUS) < 1e-9 } == true }
        for (by in listOf(0.5, -0.5)) {
            val move = FaceMoves.moverOf(body, shaft.name, if (by < 0.0) -1.0 else 1.0, Tolerance.DEFAULT)(abs(by))
            val made = Resurfacing(body, move, Tolerance.DEFAULT).result()
            assertTrue(BodyCheck.findings(made).isEmpty(), "moved $by")
            assertEquals(body.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet(), "no step, moved $by")
            assertEquals(volume(RADIUS + by) - volume(RADIUS), made.properties.volume - body.properties.volume, 1e-6, "moved $by")
            assertEquals(by < 0.0, assertNotNull(made.faceCalled(along.name)).surface == along.surface, "its surface kept, moved $by")
        }
    }

    private companion object {
        const val RADIUS = 10.0
        const val HIGH = 8.0
        const val FLAT = 5.0
        const val CORNER = 2.0
        const val RIM = 0.5
    }
}
