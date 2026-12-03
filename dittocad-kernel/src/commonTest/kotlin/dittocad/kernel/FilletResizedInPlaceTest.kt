package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.CheckWork
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * An L of two walls on a plate, the upright inside corner between them rounded and the walls' feet rounded after, the
 * foot round turning round the upright one: resized alone, the upright round is made anew where it lies at its new
 * radius and the foot round rolled along it with it, as a face is moved. Nothing is taken off and laid back: the part
 * comes out as it is built from scratch at that radius, every face the resize does not touch is kept as it was, and
 * the work is the same however many other rounds the plate has.
 */
class FilletResizedInPlaceTest {
    /** The part with its upright corner rounded at [upright], and [holes] rimmed holes far from the corner. */
    private fun part(upright: Double, holes: Int = 0): Body {
        val plate = box(60.0, 60.0, 4.0, Vec3(-30.0, -30.0, -4.0), "plate")
        val a = box(30.0, 4.0, 10.0, Vec3(-15.0, 0.0, 0.0), "a")
        val b = box(4.0, 20.0, 10.0, Vec3(-15.0, 0.0, 0.0), "b")
        val holed = (0 until holes).fold(plate) { made, i ->
            // Blind, in the plate's front, which the corner never reaches.
            Booleans.subtract(made, cylinder(1.0, 5.0, Frame(Vec3(-25.0 + 4.0 * i, -31.0, -2.0), Vec3.Z, Vec3.X), "hole$i")).orThrow()
        }
        val walls = Booleans.union(Booleans.union(holed, a).orThrow(), b).orThrow()
        val corner = walls.edges.filter { edge -> ends(edge).all { abs(it.x + 11.0) < 1e-9 && abs(it.y - 4.0) < 1e-9 } }
        val rounded = Blends.fillet(walls, corner, upright, "upright").orThrow()
        // Each wall's foot, round the upright round too: every edge of the plate's top but its rim and the holes'.
        val feet = rounded.edges.filter { edge ->
            (ends(edge) + edge.midpoint).all { abs(it.z) < 1e-9 && abs(it.x) < 29.0 && abs(it.y) < 29.0 && it.y > -15.0 }
        }
        val footed = Blends.fillet(rounded, feet, FOOT, "foot").orThrow()
        val rims = footed.edges.filter { edge ->
            (ends(edge) + edge.midpoint).all {
                abs(it.y + 30.0) < 1e-9 && abs(it.x) < 29.0 &&
                    it.z < -0.5 &&
                    it.z > -3.5
            }
        }
        return if (rims.isEmpty()) footed else Blends.fillet(footed, rims, RIM, "rim").orThrow()
    }

    private fun ends(edge: Edge) = listOf(edge.startVertex.position, edge.endVertex.position)

    private fun uprightOf(body: Body) = Rounds.of(body).filter { it.face.value.startsWith("upright") }.mapTo(HashSet()) { it.face }

    @Test
    fun theResizedPartIsThePartBuiltAtThatRadius() {
        val body = part(UPRIGHT)
        listOf(UPRIGHT * 0.8, UPRIGHT * 1.2).forEach { radius ->
            val (inPlace, fellBack) = RoundWork.inPlace to RoundWork.notInPlace
            val resized = Rounds.resize(body, uprightOf(body), radius, alone = true).orThrow()
            assertEquals(1L, RoundWork.inPlace - inPlace, "resized in place at $radius")
            assertEquals(0L, RoundWork.notInPlace - fellBack, "never taken off and laid back at $radius")
            val fresh = part(radius)
            assertNear(checkedProperties(fresh).volume, checkedProperties(resized).volume, 1e-12, "at $radius")
            assertEquals(
                fresh.faces.map {
                    it.name
                }.toSet(),
                resized.faces.map { it.name }.toSet(),
                "every face named as built, at $radius",
            )
        }
    }

    @Test
    fun everyFaceTheResizeDoesNotReachIsKeptAsItWas() {
        val body = part(UPRIGHT)
        val resized = Rounds.resize(body, uprightOf(body), UPRIGHT * 1.2, alone = true).orThrow()
        val was = body.faces.associateBy { it.name }
        // Made anew: the upright round, and the foot round where it turns round it.
        val anew = resized.faces.filter { it.name.value.startsWith("upright") || it.name.value.contains("|upright") }
        assertEquals(2, anew.size)
        resized.faces.filterNot { it in anew }.forEach { face -> assertSame(was.getValue(face.name).surface, face.surface, "${face.name}") }
        // Away from the corner, the very faces are kept, edges and all: every face with no corner on one made anew.
        val near = anew.flatMap { face -> face.edges.flatMap(::ends) }.toSet()
        val far = resized.faces.filter { face -> face.edges.flatMap(::ends).none(near::contains) }
        assertTrue(far.size >= resized.faces.size / 2, "${far.size} of ${resized.faces.size} far")
        far.forEach { face -> assertSame(was.getValue(face.name), face, "${face.name}") }
    }

    @Test
    fun theWorkIsTheSameHoweverManyOtherRoundsThePartHas() {
        val work = listOf(1, 8).map { holes ->
            val body = part(UPRIGHT, holes)
            val upright = uprightOf(body)
            assertEquals(holes, Rounds.of(body).count { it.face.value.startsWith("rim") }, "a rim round on each hole")
            val before = listOf(CheckWork.faces, CheckWork.edges, RoundWork.sweeps, RoundWork.roundsIn, RoundWork.readings)
            Rounds.resize(body, upright, UPRIGHT * 1.2, alone = true).orThrow()
            listOf(CheckWork.faces, CheckWork.edges, RoundWork.sweeps, RoundWork.roundsIn, RoundWork.readings).zip(before) { now, was ->
                now -
                    was
            }
        }
        assertEquals(work[0], work[1], "faces checked, edges checked, sweeps, rounds read, whole readings")
    }

    private companion object {
        const val UPRIGHT = 3.0
        const val FOOT = 1.0
        const val RIM = 0.5
    }
}
