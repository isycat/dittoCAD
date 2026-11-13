package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.Wedges
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Fillets that grooves and holes cut into, as a file's tray has where channels run through its rounded walls: edited as
 * the fillets they are, the cuts through them kept.
 */
class CutFilletTest {
    /**
     * A 60 by 40 by 10 block with a pocket 5 deep whose front wall stands at [wall], its inside edges rounded at
     * [radius], and a groove of [groove] across the front wall, its axis at [deep], down into the fillet at the wall's foot.
     */
    private fun tray(radius: Double = 2.0, wall: Double = 10.0, groove: Double = 4.0, deep: Double = 10.0): Body {
        val pocket = box(40.0, 30.0 - wall, 10.0, Vec3(10.0, wall, 5.0), "pocket")
        val cut = Booleans.subtract(box(60.0, 40.0, 10.0, name = "block"), pocket).orThrow()
        val inside = cut.edges.filter { edge -> edge.midpoint.let { it.x in 9.9..50.1 && it.y in wall - 0.1..30.1 && it.z < 9.9 } }
        val rounded = Blends.fillet(cut, inside, radius, "round").orThrow()
        val along = Frame(Vec3(30.0, -5.0, deep), Vec3.Z, Vec3.X)
        return Booleans.subtract(rounded, Solids.cylinder(groove, 25.0, "groove", along).orThrow()).orThrow()
    }

    private fun Body.volume() = checkedProperties(this).volume

    /** The pieces the groove leaves of the front wall, at [wall]. */
    private fun Body.wallPieces(wall: Double = 10.0) =
        faces.filter { it.surface is Plane && abs(it.bounds.min.y - wall) < 1e-9 && abs(it.bounds.max.y - wall) < 1e-9 }

    @Test
    fun theGrooveCutsTheWallInPiecesAndIntoTheFilletAtItsFoot() {
        val body = tray()
        assertEquals(2, body.wallPieces().size, "the wall either side of the groove")
        assertEquals(12, Rounds.of(body).first().chain.size, "eight fillets, the cut one among them, and four balls")
    }

    /** A groove as wide as the fillets are round is still a groove: the chain is whole without it. */
    @Test
    fun aGrooveOfTheFilletsRadiusIsNoPartOfTheirChain() {
        val body = tray(groove = 2.0, radius = 2.0, deep = 8.5)
        assertEquals(12, Rounds.of(body).first().chain.size)
        assertTrue(Rounds.of(body).none { it.face.value.startsWith("groove") }, "the groove rounds nothing")
    }

    @Test
    fun aCutFilletComesOffAndGoesBackAtAnotherRadiusByItsWedges() {
        val body = tray()
        val rounds = Rounds.of(body)
        val sharp = Wedges.removed(body, rounds, Tolerance.DEFAULT)
        assertNear(tray(radius = 0.0001).volume(), sharp.volume(), 1e-3, "the tray with sharp edges")
        listOf(2.0, 1.5).forEach { radius ->
            val made = Wedges.rounded(sharp, body, rounds, radius, Tolerance.DEFAULT)
            assertNear(tray(radius).volume(), made.volume(), 1e-9, "rounded at $radius")
            assertEquals(body.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet(), "every face named as it was at $radius")
        }
    }

    /** A wall in pieces moves whole with the fillets that run into it: its other pieces, the fillet at its foot, its corners. */
    @Test
    fun aPieceOfACutWallMovedTakesTheWholeWallAndItsFilletsWithIt() {
        val body = tray()
        val moved = Shells.moveFace(body, body.wallPieces().first().name, 1.0).orThrow()
        assertNear(tray(wall = 11.0).volume(), moved.volume(), 1e-9, "the wall a millimetre in")
        assertEquals(2, moved.wallPieces(11.0).size, "both pieces moved")
        assertEquals(body.faces.map { it.name }.toSet(), moved.faces.map { it.name }.toSet(), "every face named as it was")
    }

    /** The floor rises under the fillets round it, the groove cutting deeper into the one it crosses. */
    @Test
    fun theFloorMovedTakesItsFilletsWithItAcrossTheGroove() {
        val body = tray()
        val floor = body.faces.single { it.surface is Plane && abs(it.bounds.min.z - 5.0) < 1e-9 && abs(it.bounds.max.z - 5.0) < 1e-9 }
        val moved = Shells.moveFace(body, floor.name, -1.0).orThrow()
        val pocket = box(40.0, 20.0, 10.0, Vec3(10.0, 10.0, 4.0), "pocket")
        val cut = Booleans.subtract(box(60.0, 40.0, 10.0, name = "block"), pocket).orThrow()
        val inside = cut.edges.filter { edge -> edge.midpoint.let { it.x in 9.9..50.1 && it.y in 9.9..30.1 && it.z < 9.9 } }
        val along = Frame(Vec3(30.0, -5.0, 10.0), Vec3.Z, Vec3.X)
        val deeper = Booleans.subtract(
            Blends.fillet(cut, inside, 2.0, "round").orThrow(),
            Solids.cylinder(4.0, 25.0, "groove", along).orThrow(),
        )
        assertNear(deeper.orThrow().volume(), moved.volume(), 1e-9, "the pocket a millimetre deeper")
    }

    /** A ball where three fillets meet moved is the whole chain at the radius whose ball lies there. */
    @Test
    fun aBallMovedIsItsChainAtTheRadiusWhoseBallLiesThere() {
        val plate = box(60.0, 40.0, 10.0, name = "plate")
        val body = Blends.fillet(plate, plate.edges, 2.0, "round").orThrow()
        val ball = body.faces.first { it.surface is Sphere }
        val smaller = 2.0 - 0.5 / (sqrt(3.0) - 1.0)
        val moved = Shells.moveFace(body, ball.name, 0.5).orThrow()
        assertNear(Blends.fillet(plate, plate.edges, smaller, "round").orThrow().volume(), moved.volume(), 1e-9, "rounded at $smaller")
        assertTrue(Rounds.of(moved).all { abs(it.radius - smaller) < 1e-9 }, "every fillet of the chain")
    }
}
