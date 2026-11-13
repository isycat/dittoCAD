package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.BooleanKind
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** How far a file's seam between a wall and its round lies off them: as a NIST test part's do. */
private const val SEAM_OFF = 1e-6

/** How far a NIST test part's worst round lies off its wall. */
private const val WORST_SEAM = 0.027

/** How far an edge far from the cut strays. */
private const val ASTRAY = 0.03

/** Where the cut's floor crosses the block. */
private const val FLOOR = 28.0

/**
 * A wall drafted a few degrees and the round beside it meet along a straight seam, which a file writes a micron off
 * both, and a cut whose floor crosses the seam found the crossing as far off the floor's line along the wall and,
 * the two meeting at a tangent, ten times as far off its ellipse across the round. The cut stopped short of the seam
 * on both, and failed (report 405). A crossing of a file's loose edge holds the ends of the cut as loosely as the
 * edge lies, and no looser: the result's check holds them to how far they were found.
 */
class LooseSeamCutTest {
    /** A block 40 by 30 by 70 standing from z = -30, its upright edge at the back right rounded to 10, tilted [tilt] degrees. */
    private fun rounded(tilt: Double): Body {
        val box = Solids.box(Vec3(40.0, 30.0, 70.0), "b", Frame(Vec3(0.0, 0.0, -30.0), Vec3.X, Vec3.Y)).orThrow()
        val upright = box.edges.single { e -> abs((e.curve as Line).direction.z) > 0.9 && e.midpoint.x > 39.0 && e.midpoint.y > 29.0 }
        return assertIs<Outcome.Done<Body>>(Blends.fillet(box, listOf(upright), 10.0, "r")).value
            .transformed(Transform.rotation(Vec3.Z, PI / 18))
            .transformed(Transform.rotation(Vec3.X, tilt * PI / 180))
    }

    /**
     * [body] with each seam between a flat wall and the round moved [SEAM_OFF] off both, outward, and a lump of it far
     * off with an edge [ASTRAY] off: further than a file is loose, as the same part's worst edge, so it is worked on at
     * the model's resolution.
     */
    private fun loose(body: Body, seamOff: Double = SEAM_OFF): Body {
        val seams = body.edges.filter { edge ->
            edge.curve is Line &&
                body.faces.filter { edge in it.edges }.map { it.surface }.let { s -> s.any { it is Plane } && s.any { it is Cylinder } }
        }
        val lump = Solids.box(Vec3(5.0, 5.0, 5.0), "lump", Frame(Vec3(500.0, 0.0, -30.0), Vec3.X, Vec3.Y)).orThrow()
        val lowest = lump.edges.minBy { it.midpoint.z + it.midpoint.y }
        val centre = body.bounds.center
        val moved = (seams.map { it to seamOff } + (lowest to ASTRAY)).associate { (edge, by) ->
            val line = edge.curve as Line
            val out = (edge.midpoint - centre).let { it - line.direction * (it dot line.direction) }.normalized()
            edge to Edge(Line(line.origin + out * by, line.direction), edge.start, edge.end, edge.startVertex, edge.endVertex)
        }
        return Body(
            (body.faces + lump.faces).map { face ->
                Face(
                    face.surface,
                    face.forward,
                    face.loops.map { loop ->
                        Loop(
                            loop.coedges.map { use ->
                                moved[use.edge]?.let { Coedge(it, use.forward) }
                                    ?: use
                            },
                        )
                    },
                    face.name,
                )
            },
        )
    }

    private fun floor() = Solids.box(Vec3(200.0, 200.0, 100.0), "floor", Frame(Vec3(-100.0, -100.0, FLOOR), Vec3.X, Vec3.Y)).orThrow()

    @Test
    fun aCutAcrossALooseSeamIsMade() = cutsAcross(SEAM_OFF, 1e-3)

    /**
     * A seam written as far off as the same part's worst round, beyond what a file may be loose by: its crossing is held
     * as loosely as it lies, and the floor's curve across the round, meeting the wall's at a tangent, passes it more
     * than twice as far off. The cut removes as much as from the exact block, but for the seam's own sliver.
     */
    @Test
    fun aCutAcrossASeamFurtherOffThanAFileIsLooseIsMade() = cutsAcross(WORST_SEAM, WORST_SEAM * 70.0)

    private fun cutsAcross(seamOff: Double, within: Double) {
        for (tilt in listOf(0.0, 3.0)) {
            val exact = rounded(tilt)
            val file = loose(exact, seamOff)
            val wanted = assertIs<Outcome.Done<Body>>(
                Booleans.apply(BooleanKind.SUBTRACTION, exact, floor()),
                "tilted $tilt, exact",
            ).value
            val made = Booleans.apply(BooleanKind.SUBTRACTION, file, floor())
            val cut = assertIs<Outcome.Done<Body>>(made, "tilted $tilt: $made").value
            // The stray edge is carried over and measured as it lies: the cut removes as much as from the exact block.
            val removed = file.properties.volume - cut.properties.volume
            val expected = exact.properties.volume - wanted.properties.volume
            assertTrue(abs(removed - expected) <= within, "seam $seamOff off, tilted $tilt: removed $removed, $expected")
        }
    }
}
