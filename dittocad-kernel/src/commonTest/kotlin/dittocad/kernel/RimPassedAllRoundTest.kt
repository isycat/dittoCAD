package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FaceOffsets
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A closed rim of several fillets, one of them with no radius left: the edge its sides meet in passes all the others, and the rim goes whole. */
class RimPassedAllRoundTest {
    /** A circle of [BORE] round the origin, its two wide arcs written as B-splines and the two narrow ones between them as arcs. */
    private fun wall(): Profile {
        val corners = listOf(NARROW, PI - NARROW, PI + NARROW, 2 * PI - NARROW).map { Vec2(BORE * cos(it), BORE * sin(it)) }
        val segments = corners.indices.map { i ->
            val to = corners[(i + 1) % corners.size]
            if (i % 2 == 0) Segment.CurveTo(to, wide(corners[i], to)) else Segment.ArcTo(to, Vec2(0.0, 0.0), true)
        }
        return Profile(ProfileLoop.Path(corners.first(), segments))
    }

    private fun wide(from: Vec2, to: Vec2): BSplineCurve {
        val points = listOf(from, Vec2(0.0, from.y / (sin(NARROW) * sin(NARROW))), to).map { Vec3(it.x, it.y, 0.0) }
        return BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), points, listOf(1.0, sin(NARROW), 1.0))
    }

    private fun goesWhole(sharp: Body, rim: List<Edge>, volume: Double) {
        val body = Blends.fillet(sharp, rim, RADIUS, "rim").orThrow()
        val fillets = body.faces.map { it.name } - sharp.faces.map { it.name }.toSet()
        assertEquals(rim.size, fillets.size)
        fillets.forEach { picked ->
            val made = FaceOffsets.offset(body, picked, -GONE).orThrow()
            assertTrue(BodyCheck.findings(made).isEmpty())
            assertEquals(sharp.faces.associate { it.name to it.surface }, made.faces.associate { it.name to it.surface })
            assertEquals(volume, made.properties.volume, 1e-5, "without $picked")
        }
    }

    /** A shaft with a bore across it, the bore's wall in two wide faces and two narrow ones between them. */
    @Test
    fun roundABoreAcrossAShaft() {
        val shaft = Solids.extrude(Profile.circle(SHAFT), Frame(Vec3(-LONG / 2, 0.0, 0.0), Vec3.Y, Vec3.Z), LONG, "shaft").orThrow()
        val bore = Solids.extrude(wall(), Frame(Vec3(0.0, 0.0, -LONG / 2), Vec3.X, Vec3.Y), LONG, "bore").orThrow()
        val bored = Booleans.subtract(shaft, bore).orThrow()
        val rim = bored.edges.filter { edge ->
            listOf(edge.startVertex.position, edge.endVertex.position, edge.midpoint).all { it.z < 0.0 && hypot(it.x, it.y) < BORE + 1e-6 }
        }
        val steps = 2000
        val across = (0 until steps).sumOf { step ->
            val angle = (step + 0.5) / steps * PI - PI / 2
            val chord = 2 * BORE * cos(angle)
            chord * 2 * sqrt(SHAFT * SHAFT - BORE * BORE * sin(angle) * sin(angle)) * BORE * cos(angle)
        } * PI / steps
        goesWhole(bored, rim, PI * SHAFT * SHAFT * LONG - across)
    }

    private companion object {
        const val SHAFT = 3.0
        const val BORE = 1.0
        const val LONG = 10.0
        const val NARROW = 0.5
        const val RADIUS = 0.1
        const val GONE = 0.5
    }
}
