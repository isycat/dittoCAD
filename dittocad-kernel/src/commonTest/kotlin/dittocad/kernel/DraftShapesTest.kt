package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.DraftShapes
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

private const val IN_PIECES = "this draft leaves the part in pieces or closes a hollow in, which is not built yet"
private const val AT_A_WALL = "this draft ends the face at a wall the part does not have, which is not built yet"
private const val PART_LEFT = "this draft leaves part of the face as it was, which is not built yet"

/** A body made as a draft is handed on only where its shape is one a draft may give: a wrong shape is refused. */
class DraftShapesTest {
    private val box = box(40.0, 30.0, 20.0)
    private val side = setOf(FaceName("box.side0"))
    private val shapes = DraftShapes(box, side, PI / 60, Frame.WORLD, Tolerance.DEFAULT)

    private fun refusal(made: () -> Any): String = (outcomeOf(made) as Outcome.Failed).failure.message

    @Test
    fun aDraftedSideOfABoxIsHandedOn() {
        val drafted = Shells.draft(box, side, PI / 60, Frame.WORLD).orThrow()
        assertSame(drafted, shapes.checked(drafted))
    }

    @Test
    fun aBodyInMorePiecesThanItWasIsRefused() {
        val two = Booleans.union(box, box.transformed(Transform.translation(Vec3(100.0, 0.0, 0.0)))).orThrow()
        assertEquals(IN_PIECES, refusal { shapes.checked(two) })
    }

    /** Two posts under a thin bridge, the top drafted down through the bridge: both posts are left, cut at the drafted plane. */
    @Test
    fun aDraftThatCutsThePartApartLeavesThePieces() {
        val bridge = Booleans.subtract(box(20.0, 10.0, 10.0, name = "bar"), box(4.0, 12.0, 9.0, Vec3(8.0, -1.0, -1.0), "gap")).orThrow()
        val pull = Frame.fromZ(Vec3.ZERO, Vec3.X)
        val made = listOf(PI / 9, -PI / 9).mapNotNull { Shells.draft(bridge, setOf(FaceName("bar.top")), it, pull).orNull() }
            .single { MassProperties.of(it).volume < MassProperties.of(bridge).volume }
        assertEquals(2, made.shells.size)
        val fall = tan(PI / 9)
        val left = 10.0 * ((10.0 * 8.0 - fall * 32.0) + (10.0 * 8.0 - fall * (200.0 - 72.0)))
        assertEquals(left, MassProperties.of(made).volume, 1e-6)
    }

    @Test
    fun aFaceWithRealEdgesAllRoundEndingAtAWallThePartDoesNotHaveIsRefused() {
        val edge = Blends.edgesBetween(box, FaceName("box.side0"), FaceName("box.top"))
        val walled = Blends.chamferAll(box, edge, 2.0, "wall", Tolerance.DEFAULT).orThrow()
        assertEquals(AT_A_WALL, refusal { shapes.checked(walled) })
    }

    @Test
    fun aDraftThatLeavesPartOfTheFaceStandingIsRefused() {
        assertEquals(PART_LEFT, refusal { shapes.checked(box) })
    }

    /** A fillet's own face, smooth into both its neighbours and drafted leaning along it: the slab it is cut with runs short there. */
    @Test
    fun aDraftThatLeavesASideOfTheSlabItIsCutWithIsRefused() {
        val block = box(10.0, 3.0, 10.0)
        val rounded = Blends.fillet(block, Blends.edgesBetween(block, FaceName("box.side1"), FaceName("box.top")), 1.0, "round").orThrow()
        val round = rounded.faces.single { it.surface is Cylinder }
        val lean = PI / 36
        val neutral = Frame.fromZ(round.interiorPoints().first(), Vec3(0.0, sin(lean), cos(lean)))
        val said = (Shells.draft(rounded, setOf(round.name), PI / 60, neutral) as Outcome.Failed).failure.message
        assertEquals("drafting a fillet's own face is not built yet", said)
    }

    /** A bar's top in two pieces, the second a B-spline a file left [OFF] radians from smooth: drafted, it ends at a step there. */
    @Test
    fun aFaceSmoothAsNearlyAsAFileWritesItEndsAtAStep() {
        val outline = listOf(Vec2(0.0, 0.0), Vec2(10.0, 0.0), Vec2(10.0, 5.0 - 4.0 * OFF), Vec2(6.0, 5.0), Vec2(0.0, 5.0))
        val flat = Solids.extrude(Profile.polygon(outline), Frame.WORLD, 3.0, "bar").orThrow()
        val bar = Body(
            flat.faces.map { face ->
                if (face.edges.any { it.midpoint.x < 6.0 } || face.edges.none { it.midpoint.x < 9.0 }) return@map face
                val net = listOf(outline[2], outline[3]).map { listOf(Vec3(it.x, it.y, 0.0), Vec3(it.x, it.y, 3.0)) }
                val spline = BSplineSurface(1, 1, listOf(0.0, 0.0, 1.0, 1.0), listOf(0.0, 0.0, 1.0, 1.0), net)
                val at = face.edges.first().midpoint
                Face(spline, (spline.normal(spline.parameters(at)) dot face.normalAt(at)) > 0.0, face.loops, face.name)
            },
        )
        val end = bar.faces.single { it.surface is BSplineSurface }
        val made = Shells.draft(bar, setOf(end.name), PI / 60, Frame.fromZ(Vec3(10.0, 0.0, 0.0), -Vec3.X)).orThrow()
        val taken = MassProperties.of(bar).volume - MassProperties.of(made).volume
        // The step stands square to the drafted face, so the old face, 4 long, lies opposite the right angle.
        val wedge = 4.0 * sin(PI / 60) * 4.0 * cos(PI / 60) / 2.0
        assertEquals(3.0 * wedge, taken, 1e-3, "the wedge between the drafted face and the old")
    }

    private companion object {
        const val OFF = 1e-5
    }
}
