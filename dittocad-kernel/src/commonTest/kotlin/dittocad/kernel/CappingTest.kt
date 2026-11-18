package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Capping
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.Strip
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A fillet taken off alone, what it runs on into left as it is (report 425): the faces it rounded meet in the sharp
 * edge again, and where a fillet beside it stays, that one ends flat.
 */
class CappingTest {
    private val names = { body: Body -> body.faces.mapTo(HashSet()) { it.name } }

    /** A block 40 by 30 by 10, its uprights rounded at 6 and the rim of its top at 1: four straight fillets and four turns. */
    private fun rimmed(): Body {
        val block = box(40.0, 30.0, 10.0, name = "block")
        val uprights = block.edges.filter { edge -> abs(edge.curve.derivative(edge.start).normalized().z) > 0.5 }
        val rounded = Blends.fillet(block, uprights, 6.0, "corner").orThrow()
        return Blends.fillet(rounded, rounded.faces.single { it.name == FaceName("block.top") }.edges, 1.0, "rim").orThrow()
    }

    @Test
    fun aStraightPieceOfAFilletComesOffAloneAndTheTurnsBesideItEndFlat() {
        val rimmed = rimmed()
        val piece = rimmed.faces.filter { it.name.value.startsWith("rim") && it.surface is Cylinder }.maxBy { it.bounds.size.x }
        val strip = assertNotNull(Strip.of(piece, Tolerance.DEFAULT), "a straight piece of a fillet is a strip")
        val sharp = assertNotNull(Capping(rimmed, strip, Tolerance.DEFAULT).result())
        val ends = (names(sharp) - names(rimmed)).map { name -> sharp.faces.single { it.name == name } }
        assertEquals(names(rimmed) - piece.name, names(sharp) - ends.map { it.name }.toSet(), "the piece alone is gone")
        assertEquals(listOf("${piece.name}.end1", "${piece.name}.end2"), ends.map { it.name.value }.sorted())
        assertTrue(ends.all { it.surface is Plane && it.edges.size == 3 }, "each end is flat, between the turn's arc and the sharp edge")
        assertEquals(4, sharp.faces.count { it.surface is Torus }, "the turns stay")
        // The corner a fillet of 1 took off a square edge, along the 28 between the rounded uprights.
        assertNear(rimmed.properties.volume + (1.0 - PI / 4) * 28.0, checkedProperties(sharp).volume, 1e-9, "the edge sharp again")
    }

    /**
     * A floor that rounds up at 8 into a wall, and the wall at 1 over into a ledge, the two fillets taking the whole
     * wall between them. The floor's fillet meets no face the floor could meet in an edge: the wall comes back, flat.
     */
    @Test
    fun aFilletWhoseWallASecondFilletTookLeavesTheWallFlat() {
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
        val sharp = Heals.deleteFaces(tray, setOf(round.name)).orThrow()
        val wall = sharp.faces.single { it.name !in names(tray) }
        assertEquals("${round.name}.side1", wall.name.value)
        assertNear(1.0, abs((wall.surface as Plane).frame.z.x), 1e-12, "the wall stands upright, where the fillets met:")
        assertEquals(names(tray) - round.name, names(sharp) - wall.name, "nothing else goes or comes")
        // The corner a fillet of 8 fills between the floor and the wall, along the tray's 10.
        assertNear(tray.properties.volume - 64.0 * (1.0 - PI / 4) * 10.0, checkedProperties(sharp).volume, 1e-9, "the corner cut sharp")
    }

    @Test
    fun aFaceThatIsNoStripIsNone() {
        val rimmed = rimmed()
        assertNull(Strip.of(rimmed.faces.single { it.name == FaceName("block.top") }, Tolerance.DEFAULT), "eight edges")
        assertNull(Strip.of(box(10.0, 10.0, 10.0).faces.first(), Tolerance.DEFAULT), "four straight edges, none on a plane of its own")
    }
}
