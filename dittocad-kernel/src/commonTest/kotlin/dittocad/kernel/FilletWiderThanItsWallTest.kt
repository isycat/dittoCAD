package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet wider than a face beside its edge, where that face ends in an inside corner: a bore's wall shorter than the
 * radius standing on a countersink, and a ridge whose two flanks are both narrower than the fillet. The ball keeps its
 * radius and turns on the inside corner: the fillet runs from where the ball touches the wide face (or the other
 * corner) to that corner, the narrow face is gone, and nothing is cut below the corner. Carried on down the narrow
 * face's surface, the cut would be a slit behind the next face.
 */
class FilletWiderThanItsWallTest {
    @Test
    fun theBallTurnsOnTheFootOfAWallShorterThanItsRadius() {
        val body = countersunk()
        val rim = body.edges.single { edge ->
            (edge.curve as? Circle)?.radius == BORE && body.facesOn(edge).any { it.surface is Plane } && edge.midpoint.z == THICK
        }
        val filleted = Blends.filletMade(body, listOf(rim), RADIUS, "f").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(filleted).map { it.message }, "the check")
        val fillet = filleted.faces.single { it.name.value.startsWith("f[") }
        val torus = fillet.surface as Torus
        // The ball touches the top and passes through the wall's foot: its centre the radius below the top, out from the foot.
        val out = sqrt(RADIUS * RADIUS - (RADIUS - WALL) * (RADIUS - WALL))
        assertEquals(RADIUS, torus.minor, NEAR, "the radius")
        assertEquals(BORE + out, torus.major, NEAR, "the ball's centre stands out from the wall's foot")
        assertEquals(THICK - RADIUS, torus.frame.origin.z, NEAR, "the ball's centre lies its radius below the top")
        assertTrue(filleted.faces.none { (it.surface as? Cylinder)?.radius == BORE }, "the wall is gone")
        val beside = fillet.edges.map { edge -> filleted.facesOn(edge).single { it !== fillet } }
        assertEquals(setOf(Plane::class, Cone::class), beside.map { it.surface::class }.toSet(), "from the top to the countersink")
        // Between the wall, the top and the ball, turned about the axis: the ring taken, a slice at a time.
        val taken = (0 until SLICES).sumOf { i ->
            val z = THICK - WALL + WALL * (i + HALF) / SLICES
            val reach = BORE + out - sqrt(RADIUS * RADIUS - (z - (THICK - RADIUS)) * (z - (THICK - RADIUS)))
            PI * (reach * reach - BORE * BORE) * WALL / SLICES
        }
        assertEquals(taken, MassProperties.of(body).volume - MassProperties.of(filleted).volume, taken * CLOSE, "what the fillet takes")
    }

    @Test
    fun theBallTurnsOnBothFeetOfARidgeNarrowerThanIt() {
        val body = ridged()
        val crest = body.edges.single { it.curve is Line && abs(it.midpoint.y - (BASE + RISE)) <= NEAR }
        val filleted = Blends.filletMade(body, listOf(crest), RADIUS, "f").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(filleted).map { it.message }, "the check")
        val fillet = filleted.faces.single { it.name.value.startsWith("f[") }
        val round = fillet.surface as Cylinder
        assertEquals(RADIUS, round.radius, NEAR, "the radius")
        // The ball passes through both feet: its centre under the crest, below the chord between them.
        val under = BASE - sqrt(RADIUS * RADIUS - FOOT * FOOT)
        assertEquals(0.0, round.frame.origin.x, NEAR, "the ball's centre lies under the crest")
        assertEquals(under, round.frame.origin.y, NEAR, "the ball's centre lies below the feet")
        val feet = fillet.edges.filter { it.curve is Line }
        val reached = feet.map { edge -> listOf(-FOOT, FOOT).minBy { abs(it - edge.midpoint.x) } }
        assertEquals(setOf(-FOOT, FOOT), reached.toSet(), "the fillet runs from foot to foot")
        feet.forEach { assertEquals(BASE, it.midpoint.y, NEAR, "a foot stays where it was") }
        val turn = 2 * asin(FOOT / RADIUS)
        val taken = (FOOT * RISE - RADIUS * RADIUS * (turn - sin(turn)) / 2) * LENGTH
        assertEquals(taken, MassProperties.of(body).volume - MassProperties.of(filleted).volume, taken * CLOSE, "what the fillet takes")
    }

    /** A plate with a bore through it: a short wall down from the top, a countersink narrowing below it, a smaller bore below. */
    private fun countersunk(): Body {
        val outline = listOf(
            Vec2(SMALL, 0.0),
            Vec2(PLATE, 0.0),
            Vec2(PLATE, THICK),
            Vec2(BORE, THICK),
            Vec2(BORE, THICK - WALL),
            Vec2(SMALL, THICK - WALL - (BORE - SMALL)),
        )
        val upright = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(Profile.polygon(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Z), upright, 2 * PI, "p").orThrow()
    }

    /** A block with a ridge along its top, the ridge's two flanks each narrower than the fillet is wide. */
    private fun ridged(): Body {
        val outline = listOf(
            Vec2(-WIDE, 0.0),
            Vec2(WIDE, 0.0),
            Vec2(WIDE, BASE),
            Vec2(FOOT, BASE),
            Vec2(0.0, BASE + RISE),
            Vec2(-FOOT, BASE),
            Vec2(-WIDE, BASE),
        )
        return Solids.extrude(Profile.polygon(outline), Frame.WORLD, LENGTH, "r").orThrow()
    }

    private companion object {
        const val RADIUS = 0.5
        const val PLATE = 10.0
        const val THICK = 5.0
        const val BORE = 3.0
        const val SMALL = 2.0

        // The wall's height, less than the radius.
        const val WALL = 0.2
        const val WIDE = 5.0
        const val BASE = 2.0
        const val LENGTH = 3.0

        // Half the ridge's width at its feet, and its height: each flank a quarter of a millimetre wide.
        const val FOOT = 0.125
        const val RISE = 0.2
        const val SLICES = 2000
        const val HALF = 0.5
        const val NEAR = 1e-9
        const val CLOSE = 1e-5
    }
}
