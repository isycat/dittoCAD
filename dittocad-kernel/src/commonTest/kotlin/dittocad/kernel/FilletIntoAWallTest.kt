package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.SectionCut
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val RADIUS = 0.6
private const val HALF = 2.0
private const val WALL = -12.5
private const val FOOT = -22.0
private const val TIP = -12.0
private const val FILE_RESOLUTION = 4e-4

/**
 * A round along the sloping top edge of a gusset, a wedge under a wall and beside an upright, where the edge runs into
 * the wall's underside at a slant (Wabeco Pièce tournante's Fillet 3 resized): the round ends on the wall, its cylinder
 * cut by the wall's plane, and nothing of it reaches into the wall.
 */
class FilletIntoAWallTest {
    // The wall's underside at z = -12.5, the upright's face at x = 0, and between them the gusset 4 wide in y, its top
    // sloping from (-12, -12.5) at the wall down to (0, -22) at the upright.
    private val step = Booleans.union(
        Booleans.union(
            box(40.0, 40.0, 4.5, Vec3(-30.0, -20.0, WALL), "wall"),
            box(5.0, 40.0, 30.0, Vec3(0.0, -20.0, -30.0), "upright"),
        ).orThrow(),
        Solids.extrude(
            Profile.polygon(listOf(Vec2(TIP, WALL + 1.0), Vec2(TIP, WALL), Vec2(0.0, FOOT), Vec2(1.0, FOOT), Vec2(1.0, WALL + 1.0))),
            Frame(Vec3(0.0, HALF, 0.0), Vec3.X, Vec3.Z),
            2 * HALF,
            "gusset",
        ).orThrow(),
    ).orThrow()

    private fun slopeOf(step: dittocad.kernel.topology.Body) = step.edges.filter { edge ->
        val line = edge.curve as? Line
        line != null && abs(line.direction.y) < 1e-9 && abs(abs(edge.midpoint.y) - HALF) < 1e-9 &&
            abs(edge.midpoint.x - TIP / 2) < 1e-9 && edge.midpoint.z < WALL - 1.0
    }

    private val slope = slopeOf(step)

    @Test
    fun aRoundRunningIntoAWallAtASlantEndsOnIt() {
        assertEquals(2, slope.size, "the gusset's two sloping edges")
        val filleted = Blends.fillet(step, slope, RADIUS, "round").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(filleted), "a sound solid")
        val rounds = filleted.faces.filter { it.surface is Cylinder }
        assertEquals(2, rounds.size, "one round on each sloping edge")
        assertTrue(rounds.all { it.bounds.max.z <= WALL + 1e-9 }, "no round reaches into the wall: ${rounds.map { it.bounds }}")
        assertEquals(step.faces.size + 2, filleted.faces.size, "the rounds and no other face")
        // Each round takes the corner between the arc and the edge, a prism along the edge cut by the wall and the upright:
        // its section's area times the length along the edge, between those planes, of the line through its centroid.
        val d = Vec3(-TIP, 0.0, FOOT - WALL).normalized()
        val area = RADIUS * RADIUS * (1 - PI / 4)
        val c = RADIUS * (10 - 3 * PI) / (12 - 3 * PI)
        val inTop = Vec3(WALL - FOOT, 0.0, -TIP).normalized()
        val through = Vec3(TIP, 0.0, WALL) + inTop * c
        // Along through + t d: the wall at z = -12.5, the upright at x = 0.
        val length = (0.0 - through.x) / d.x - (WALL - through.z) / d.z
        assertNear(step.properties.volume - 2 * area * length, filleted.properties.volume, relative = 1e-7, what = "volume:")
    }

    /**
     * The gusset as the file has it: its sides drafted, leaning in a little along x and z, so the edge's two faces meet at
     * a little more than a right angle and the side meets the wall along a line not square to the edge.
     */
    @Test
    fun aRoundOnADraftedGussetEndsOnTheWall() {
        val lean = Vec3(0.0217, 0.9994, 0.027).normalized()
        val side = { sign: Double ->
            val n = Vec3(lean.x, sign * lean.y, lean.z)
            val at = Vec3(TIP, -sign * HALF, WALL)
            val frame = Frame.fromZ(at, n, Vec3.X)
            Solids.box(Vec3(100.0, 100.0, 20.0), "side", Frame(at - frame.x * 50.0 - frame.y * 50.0, frame.x, frame.y)).orThrow()
        }
        val wide = Solids.extrude(
            Profile.polygon(listOf(Vec2(TIP, WALL + 1.0), Vec2(TIP, WALL), Vec2(0.0, FOOT), Vec2(1.0, FOOT), Vec2(1.0, WALL + 1.0))),
            Frame(Vec3(0.0, 2 * HALF, 0.0), Vec3.X, Vec3.Z),
            4 * HALF,
            "gusset",
        ).orThrow()
        val gusset = Booleans.intersect(Booleans.intersect(wide, side(1.0)).orThrow(), side(-1.0)).orThrow()
        val drafted = Booleans.union(
            Booleans.union(
                box(40.0, 40.0, 4.5, Vec3(-30.0, -20.0, WALL), "wall"),
                box(5.0, 40.0, 30.0, Vec3(0.0, -20.0, -30.0), "upright"),
            ).orThrow(),
            gusset,
        ).orThrow()
        val edges = drafted.edges.filter { edge ->
            edge.curve is Line && edge.midpoint.z < WALL - 1.0 && edge.midpoint.x < -1.0 && abs(edge.midpoint.y) > 1.0 &&
                edge.startVertex.position.z.let { abs(it - WALL) < 1e-6 || abs(it - FOOT) < 1e-6 } &&
                edge.endVertex.position.z.let { abs(it - WALL) < 1e-6 || abs(it - FOOT) < 1e-6 }
        }
        assertEquals(2, edges.size, "the gusset's two sloping edges")
        val filleted = Blends.fillet(drafted, edges, RADIUS, "round").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(filleted), "a sound solid")
        val rounds = filleted.faces.filter { it.surface is Cylinder }
        assertTrue(rounds.all { it.bounds.max.z <= WALL + 1e-6 }, "no round reaches into the wall: ${rounds.map { it.bounds }}")
        assertEquals(drafted.faces.size + 2, filleted.faces.size, "the rounds and no other face")
        val taken = drafted.properties.volume - filleted.properties.volume
        assertTrue(taken > 0.0 && taken < 2 * RADIUS * RADIUS * (1 - PI / 4) * 16.0, "the rounds take a little: $taken")
        val cut = checkNotNull(SectionCut.of(drafted, edges, Section.Round(RADIUS), "round", Tolerance.DEFAULT)).result()
        assertEquals(emptyList(), BodyCheck.findings(cut), "a sound solid, cut")
        val made = cut.faces.filter { it.name.value.startsWith("round") }
        assertTrue(
            made.all {
                it.bounds.max.z <= WALL + 1e-6
            },
            "nothing cut reaches into the wall: ${made.map { it.name.value to it.bounds }}",
        )
        assertNear(filleted.properties.volume, cut.properties.volume, relative = 1e-7, what = "cut volume:")
    }

    /**
     * The same round cut away from the solid as one cutter along each edge, as a fillet is made where its sweep cannot be
     * (the gusset's foot meeting the upright along an edge shorter than the round, in the file): the cutter's end at the
     * wall stays out of the wall. It ran on past the wall's face to the wall's far side and cut a channel through it.
     */
    @Test
    fun aRoundCutAwayEndsOnTheWall() {
        val cut = checkNotNull(SectionCut.of(step, slope, Section.Round(RADIUS), "round", Tolerance.DEFAULT))
        val filleted = cut.result()
        assertEquals(emptyList(), BodyCheck.findings(filleted), "a sound solid")
        val made = filleted.faces.filter { it.name.value.startsWith("round") }
        assertTrue(
            made.all {
                it.bounds.max.z <= WALL + 1e-6
            },
            "nothing of the round reaches into the wall: ${made.map { it.name.value to it.bounds }}",
        )
        val d = Vec3(-TIP, 0.0, FOOT - WALL).normalized()
        val area = RADIUS * RADIUS * (1 - PI / 4)
        val c = RADIUS * (10 - 3 * PI) / (12 - 3 * PI)
        val inTop = Vec3(WALL - FOOT, 0.0, -TIP).normalized()
        val through = Vec3(TIP, 0.0, WALL) + inTop * c
        val length = (0.0 - through.x) / d.x - (WALL - through.z) / d.z
        assertNear(step.properties.volume - 2 * area * length, filleted.properties.volume, relative = 1e-7, what = "volume:")
    }

    /**
     * The same cut held to a file's resolution, as a round of a file's solid is put back (0.4 µm for the Wabeco part):
     * where the blend's contact leaves its face at the wall, it leaves within that resolution of the face's edge, and
     * the wall beyond it is still found. Found only within a millionth of a millimetre, the wall was missed and the cut
     * ran on through it.
     */
    @Test
    fun aRoundCutAwayAtAFilesResolutionEndsOnTheWall() {
        val loose = Tolerance(FILE_RESOLUTION)
        val filleted = checkNotNull(SectionCut.of(step, slope, Section.Round(RADIUS), "round", loose)).result()
        val made = filleted.faces.filter { it.name.value.startsWith("round") }
        assertTrue(
            made.all {
                it.bounds.max.z <= WALL + FILE_RESOLUTION
            },
            "nothing of the round reaches into the wall: ${made.map { it.name.value to it.bounds }}",
        )
        val exact = checkNotNull(SectionCut.of(step, slope, Section.Round(RADIUS), "round", Tolerance.DEFAULT)).result()
        assertNear(exact.properties.volume, filleted.properties.volume, relative = 1e-7, what = "volume:")
    }

    /**
     * The gusset's foot ending in its own flat end at the upright's face, over the upright's rounded bottom edge: the
     * round's contact leaves its face at the foot past the end of the gusset's own face there, and the cut, run on as one
     * piece past the edge's end, ran on into the upright and left a notch in it, walled by the cutter's sides. It ends on
     * the gusset's flat end, as the sweep's round would, and takes nothing of the upright.
     */
    @Test
    fun aRoundCutAwayPastAnEdgesEndEndsOnTheFaceThere() {
        val upright = box(5.0, 40.0, 14.5, Vec3(0.0, -20.0, FOOT - 0.5), "upright")
        val bottom = upright.edges.single { edge ->
            edge.curve is Line && abs(edge.midpoint.x) < 1e-9 && abs(edge.midpoint.z - (FOOT - 0.5)) < 1e-9
        }
        val gussetFoot = FOOT - 0.2
        val step = Booleans.union(
            Booleans.union(
                box(40.0, 40.0, 4.5, Vec3(-30.0, -20.0, WALL), "wall"),
                Blends.fillet(upright, listOf(bottom), 0.5, "rim").orThrow(),
            ).orThrow(),
            Solids.extrude(
                Profile.polygon(listOf(Vec2(TIP, WALL + 1.0), Vec2(TIP, WALL), Vec2(0.0, gussetFoot), Vec2(0.0, WALL + 1.0))),
                Frame(Vec3(0.0, HALF, 0.0), Vec3.X, Vec3.Z),
                2 * HALF,
                "gusset",
            ).orThrow(),
        ).orThrow()
        val edges = step.edges.filter { edge ->
            edge.curve is Line && abs((edge.curve as Line).direction.y) < 1e-9 && abs(abs(edge.midpoint.y) - HALF) < 1e-9 &&
                edge.midpoint.z < WALL - 1.0 && edge.midpoint.x < -1.0
        }
        assertEquals(2, edges.size, "the gusset's two sloping edges")
        val cut = checkNotNull(SectionCut.of(step, edges, Section.Round(RADIUS), "round", Tolerance(FILE_RESOLUTION))).result()
        assertEquals(emptyList(), BodyCheck.findings(cut), "a sound solid")
        val walls = cut.faces.filter { it.name.value.startsWith("round") && it.surface !is Cylinder }
        assertTrue(walls.isEmpty(), "no wall of the cutter is left in the solid: ${walls.map { it.name.value to it.bounds }}")
        // Each round takes its section's area times the length, between the wall and the gusset's end, of the line
        // through its centroid.
        val d = Vec3(-TIP, 0.0, gussetFoot - WALL).normalized()
        val c = RADIUS * (10 - 3 * PI) / (12 - 3 * PI)
        val through = Vec3(TIP, 0.0, WALL) + Vec3(WALL - gussetFoot, 0.0, -TIP).normalized() * c
        val length = (0.0 - through.x) / d.x - (WALL - through.z) / d.z
        assertNear(
            step.properties.volume - 2 * RADIUS * RADIUS * (1 - PI / 4) * length,
            cut.properties.volume,
            relative = 1e-6,
            what = "volume:",
        )
    }

    /**
     * The gusset's foot standing on the upright's rounded bottom edge, as the Wabeco gusset's foot stands on the rounded
     * rim of the disk under it: the round's corner at the foot has the upright's round for its third face, and the
     * round's contact on the gusset's side passes the short edge between the side and that round and meets the upright's
     * flat face beyond it. The round's end is cut by the upright's round and then by its flat face, the short edge goes
     * under the round, and nothing of the upright is taken.
     */
    @Test
    fun aRoundEndingOnAnUprightsRoundedEdgeRunsOnOntoItsFace() {
        val rim = FOOT + 0.1
        val upright = box(5.0, 40.0, WALL + 4.5 - (rim - 0.5), Vec3(0.0, -20.0, rim - 0.5), "upright")
        val bottom = upright.edges.single { edge ->
            edge.curve is Line && abs(edge.midpoint.x) < 1e-9 && abs(edge.midpoint.z - (rim - 0.5)) < 1e-9
        }
        val fall = (FOOT - WALL) / -TIP
        val step = Booleans.union(
            Booleans.union(
                box(40.0, 40.0, 4.5, Vec3(-30.0, -20.0, WALL), "wall"),
                Blends.fillet(upright, listOf(bottom), 0.5, "rim").orThrow(),
            ).orThrow(),
            Solids.extrude(
                Profile.polygon(listOf(Vec2(TIP, WALL + 1.0), Vec2(TIP, WALL), Vec2(1.0, FOOT + fall), Vec2(1.0, WALL + 1.0))),
                Frame(Vec3(0.0, HALF, 0.0), Vec3.X, Vec3.Z),
                2 * HALF,
                "gusset",
            ).orThrow(),
        ).orThrow()
        val edges = step.edges.filter { edge ->
            edge.curve is Line && abs((edge.curve as Line).direction.y) < 1e-9 && abs(abs(edge.midpoint.y) - HALF) < 1e-9 &&
                edge.midpoint.z < WALL - 1.0 && edge.midpoint.x < -1.0
        }
        assertEquals(2, edges.size, "the gusset's two sloping edges")
        // The smaller round's contact crosses the upright's round before its flat face; the larger one's passes it by.
        listOf(RADIUS, 2.5 * RADIUS).forEach { radius ->
            val filleted = Blends.fillet(step, edges, radius, "round").orThrow()
            assertEquals(emptyList(), BodyCheck.findings(filleted), "a sound solid")
            val made = filleted.faces.filter { it.name.value.startsWith("round") }
            assertTrue(
                made.all {
                    it.bounds.max.x <= 0.05
                },
                "nothing of the rounds reaches into the upright: ${made.map { it.name.value to it.bounds }}",
            )
            // Each round takes about its section's area along the edge from the wall to the upright's face.
            val d = Vec3(-TIP, 0.0, FOOT - WALL).normalized()
            val area = radius * radius * (1 - PI / 4)
            val c = radius * (10 - 3 * PI) / (12 - 3 * PI)
            val through = Vec3(TIP, 0.0, WALL) + Vec3(WALL - FOOT, 0.0, -TIP).normalized() * c
            val length = (0.0 - through.x) / d.x - (WALL - through.z) / d.z
            val taken = step.properties.volume - filleted.properties.volume
            assertTrue(
                taken in 2 * area * length * 0.99..2 * area * length * 1.01,
                "the rounds of $radius take $taken, about ${2 * area * length}",
            )
        }
    }
}
