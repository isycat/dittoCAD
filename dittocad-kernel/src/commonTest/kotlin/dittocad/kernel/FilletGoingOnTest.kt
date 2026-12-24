package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

private const val RADIUS = 0.5

/** A fillet of one edge runs on past the edge's ends until the part's own faces cut it, and ends in no face of its cutter. */
class FilletGoingOnTest {
    private fun assertOneFaceMore(body: Body, made: Body) {
        assertEquals(emptyList(), BodyCheck.findings(made), "a sound solid")
        val were = body.faces.map { it.name }.toSet()
        assertEquals(1, made.faces.count { it.name !in were }, "the fillet's one face: ${made.faces.map { it.name } - were}")
    }

    /** A block whose side's upper edge is one line, along a rib in the middle hollowed out to meet it and along the flat top beside. */
    private fun ribbed(): Body {
        val rib = Booleans.subtract(
            box(RIB_WIDTH, RIB_LENGTH, RIB_HEIGHT, Vec3(-RIB_WIDTH, -RIB_LENGTH / 2, 0.0), "rib"),
            Solids.cylinder(HOLLOW, 2 * LENGTH, "hollow", Frame(Vec3(AXIS_OUT, LENGTH, axisUp), Vec3.X, Vec3.Z)).orThrow(),
        ).orThrow()
        return Booleans.union(box(WIDTH, LENGTH, HEIGHT, Vec3(-WIDTH, -LENGTH / 2, -HEIGHT), "block"), rib).orThrow()
    }

    private val axisUp = sqrt(HOLLOW * HOLLOW - AXIS_OUT * AXIS_OUT)

    @Test
    fun aFilletAlongARibRunsOnAlongTheWholeSide() {
        val body = ribbed()
        val edge = body.edges.single { abs(it.midpoint.x) < 1e-9 && abs(it.midpoint.y) < 1e-9 && abs(it.midpoint.z) < 1e-9 }
        val made = Blends.filletMade(body, listOf(edge), RADIUS, "round").orThrow()
        assertOneFaceMore(body, made)
        val taken = RIB_LENGTH * section { x, z -> square(x - AXIS_OUT) + square(z - axisUp) > square(HOLLOW) } +
            (LENGTH - RIB_LENGTH) * section { _, z -> z < 0.0 }
        assertNear(taken, MassProperties.of(body).volume - MassProperties.of(made).volume, relative = 1e-3, what = "taken:")
    }

    /** What the ball resting on the side and in the hollow leaves out of the corner between them, of the part [solid] tells. */
    private fun section(solid: (Double, Double) -> Boolean): Double {
        val out = AXIS_OUT + RADIUS
        val centre = axisUp - sqrt(square(HOLLOW + RADIUS) - square(out))
        val step = RADIUS / STEPS
        return (0 until STEPS).sumOf { i ->
            val x = -(i + 0.5) * step
            (0 until 2 * STEPS).count { j ->
                val z = centre + (j + 0.5) * step
                val above = (z - centre) * out > (x + RADIUS) * (axisUp - centre)
                !above && solid(x, z) && square(x + RADIUS) + square(z - centre) > square(RADIUS)
            } * step * step
        }
    }

    @Test
    fun aFilletWhereAFlatCutsAChamferedPegRunsOnOverBothSidesOfIt() {
        val peg = Solids.cylinder(PEG, PEG_LENGTH, "peg").orThrow()
        val rim = peg.edges.single { it.isClosed && abs(it.midpoint.z - PEG_LENGTH) < 1e-9 }
        val chamfered = Blends.chamfer(peg, listOf(rim), CHAMFER, "chamfer").orThrow()
        val beyond = box(PEG, 3 * PEG, 2 * PEG_LENGTH, Vec3(FLAT, -3 * PEG / 2, -PEG_LENGTH / 2), "flat")
        val body = Booleans.subtract(chamfered, beyond).orThrow()
        val made = Blends.filletMade(body, listOf(body.cutChamfer(1.0)), RADIUS, "round").orThrow()
        assertOneFaceMore(body, made)
        assertEquals(0.0, MassProperties.of(made).centroid.y, 1e-7, "as much taken either side of the middle")
    }

    @Test
    fun aFilletOfOnePieceOfAnEdgeEndsAtTheSplit() {
        val block = box(WIDTH, LENGTH, HEIGHT, Vec3(-WIDTH, -LENGTH / 2, -HEIGHT), "block")
        val whole = block.edges.single { abs(it.midpoint.x) < 1e-9 && abs(it.midpoint.z) < 1e-9 }
        val body = block.drawnInTwo(whole)
        val pieces = body.edges.filter { abs(it.midpoint.x) < 1e-9 && abs(it.midpoint.z) < 1e-9 }
        assertEquals(2, pieces.size)
        val taken = RADIUS * RADIUS * (1 - PI / 4) * LENGTH / 2
        pieces.forEach { piece ->
            val made = Blends.filletMade(body, listOf(piece), RADIUS, "round").orThrow()
            assertEquals(emptyList(), BodyCheck.findings(made), "a sound solid")
            assertNear(taken, MassProperties.of(body).volume - MassProperties.of(made).volume, relative = 1e-6, what = "taken:")
        }
    }

    /** This with [edge] drawn in two pieces that meet at its middle. */
    private fun Body.drawnInTwo(edge: Edge): Body {
        val middle = Vertex(edge.midpoint)
        val at = (edge.start + edge.end) / 2
        val pieces = listOf(
            Edge(edge.curve, edge.start, at, edge.startVertex, middle),
            Edge(edge.curve, at, edge.end, middle, edge.endVertex),
        )
        val redrawn = { use: Coedge ->
            if (use.edge !== edge) listOf(use) else pieces.map { Coedge(it, use.forward) }.let { if (use.forward) it else it.reversed() }
        }
        val rim = { loop: Loop -> Loop(loop.coedges.flatMap(redrawn)) }
        return Body(faces.map { Face(it.surface, it.forward, it.loops.map(rim), it.name) })
    }

    /** The edge of the flat and the chamfer on the side of the middle [way] tells. */
    private fun Body.cutChamfer(way: Double): Edge = edges.single { edge ->
        val sides = facesOn(edge).map { it.surface }
        sides.any { it is Cone } && sides.any { it is Plane && abs(it.frame.z.x) > 0.5 } && edge.midpoint.y * way > 0.0
    }

    private fun square(a: Double): Double = a * a

    private companion object {
        const val WIDTH = 20.0
        const val LENGTH = 60.0
        const val HEIGHT = 10.0
        const val RIB_WIDTH = 10.0
        const val RIB_LENGTH = 24.0
        const val RIB_HEIGHT = 4.0
        const val HOLLOW = 18.0
        const val AXIS_OUT = 3.4
        const val STEPS = 1000
        const val PEG = 2.2
        const val PEG_LENGTH = 3.0
        const val CHAMFER = 0.1
        const val FLAT = 2.0
    }
}
