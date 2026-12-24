package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.NarrowedRound
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A fillet in a corner brought to a smaller radius as one cut along it (NarrowedRound). */
class NarrowedRoundTest {
    /** A step 50 long whose corner has a fillet of 3, with a rib from 40 to 42 put across it afterwards, up to the top of the step's wall. */
    private fun ribbed(): Body {
        val across = Frame(Vec3(0.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0), Vec3(0.0, 0.0, 1.0))
        val step = Profile.polygon(
            listOf(Vec2(0.0, 0.0), Vec2(20.0, 0.0), Vec2(20.0, 5.0), Vec2(8.0, 5.0), Vec2(8.0, 15.0), Vec2(0.0, 15.0)),
        )
        val sharp = Solids.extrude(step, across, LENGTH, "step").orThrow()
        val corner = sharp.edges.single { edge ->
            listOf(edge.startVertex, edge.endVertex).all { it.position.y == 8.0 && it.position.z == 5.0 }
        }
        val filleted = Blends.fillet(sharp, listOf(corner), LARGE, "fillet").orThrow()
        val plate = Profile.rectangle(12.0, 10.0, Vec2(4.0, 4.0))
        val rib = Solids.extrude(plate, across.copy(origin = Vec3(RIB, 0.0, 0.0)), 2.0, "rib").orThrow()
        return Booleans.union(filleted, rib).orThrow()
    }

    private fun Body.rounds(): List<Face> = faces.filter { it.surface is Cylinder }.sortedBy { it.bounds.min.x }

    @Test
    fun aSmallerFilletRunsUpToTheRibAndLeavesTheRibAndWhatLiesPastIt() {
        val body = ribbed()
        val (near, far) = body.rounds()
        val made = assertNotNull(NarrowedRound.of(body, near.name, SMALL, Tolerance.DEFAULT))
        assertTrue(BodyCheck.newFindings(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        val gone = (1.0 - PI / 4.0) * (LARGE * LARGE - SMALL * SMALL) * RIB
        assertTrue(
            abs(body.properties.volume - made.properties.volume - gone) < Tolerance.DEFAULT.linear,
            "the strip under the fillet goes, no more",
        )
        assertEquals(
            body.faces.map {
                it.name
            }.toSet(),
            made.faces.map { it.name }.toSet(),
            "no wall of the cut stays, and every face keeps its name",
        )
        val (smaller, untouched) = made.rounds()
        assertEquals(near.name, smaller.name)
        assertEquals(SMALL, (smaller.surface as Cylinder).radius, Tolerance.DEFAULT.linear)
        assertEquals(far.name to LARGE, untouched.name to (untouched.surface as Cylinder).radius)
        assertEquals(SMALL, assertNotNull(Rounds.roundOf(made, near.name, Tolerance.DEFAULT)).radius, Tolerance.DEFAULT.linear)
    }

    @Test
    fun aLargerFilletIsNoSuchCut() {
        val body = ribbed()
        assertNull(NarrowedRound.of(body, body.rounds().first().name, LARGE + 1.0, Tolerance.DEFAULT))
    }

    private companion object {
        const val LENGTH = 50.0
        const val RIB = 40.0
        const val LARGE = 3.0
        const val SMALL = 2.5
    }
}
