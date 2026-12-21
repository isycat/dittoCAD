package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.FaceMoves
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SweptVolumes
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A scale's tick marks up a ring's round wall, as the Wabeco "Anneau gradué" (KB-35): V grooves a millimetre apart
 * from under the chamfer round the ring's foot up to their ceilings, which all lie on one plane. A flank moved out
 * past the flank across it fills its groove: the wall and the chamfer run on whole across where it was, and the marks
 * beside it, their ceilings on the same plane along the same wall, stay as they were.
 */
class TickFilledTest {
    private fun disc(): Body = Solids.revolve(
        Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(RADIUS - FOOT, 0.0), Vec2(RADIUS, FOOT), Vec2(RADIUS, HIGH), Vec2(0.0, HIGH))),
        Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        TWO_PI,
        "ring",
    ).orThrow()

    /** The ring with a V groove at each of [marks], counted in steps round from +y. */
    private fun ring(marks: List<Int>): Body = marks.fold(disc()) { body, at ->
        val turn = at * STEP / RADIUS
        val frame = Frame(Vec3(0.0, 0.0, -1.0), Vec3(cos(turn), sin(turn), 0.0), Vec3(-sin(turn), cos(turn), 0.0))
        val vee = Profile.polygon(listOf(Vec2(0.0, RADIUS - HALF), Vec2(HALF + OUT, RADIUS + OUT), Vec2(-HALF - OUT, RADIUS + OUT)))
        Booleans.subtract(body, Solids.extrude(vee, frame, CEILING + 1.0, "tick$at").orThrow()).orThrow()
    }

    /** The middle mark's flank towards +x, facing back into its groove. */
    private fun flank(body: Body): Face = body.faces.single { face ->
        face.surface is Plane && face.bounds.center.x in 0.0..HALF && face.bounds.center.y in RADIUS - HALF..RADIUS + HALF &&
            face.normalAt(face.edges.first().midpoint).let { it.x < -0.5 && it.y > 0.5 }
    }

    @Test
    fun aFlankMovedPastTheFlankAcrossFillsItsGroove() {
        val body = ring(MARKS)
        val face = flank(body)
        val normal = face.normalAt(face.edges.first().midpoint)
        val filled = ring(MARKS - 0)
        listOf(
            "shifted" to Shells.shiftFace(body, face.name, normal * BY, Tolerance.DEFAULT).orThrow(),
            "moved" to FaceMoves.moved(body, face.name, BY, Tolerance.DEFAULT) { true },
        ).forEach { (how, made) ->
            assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).map { it.message }, "$how sound")
            assertNear(filled.properties.volume, made.properties.volume, 1e-12, "$how:")
            assertEquals(filled.faces.size, made.faces.size, "$how: the other marks alone, ${made.faces.map { it.name.value }}")
        }
    }

    @Test
    fun theVolumeSweptPastTheFlankAcrossLeavesNoHairWhereItClosedUp() {
        val body = ring(MARKS)
        val face = flank(body)
        val filled = ring(MARKS - 0)
        PAST.forEach { by ->
            val made = SweptVolumes.moved(body, face.name, by, Tolerance.DEFAULT)
            assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).map { it.message }, "$by sound")
            assertNear(filled.properties.volume, made.properties.volume, 1e-12, "$by:")
            assertEquals(filled.faces.size, made.faces.size, "$by: the other marks alone, ${made.faces.map { it.name.value }}")
        }
    }

    private companion object {
        const val RADIUS = 15.0
        const val FOOT = 0.5
        const val HIGH = 10.0
        const val CEILING = 2.6
        const val OUT = 1.0

        /** Half a mark's width at the wall, and how far apart the marks stand round it. */
        const val HALF = 0.25
        const val STEP = 1.0

        /** Further than the flank across stands from the moved one at the wall, half the width over root two. */
        const val BY = 0.5

        /** Other moves past the flank across, where the volume swept closes up whole before the far flank. */
        val PAST = listOf(0.48, 0.52, 0.6)

        val MARKS = listOf(-2, -1, 0, 1, 2)
    }
}
