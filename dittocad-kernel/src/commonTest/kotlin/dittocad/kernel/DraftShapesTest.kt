package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.DraftShapes
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

private const val IN_PIECES = "this draft leaves the part in pieces or closes a hollow in, which is not built yet"
private const val AT_A_WALL = "this draft ends the face at a wall the part does not have, which is not built yet"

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

    @Test
    fun aFaceWithRealEdgesAllRoundEndingAtAWallThePartDoesNotHaveIsRefused() {
        val edge = Blends.edgesBetween(box, FaceName("box.side0"), FaceName("box.top"))
        val walled = Blends.chamferAll(box, edge, 2.0, "wall", Tolerance.DEFAULT).orThrow()
        assertEquals(AT_A_WALL, refusal { shapes.checked(walled) })
    }
}
