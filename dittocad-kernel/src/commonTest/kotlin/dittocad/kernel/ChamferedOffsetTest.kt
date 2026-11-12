package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Offsets into prisms with every edge chamfered, whose corners are not square: as the walls thicken, chamfers close
 * and, at a blunt corner, two chamfers part and the faces at the ends of the edge between them come to meet. A convex
 * body offset inwards is where every face's plane, moved in, keeps it: the reference is the body with a slab cut away
 * outside each moved plane, built by Booleans alone.
 */
class ChamferedOffsetTest {
    private fun prism(points: List<Vec2>) = Solids.extrude(Profile.polygon(points), Frame.WORLD, 20.0, "p").orThrow()

    private val parallelogram = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(60.0, 30.0), Vec2(20.0, 30.0))

    private val hexagon = (0 until 6).map { Vec2(20.0 * cos(it * PI / 3), 20.0 * sin(it * PI / 3)) }

    /** The volume of convex [body] moved in by [distance]: a slab cut away outside each face's plane, moved in. */
    private fun movedIn(body: Body, distance: Double): Double {
        val square = listOf(Vec2(-SLAB, -SLAB), Vec2(SLAB, -SLAB), Vec2(SLAB, SLAB), Vec2(-SLAB, SLAB))
        val cut = body.faces.fold(body) { left, face ->
            val on = face.edges.first().startVertex.position
            val normal = face.normalAt(on)
            val across = (if (abs(normal.x) < 0.9) Vec3.X else Vec3.Y).let { (it - normal * (it dot normal)).normalized() }
            val slab = Solids.extrude(Profile.polygon(square), Frame(on - normal * distance, across, normal cross across), SLAB, "slab")
            Booleans.subtract(left, slab.orThrow()).orThrow()
        }
        return checkedProperties(cut).volume
    }

    private fun assertMovedIn(body: Body, distance: Double, what: String) {
        assertNear(movedIn(body, distance), checkedProperties(Shells.offset(body, -distance).orThrow()).volume, 1e-9, what)
    }

    /**
     * A parallelogram with every edge chamfered 1: by 1.5 its sharp uprights' chamfers have closed and, at its blunt
     * uprights, the two rim chamfers have parted, the blunt upright's chamfer reaching the end face between them; by
     * 2 the rim chamfers have closed too; by 4 every chamfer has.
     */
    @Test
    fun aParallelogramChamferedAllRoundOffsetsInPastItsChamfersCorners() {
        val body = prism(parallelogram)
        val chamfered = Blends.chamfer(body, body.edges, 1.0, "c").orThrow()
        listOf(1.5, 2.0, 3.0, 4.0).forEach { assertMovedIn(chamfered, it, "in by $it") }
    }

    /** A hexagon with every edge chamfered: its rim chamfers part at each corner, then close, while its uprights' stay. */
    @Test
    fun aHexagonChamferedAllRoundOffsetsInPastItsRimChamfers() {
        val body = prism(hexagon)
        val small = Blends.chamfer(body, body.edges, 1.0, "c").orThrow()
        listOf(2.0, 3.0).forEach { assertMovedIn(small, it, "chamfer 1 in by $it") }
        assertMovedIn(Blends.chamfer(body, body.edges, 2.0, "c").orThrow(), 4.0, "chamfer 2 in by 4")
    }

    /** Shelled, the same hexagon keeps walls of the thickness asked: what it loses is what the offset leaves. */
    @Test
    fun aHexagonChamferedAllRoundShellsThickerThanItsRimChamfers() {
        val body = prism(hexagon)
        val chamfered = Blends.chamfer(body, body.edges, 1.0, "c").orThrow()
        val whole = checkedProperties(chamfered).volume
        val shelled = checkedProperties(Shells.shell(chamfered, 2.0, emptySet(), "s").orThrow()).volume
        assertNear(whole - movedIn(chamfered, 2.0), shelled, 1e-9, "walls 2 thick")
        val open = checkedProperties(Shells.shell(chamfered, 2.0, setOf(FaceName("p.top")), "s").orThrow())
        assertTrue(open.volume < shelled, "opening the top takes away its wall")
    }

    private companion object {
        /** Half the side and the depth of each slab, in millimetres: far larger than any body here. */
        const val SLAB = 300.0
    }
}
