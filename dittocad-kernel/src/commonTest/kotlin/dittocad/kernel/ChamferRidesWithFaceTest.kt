package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.ChamferedSlabs
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A bore through a block, both its rims chamfered. Widened, the chamfers ride along with its wall at the width they
 * had, as a fillet would: the bore grows and each chamfer is cut again round the wider rim, never left where it was.
 */
class ChamferRidesWithFaceTest {
    /** A block [HIGH] thick with a bore [RADIUS] round through it, both rims chamfered [CUT]. */
    private fun block(): Body {
        val corner = Frame(Vec3(-2 * RADIUS, -2 * RADIUS, 0.0), Vec3.X, Vec3.Y)
        val blank = Solids.box(Vec3(4 * RADIUS, 4 * RADIUS, HIGH), "block", corner).orThrow()
        val bore = Solids.cylinder(RADIUS, 3 * HIGH, "bore", Frame(Vec3(0.0, 0.0, -HIGH), Vec3.X, Vec3.Y)).orThrow()
        val bored = Booleans.subtract(blank, bore).orThrow()
        val rims = bored.edges.filter { it.curve is Circle }
        return Blends.chamfer(bored, rims, CUT, "rim").orThrow()
    }

    @Test
    fun aWidenedBoreKeepsItsChamfersWidth() {
        val body = block()
        val wall = body.faces.single {
            val surface = it.surface
            surface is Cylinder && surface.radius == RADIUS
        }
        val result = Shells.moveFace(body, wall.name, -STEP).orThrow()
        assertTrue(BodyCheck.findings(result).isEmpty())
        val wider = RADIUS + STEP
        assertEquals(wider, (assertNotNull(result.faceCalled(wall.name)).surface as Cylinder).radius, Tolerance.DEFAULT.linear)
        val cones = result.faces.filter { it.surface is Cone }
        assertEquals(2, cones.size)
        assertTrue(
            cones.all { cone ->
                cone.edges.any { (it.curve as? Circle)?.radius?.let { r -> abs(r - wider - CUT) <= 1e-9 } == true }
            },
        )
        val removed = PI * (wider * wider - RADIUS * RADIUS) * HIGH + 2 * PI * STEP * CUT * CUT
        assertEquals(-removed, result.properties.volume - body.properties.volume, Tolerance.DEFAULT.linear)
    }

    /**
     * Where the move without the chamfers made faces of its own, as a step, the ride, which keeps each face of that move,
     * is not begun: the sharp body is not moved at all. Where it made none, it is.
     */
    @Test
    fun aMoveThatMadeFacesOfItsOwnIsNotRidden() {
        val body = block()
        val wall = body.faces.single { (it.surface as? Cylinder)?.radius == RADIUS }
        val lug = Solids.box(Vec3(RADIUS, RADIUS, RADIUS), "lug", Frame(Vec3(RADIUS, RADIUS, HIGH - CUT), Vec3.X, Vec3.Y)).orThrow()
        val stepped = Booleans.union(body, lug).orThrow()
        var moves = 0
        val counted = { _: Body ->
            moves += 1
            null
        }
        val ridden = ChamferedSlabs.laidBack(body, wall.name, Tolerance.DEFAULT, kept = stepped, moved = counted)
        assertEquals(null, ridden)
        assertEquals(0, moves, "sharp bodies moved where the move made faces of its own")
        ChamferedSlabs.laidBack(body, wall.name, Tolerance.DEFAULT, kept = body, moved = counted)
        assertEquals(1, moves, "sharp bodies moved where the move made none")
    }

    private companion object {
        const val RADIUS = 3.0
        const val HIGH = 6.0
        const val CUT = 1.0
        const val STEP = 0.5
    }
}
