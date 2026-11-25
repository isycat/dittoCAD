package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.BooleanKind
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val SIDE = 10.0
private const val TOOL = 2.0

/** How far the file's edge lies off its vertices and faces: as a NIST test part's circles lie off theirs. */
private const val OFF = 3e-4

/** How far another edge strays: as far as the same part's worst B-spline edge, beyond what a file may be loose by. */
private const val ASTRAY = 0.03

/**
 * A solid read from a file can hold an edge whose line misses its vertices by a fraction of a micron, as a public NIST
 * test part does (report 405): the file's own accuracy. A fillet, a chamfer, a cut or a union far from that edge carry
 * it over as it is, as does a face moved, and each failed, its result named invalid for the operand's own edge. A
 * result fails now for what the operation made wrong alone.
 */
class InheritedDefectTest {
    private val whole = Solids.box(Vec3(SIDE, SIDE, SIDE), "box").orThrow()

    /** The edge of [whole] along [direction] through the middle of its box's [corner], each coordinate -1, 0 or 1. */
    private fun edge(direction: Vec3, corner: Vec3): Edge = whole.bounds.let { b ->
        val at = b.center + Vec3((b.max.x - b.min.x) * corner.x, (b.max.y - b.min.y) * corner.y, (b.max.z - b.min.z) * corner.z) * 0.5
        whole.edges.single { abs((it.curve as Line).direction dot direction) > 0.5 && it.midpoint.distanceTo(at) < 1e-9 }
    }

    /** The edge blended: along x, at the front and the bottom. */
    private val blended = edge(Vec3.X, Vec3(0.0, -1.0, -1.0))

    /**
     * A box with its upright edge at the back right moved [OFF] off its vertices and its two faces, and its edge along x
     * at the back of the top [ASTRAY] off: further than a file is loose, so the box is worked on at the model's own
     * resolution. Neither is on a face the blend or the corner cut changes.
     */
    private val box: Body = run {
        val far = edge(Vec3.Z, Vec3(1.0, 1.0, 0.0))
        val across = edge(Vec3.X, Vec3(0.0, 1.0, 1.0))
        val moved = { edge: Edge, by: Double ->
            val line = edge.curve as Line
            val out = (edge.midpoint - whole.bounds.center).let { it - line.direction * (it dot line.direction) }.normalized()
            Edge(Line(line.origin + out * by, line.direction), edge.start, edge.end, edge.startVertex, edge.endVertex)
        }
        val replaced = mapOf(far to moved(far, OFF), across to moved(across, ASTRAY), blended to blended)
        Body(
            whole.faces.map { face ->
                val loops = face.loops.map { loop ->
                    Loop(
                        loop.coedges.map { use ->
                            replaced[use.edge]?.let { Coedge(it, use.forward) }
                                ?: use
                        },
                    )
                }
                Face(face.surface, face.forward, loops, face.name)
            },
        )
    }

    /** A cube of [TOOL] at the box's corner nearest the origin, half in it. */
    private val corner = Solids.box(Vec3(TOOL, TOOL, TOOL), "tool", Frame(box.bounds.min - Vec3(1.0, 1.0, 1.0), Vec3.X, Vec3.Y)).orThrow()

    /** That [made] is done, and its volume the box's own, as the box measures with its stray edges, changed by [change]. */
    private fun assertVolume(made: Outcome<Body>, change: Double, what: String) {
        val body = assertIs<Outcome.Done<Body>>(made, "$what: $made").value
        val volume = box.properties.volume + change
        assertTrue(abs(body.properties.volume - volume) <= volume * 1e-9, "$what: ${body.properties.volume}, $volume")
    }

    @Test
    fun theBoxHoldsItsFilesEdgeAsTheFileHasIt() {
        val said = BodyCheck.findings(box).map { it.message }
        assertTrue(said.any { "vertex is off its curve" in it }, said.toString())
    }

    @Test
    fun aCutFarFromTheFilesEdgeIsMade() = assertVolume(Booleans.apply(BooleanKind.SUBTRACTION, box, corner), -1.0, "the cut")

    @Test
    fun aUnionFarFromTheFilesEdgeIsMade() = assertVolume(Booleans.apply(BooleanKind.UNION, box, corner), 7.0, "the union")

    @Test
    fun aFilletFarFromTheFilesEdgeIsMade() {
        val radius = 1.0
        assertVolume(Blends.fillet(box, listOf(blended), radius, "fillet"), -(1 - PI / 4) * radius * radius * SIDE, "the fillet")
    }

    /**
     * What the fillet's result carries over of the file's edges is told the box's own by the box's edges and faces
     * alone: its uses of edges, its edges' ends and how far its edges lie off its faces. The box is not checked whole
     * for it, its shell's facing and its edges' crossings and passes asked anew of every face.
     */
    @Test
    fun aFilletFarFromTheFilesEdgeChecksOnlyTheResultWhole() {
        val before = CheckWork.solids
        assertIs<Outcome.Done<Body>>(Blends.fillet(box, listOf(blended), 1.0, "fillet"))
        assertEquals(1L, CheckWork.solids - before, "solids checked whole")
    }

    @Test
    fun aChamferFarFromTheFilesEdgeIsMade() {
        assertVolume(Blends.chamfer(box, listOf(blended), 1.0, "chamfer"), -0.5 * SIDE, "the chamfer")
    }

    @Test
    fun aFaceMovedFarFromTheFilesEdgeIsMoved() {
        val front = box.faces.single { face ->
            face.surface.let {
                it is Plane &&
                    (it.normal(Vec2(0.0, 0.0)) * (if (face.forward) 1.0 else -1.0)).y < -0.5
            }
        }
        val moved = assertIs<Outcome.Done<Body>>(Shells.moveFace(box, front.name, 0.5), "the move").value.properties.volume
        // The faces the move rebuilds lay their edges where they meet: the stray edge on the top comes out straight.
        val volumes = listOf(box.properties.volume, SIDE * SIDE * SIDE).map { it + 0.5 * SIDE * SIDE }
        assertTrue(volumes.any { abs(moved - it) <= it * 1e-9 }, "the move: $moved, one of $volumes")
    }
}
