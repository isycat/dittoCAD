package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.CUTTER_FOLD_MESSAGE
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.laidBeside
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotSame

/**
 * A fillet refused because its cutter folds back at 180 degrees against the solid is not retried after laying loose
 * edges onto their faces: tightening edges onto the same surfaces does not unfold the cutter, so retrying doubles the
 * boolean and tracing work for the same refusal.
 */
class CutterFoldRefusalWorkTest {
    private fun pocketWithTangentBore(): Body {
        val block = Solids.box(Vec3(BLOCK_X, BLOCK_Y, BLOCK_Z), "block").orThrow()
        val cutBox = Solids.box(
            Vec3(POCKET_X, POCKET_Y, BLOCK_Z),
            "cut",
            Frame(Vec3(POCKET_ORIGIN_X, POCKET_ORIGIN_Y, POCKET_FLOOR_Z), Vec3.X, Vec3.Y),
        ).orThrow()
        val vertical = cutBox.edges.filter {
            abs(it.startVertex.position.z - it.endVertex.position.z) > 1.0 &&
                it.midpoint.x < POCKET_ORIGIN_X + HALF
        }
        val pocketCut = Blends.fillet(cutBox, vertical, CORNER_RADIUS, "c").orThrow()
        val pocketed = Booleans.subtract(block, pocketCut, Tolerance.DEFAULT).orThrow()
        val boreCentre = Vec3(POCKET_ORIGIN_X + BORE_RADIUS, POCKET_ORIGIN_Y + POCKET_Y / 2.0, -1.0)
        val bore = Solids.cylinder(BORE_RADIUS, POCKET_FLOOR_Z + 2.0, "bore", Frame(boreCentre, Vec3.X, Vec3.Y)).orThrow()
        return Booleans.subtract(pocketed, bore, Tolerance.DEFAULT).orThrow()
    }

    private fun pocketWall(body: Body): FaceName = body.faces.single { face ->
        face.name.value.startsWith("cut.side") && face.normalAt(face.edges.first().midpoint).x > HALF
    }.name

    private fun pocketFloorCorner(body: Body): List<Edge> = Blends.edgesBetween(body, pocketWall(body), FaceName("cut.bottom"))

    private fun withLooseCorner(body: Body, at: Vec3, off: Double): Body {
        val corner = body.vertices.first { it.position.distanceTo(at) <= CORNER_MATCH }
        val moved = Vertex(corner.position + Vec3(off, -off, off))
        val replaced = body.edges.filter { it.startVertex === corner || it.endVertex === corner }.associateWith { edge ->
            val from = if (edge.startVertex === corner) moved else edge.startVertex
            val to = if (edge.endVertex === corner) moved else edge.endVertex
            val line = Line(from.position, (to.position - from.position).normalized())
            Edge(line, 0.0, line.parameter(to.position), from, to)
        }
        return Body(
            body.faces.map { face ->
                val loops = face.loops.map { loop ->
                    Loop(loop.coedges.map { use -> replaced[use.edge]?.let { Coedge(it, use.forward) } ?: use })
                }
                Face(face.surface, face.forward, loops, face.name, face.origins)
            },
        )
    }

    private fun loosePocket(): Body = pocketWithTangentBore()
        .let { withLooseCorner(it, Vec3(POCKET_ORIGIN_X + POCKET_X, POCKET_ORIGIN_Y, POCKET_FLOOR_Z), LOOSE_OFF) }
        .let { withLooseCorner(it, Vec3(BLOCK_X, BLOCK_Y, 0.0), LOOSE_OFF * 2.0) }

    @Test
    fun cutterFoldRefusalDoesNotRetryOnLooseEdges() {
        val exact = pocketWithTangentBore()
        val loose = loosePocket()
        val exactEdges = pocketFloorCorner(exact)
        val looseEdges = pocketFloorCorner(loose)
        assertNotSame(
            loose,
            loose.laidBeside(looseEdges.flatMap(loose::facesOn).distinct(), Tolerance.DEFAULT).body,
            "the near block corner must be loose enough that laidBeside would rewrite it if retried",
        )
        val runsBeforeExact = BooleanWork.runs
        val exactOutcome = assertIs<Outcome.Failed>(Blends.filletMade(exact, exactEdges, FILLET_RADIUS, "f"))
        val exactRuns = BooleanWork.runs - runsBeforeExact
        assertEquals(FailureKind.UNSUPPORTED_GEOMETRY, exactOutcome.failure.kind)
        assertEquals(CUTTER_FOLD_MESSAGE, exactOutcome.failure.message)

        val runsBeforeLoose = BooleanWork.runs
        val looseOutcome = assertIs<Outcome.Failed>(Blends.filletMade(loose, looseEdges, FILLET_RADIUS, "f"))
        val looseRuns = BooleanWork.runs - runsBeforeLoose
        assertEquals(FailureKind.UNSUPPORTED_GEOMETRY, looseOutcome.failure.kind)
        assertEquals(CUTTER_FOLD_MESSAGE, looseOutcome.failure.message)
        assertEquals(exactRuns, looseRuns, "cutter-fold refusal must not retry on laidBeside")
    }

    @Test
    fun cutterFoldRefusalWorkDoesNotGrowWithUnrelatedSolids() {
        fun measured(unrelated: Int): Pair<Long, Long> {
            val stock = loosePocket()
            val extras = (0 until unrelated).map { i ->
                Solids.box(Vec3(1.0, 1.0, 1.0), "u$i", Frame(Vec3(OFFSET_X + i * SPACING_X, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
            }
            val body = Body(stock.faces + extras.flatMap { it.faces })
            val edges = pocketFloorCorner(body)
            val runsBefore = BooleanWork.runs
            val cellsBefore = TracingWork.cells
            val outcome = assertIs<Outcome.Failed>(Blends.filletMade(body, edges, FILLET_RADIUS, "f"))
            assertEquals(CUTTER_FOLD_MESSAGE, outcome.failure.message)
            return (BooleanWork.runs - runsBefore) to (TracingWork.cells - cellsBefore)
        }
        assertEquals(measured(SMALL_DOC), measured(LARGE_DOC), "cutter-fold refusal work must stay constant across document size")
    }

    private companion object {
        const val BLOCK_X = 12.0
        const val BLOCK_Y = 10.0
        const val BLOCK_Z = 6.0
        const val POCKET_X = 6.0
        const val POCKET_Y = 6.0
        const val POCKET_ORIGIN_X = 4.0
        const val POCKET_ORIGIN_Y = 2.0
        const val POCKET_FLOOR_Z = 1.0
        const val CORNER_RADIUS = 1.5
        const val BORE_RADIUS = 2.5
        const val FILLET_RADIUS = 0.5
        const val HALF = 0.5
        const val LOOSE_OFF = 1e-5
        const val CORNER_MATCH = 1e-6
        const val OFFSET_X = 100.0
        const val SPACING_X = 3.0
        const val SMALL_DOC = 10
        const val LARGE_DOC = 1_000
    }
}
