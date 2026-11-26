package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals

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
}
