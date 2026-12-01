package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A plate whose narrow tab widens through a concave round into the wide part, the tab's side running smoothly into the
 * round, every edge of its top rounded, as a file writes it: the tab's side and the round lie a little apart along the
 * line they touch on, further than the model's resolution (the RC buggy's chassis, its tab side and the round of its
 * kick-up's cut-out 0.22 µm apart). The rounds over the top come off: the corner where the top met the tab's side and
 * the round is found where the top crosses the file's own edge between those two, not refused because the side and the
 * round, met anew, do not quite touch.
 */
class LooseTangentSideUnderRoundsTest {
    /** The plate's outline: the tab [TAB] wide up to [STEP], then the wide part, the inner corner rounded [CUT] concave. */
    private fun outline(): Profile = Profile(
        ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(LONG, 0.0)),
                Segment.LineTo(Vec2(LONG, WIDE)),
                Segment.LineTo(Vec2(STEP, WIDE)),
                Segment.LineTo(Vec2(STEP, TAB + CUT)),
                Segment.ArcTo(Vec2(STEP - CUT, TAB), Vec2(STEP - CUT, TAB + CUT), counterclockwise = false),
                Segment.LineTo(Vec2(0.0, TAB)),
                Segment.LineTo(Vec2(0.0, 0.0)),
            ),
        ),
    )

    /**
     * The plate [THICK] thick, its top's edges rounded [ROUND] if [rounded], then loosened as a file leaves it: the
     * cut-out's round moved [GAP] off the tab's side along it, and the far end face [FAR] out, as the rest of the file's
     * solid holds an edge looser than any the kernel takes for its resolution.
     */
    private fun plate(rounded: Boolean): Body {
        val sharp = Solids.extrude(outline(), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), THICK, "plate").orThrow()
        val top = sharp.faces.single { face -> (face.surface as? Plane)?.let { abs(it.frame.origin.z - THICK) < 1e-9 } == true }.name
        // The edges along the tab's side, the cut-out's round and the wide part's step: one smooth run.
        val run = sharp.faceNamed(top)!!.edges.filter { edge ->
            val middle = edge.midpoint
            val onArc = abs(Vec2(middle.x - (STEP - CUT), middle.y - (TAB + CUT)).length - CUT) < 1e-9
            onArc || abs(middle.y - TAB) < 1e-9 || (abs(middle.x - STEP) < 1e-9 && middle.y > TAB)
        }
        val body = if (rounded) Blends.fillet(sharp, run, ROUND, "rim").orThrow() else sharp
        return Body(
            body.faces.map { face ->
                val surface = face.surface
                when {
                    surface is Cylinder && abs(surface.radius - CUT) < 1e-9 -> face.carried(Vec3.Y * GAP)
                    surface is Plane && abs(surface.frame.origin.x - LONG) < 1e-9 && abs(abs(surface.frame.z.x) - 1.0) < 1e-9 ->
                        face.carried(Vec3.X * FAR)
                    else -> face
                }
            },
        )
    }

    private fun Face.carried(by: Vec3): Face = Face(surface.transformed(Transform.translation(by)), forward, loops, name, origins)

    private fun topOf(body: Body): FaceName =
        body.faces.single { face -> (face.surface as? Plane)?.let { abs(it.frame.origin.z - THICK) < 1e-9 } == true }.name

    @Test
    fun theRoundsOverTheTopComeOffWhereTheTabsSideRunsLooselyIntoTheCutOut() {
        val rounded = plate(rounded = true)
        val sharp = Rounds.sharpAround(rounded, setOf(topOf(rounded))).orThrow().body
        assertTrue(sharp.faces.none { it.name.value.startsWith("rim") }, "every round over the top is off")
        // Its file's looseness is all it has to show: no finding the rounded plate did not have.
        assertEquals(emptyList(), BodyCheck.findingsSince(sharp, listOf(rounded), Tolerance.DEFAULT.over(rounded)).map { it.toString() })
        assertNear(MassProperties.of(plate(rounded = false)).volume, MassProperties.of(sharp).volume, 1e-9, "the plate sharp again:")
    }

    private companion object {
        const val LONG = 40.0
        const val WIDE = 30.0
        const val STEP = 20.0
        const val TAB = 21.0
        const val CUT = 3.0
        const val THICK = 5.0
        const val ROUND = 0.3

        /** How far apart the tab's side and the cut-out's round lie along the line they touch on: past the resolution. */
        const val GAP = 2.24e-7

        /** How far the far end face lies off its edges: past the loosest the kernel takes for a solid's resolution. */
        const val FAR = 2e-3
    }
}
