package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * Deleting a fillet deletes the fillet: the faces round it go on as their own surfaces, and no face is made that the
 * solid did not have. Where they close no solid that way, the delete is refused.
 */
class DeleteInventsNoFaceTest {
    private val names = { body: Body -> body.faces.mapTo(HashSet()) { it.name } }

    /** Every face of [made] holds a face of [was]. */
    private fun assertNoneInvented(was: Body, made: Body) {
        val invented = made.faces.filter { face -> face.origins.none { it in names(was) } }.map { it.name.value }
        assertEquals(emptyList(), invented, "faces the solid did not have")
    }

    @Test
    fun aStraightPieceOfAFilletTakesItsChainOffWithIt() {
        val block = box(40.0, 30.0, 10.0, name = "block")
        val uprights = block.edges.filter { edge -> abs(edge.curve.derivative(edge.start).normalized().z) > 0.5 }
        val cornered = Blends.fillet(block, uprights, 6.0, "corner").orThrow()
        val rimmed = Blends.fillet(cornered, cornered.faces.single { it.name == FaceName("block.top") }.edges, 1.0, "rim").orThrow()
        val piece = rimmed.faces.filter { it.name.value.startsWith("rim") && it.surface is Cylinder }.maxBy { it.bounds.size.x }
        val sharp = Heals.deleteFaces(rimmed, setOf(piece.name)).orThrow()
        assertNoneInvented(rimmed, sharp)
        assertEquals(names(cornered), names(sharp), "the whole rim goes, every other face stays")
        assertNear(cornered.properties.volume, checkedProperties(sharp).volume, 1e-9, "the rim's edges sharp again")
    }

    /**
     * A floor that rounds up at 8 into a fillet of 1 that rounds over into a ledge, the two taking the whole wall between
     * them: the floor and the small fillet, each going on as its own surface, never meet, and no wall is made between them.
     */
    @Test
    fun aFilletWhoseNeighboursNeverMeetIsRefused() {
        val outline = listOf(
            Segment.LineTo(Vec2(40.0, -5.0)),
            Segment.LineTo(Vec2(40.0, 9.0)),
            Segment.LineTo(Vec2(29.0, 9.0)),
            Segment.ArcTo(Vec2(28.0, 8.0), Vec2(29.0, 8.0), counterclockwise = true),
            Segment.ArcTo(Vec2(20.0, 0.0), Vec2(20.0, 8.0), counterclockwise = false),
            Segment.LineTo(Vec2(0.0, 0.0)),
            Segment.LineTo(Vec2(0.0, -5.0)),
        )
        val tray = Solids.extrude(Profile(ProfileLoop.Path(Vec2(0.0, -5.0), outline)), Frame.WORLD, 10.0, "tray").orThrow()
        checkedProperties(tray)
        val round = tray.faces.single { (it.surface as? Cylinder)?.radius == 8.0 }
        val made = Heals.deleteFaces(tray, setOf(round.name))
        assertIs<Outcome.Failed>(made, "refused: ${(made as? Outcome.Done)?.value?.faces?.map { it.name.value }}")
    }
}
