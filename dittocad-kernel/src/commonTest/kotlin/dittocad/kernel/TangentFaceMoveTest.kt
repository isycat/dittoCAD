package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A flat face that meets a fillet smoothly moved alone by its own distance: the fillet follows, keeping its radius. */
class TangentFaceMoveTest {
    @Test
    fun aTopRaisedBesideAFilletTakesTheFilletUpWithIt() {
        val cube = box(20.0, 20.0, 20.0)
        val edge = Blends.edgesBetween(cube, FaceName("box.top"), FaceName("box.side1"))
        val filleted = Blends.fillet(cube, edge, 3.0, "f").orThrow()
        val moved = Shells.moveFace(filleted, FaceName("box.top"), 1.0).orThrow()
        val rounds = moved.faces.mapNotNull { it.surface as? Cylinder }
        assertEquals(listOf(3.0), rounds.map { it.radius }, "the fillet keeps its radius")
        // The block 21 high loses the fillet's corner, `r² − πr²/4`, along its 20 mm.
        assertNear(20.0 * 20.0 * 21.0 - 20.0 * (9.0 - PI * 9.0 / 4), checkedProperties(moved).volume, 1e-12)
    }

    /**
     * A drafted cone meeting flat walls smoothly along straight rulings carries those walls by the same distance when
     * moved alone: the shared normal is constant along each ruling, so tangency stays exact.
     */
    @Test
    fun aDraftedCornerConeMovedOutCarriesItsSmoothWallsAlongTheirRulings() {
        val block = box(30.0, 20.0, 15.0)
        val upright = Blends.edgesBetween(block, FaceName("box.side0"), FaceName("box.side1"))
        val rounded = Blends.fillet(block, upright, 3.0, "f").orThrow()
        val sides = rounded.faces.filter { (it.surface as? Plane)?.frame?.z?.z == 0.0 }.map { it.name }.toSet()
        val drafted = Shells.draft(rounded, sides, 5.0 * PI / 180.0, Frame.WORLD).orThrow()
        val cone = drafted.faces.single { it.surface is Cone }
        val before = checkedProperties(drafted).volume
        val moved = Shells.moveFace(drafted, cone.name, 0.5).orThrow()
        assertTrue(checkedProperties(moved).volume > before, "the drafted cone and its smooth walls move out")
        val movedCone = checkNotNull(moved.faceNamed(cone.name))
        val rulings = movedCone.edges.filter { it.curve is Line }
        assertEquals(2, rulings.size, "both straight rulings stay")
        for (ruling in rulings) {
            val wall = moved.facesOn(ruling).single { it !== movedCone }
            assertTrue((movedCone.normalAtMiddleOf(ruling) dot wall.normalAtMiddleOf(ruling)) > 1.0 - 1e-6, "smooth along $ruling")
        }
    }
}
