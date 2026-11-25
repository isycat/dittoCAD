package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.TubeSeam
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A rib's two top edges rounded by half its width meet across its top and leave nothing of it: the full round, one
 * half-cylinder from wall to wall. Where the rib tapers to a tip, as the door stop's 2 mm rib does once its radius 8
 * fillet comes off (its wall runs straight into the outer round there), the full round parts where the walls part:
 * each wall's fillet goes on alone, the two touching along the section where the walls part and crossing in a ridge
 * from there to the tip.
 */
class FullRoundTest {
    /** A rib 2 mm wide along y, from y -28 to 0, 10 mm tall. */
    private val rib = box(2.0, 28.0, 10.0, Vec3(43.0, -28.0, 0.0), "rib")

    @Test
    fun aRibsTopEdgesRoundedByHalfItsWidthAreOneHalfCylinder() {
        val top = rib.edges.filter { e ->
            listOf(e.startVertex.position, e.endVertex.position).all { abs(it.z - 10.0) < 1e-9 } &&
                e.isAlong(Vec3.Y)
        }
        assertEquals(2, top.size, "the rib's two long top edges")
        val round = Blends.fillet(rib, top, 1.0, "round").orThrow()
        val halves = round.faces.filter { it.surface is Cylinder }
        assertEquals(1, halves.size, "the two fillets are one face: ${round.faces.map { it.name.value }}")
        assertTrue(round.faces.none { abs(it.bounds.max.z - 10.0) < 1e-9 && it.bounds.min.z > 9.0 }, "nothing is left of the top")
        val properties = checkedProperties(round)
        assertNear(2.0 * 28.0 * 10.0 - 28.0 * (2.0 - PI / 2.0), properties.volume, what = "the volume:")
    }

    /**
     * The rib with its end at y -28 run on as a quarter of a 12 mm round about x 33, cut at x 45 by the round and at
     * its top by a slope, as the door stop's: the wall at x 43 meets the round in a tip at y -27.47.
     */
    private val fin: Body = run {
        val round = cylinder(12.0, 30.0, Frame(Vec3(33.0, -28.0, 0.0), Vec3.X, Vec3.Y), "turn")
        val quarter = Booleans.intersect(round, box(3.0, 12.0, 30.0, Vec3(43.0, -40.0, 0.0), "quarter")).orThrow()
        val whole = Booleans.union(box(2.0, 28.0, 30.0, Vec3(43.0, -28.0, 0.0), "fin"), quarter).orThrow()
        val up = Vec3(0.0, 0.848, 0.53).normalized()
        val corner = Vec3(44.0, -20.0, 14.0) - Vec3.X * 50.0 - up * 50.0
        Booleans.subtract(whole, Solids.box(Vec3(100.0, 100.0, 50.0), "slope", Frame(corner, Vec3.X, up)).orThrow()).orThrow()
    }

    private fun topAt(y: Double) = 14.0 + (y + 20.0) * 0.53 / 0.848

    /** The fin's edges round its sloped top, but the one across its end at y 0. */
    private val finTop: List<Edge> = fin.edges.filter { e ->
        listOf(e.startVertex.position, e.endVertex.position, e.midpoint).all { abs(it.z - topAt(it.y)) < 1e-7 } && abs(e.midpoint.y) > 1e-9
    }

    @Test
    fun aFullRoundOnATaperingRibPartsIntoTwoFilletsMeetingInARidge() {
        assertEquals(3, finTop.size, "the top's edges along both walls and the round")
        val inner = finTop.filter { e -> listOf(e.startVertex, e.endVertex).all { abs(it.position.x - 43.0) < 1e-9 } }
        val outer = Blends.fillet(fin, finTop - inner.toSet(), 1.0, "outer").orThrow()
        val wall = Blends.fillet(fin, inner, 1.0, "wall").orThrow()
        val round = Blends.fillet(fin, finTop, 1.0, "round").orThrow()
        assertTrue(round.edges.any { it.curve is TubeSeam }, "the fillets meet in a ridge")
        val volume = checkedProperties(round).volume
        // Each fillet takes away what it alone would; where they meet they take some of it twice.
        val (alone, other, before) = Triple(outer.properties.volume, wall.properties.volume, fin.properties.volume)
        assertTrue(volume < minOf(alone, other), "less is left than either takes away: $volume, $alone, $other")
        assertTrue(volume > alone + other - before, "more is left than both took apart: $volume, ${alone + other - before}")
    }

    private fun Edge.isAlong(axis: Vec3) = abs((endVertex.position - startVertex.position).normalized() dot axis) > 1.0 - 1e-9
}
