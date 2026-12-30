package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.construct.FaceOffsets
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.turnedRim
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.carriedBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TurnedRimTest {
    private val fit = Tolerance.DEFAULT
    private val radius = 2.5
    private val notches = 4
    private val wheel = NotchedWheel(notches)
    private val sharp = wheel.make(0.0)
    private val old = wheel.make(0.5)
    private val rounds = old.faces.filter { it.surface is Torus }.map { face ->
        listOf(assertNotNull(Rounds.roundOf(old, face.name)))
    }

    @Test
    fun theWiderRoundPassesBehindEveryNotchAndKeepsEveryName() {
        assertEquals(notches, rounds.size)
        val expected = wheel.make(radius)
        val made = assertNotNull(sharp.turnedRim(old, rounds, radius, fit))
        val rim = made.faces.single { it.surface is Torus }
        assertNear(radius, (rim.surface as Torus).minor)
        for (group in rounds) assertEquals(listOf(rim), made.facesAnswering(group.single().face))
        assertTrue(BodyCheck.findings(made).isEmpty())
        assertNear(expected.properties.volume, made.properties.volume)
        assertNear(expected.properties.area, made.properties.area)
        assertNear(expected.properties.centroid, made.properties.centroid)
    }

    @Test
    fun offsettingOneRoundToZeroLeavesTheOthersUnderTheirOwnNames() {
        val pick = rounds.first().single().face
        val made = FaceOffsets.offset(old, pick, -0.5, fit).orThrow()
        val left = made.faces.filter { it.surface is Torus }
        assertEquals(notches - 1, left.size)
        assertTrue(made.facesAnswering(pick).none { it in left })
        val kept = rounds.drop(1).map { group ->
            val name = group.single().face
            val face = made.facesAnswering(name).single()
            val before = assertNotNull(old.faceNamed(name))
            assertEquals(before.surface, face.surface)
            assertEquals(before.name, face.name)
            face
        }
        assertEquals(left.toSet(), kept.toSet())
        assertTrue(BodyCheck.findings(made).isEmpty())
        val removed = (sharp.properties.volume - old.properties.volume) / notches
        assertNear(old.properties.volume + removed, made.properties.volume)
    }

    @Test
    fun neitherAPartialSelectionNorSeparateCutsCanUseTheWholeRim() {
        assertNull(sharp.turnedRim(old, rounds.dropLast(1), radius, fit))
        assertNull(sharp.turnedRim(old, rounds, 0.75, fit))
    }

    @Test
    fun aRaisedHubCanExtendPastTheRimOnTheSameShell() {
        val hub = NotchedWheel(notches, raised = true)
        val blank = hub.make(0.0)
        val was = hub.make(0.5)
        val groups = was.faces.filter { it.surface is Torus }.map { face ->
            listOf(assertNotNull(Rounds.roundOf(was, face.name)))
        }
        val before = Booleans.runs
        val made = assertNotNull(blank.turnedRim(was, groups, radius, fit))
        assertEquals(1L, Booleans.runs - before)
        val rim = made.faces.single { it.surface is Torus }
        for (group in groups) assertEquals(listOf(rim), made.facesAnswering(group.single().face))
        assertNear(hub.make(radius).properties.volume, made.properties.volume)
        assertTrue(BodyCheck.findings(made).isEmpty())
    }

    @Test
    fun aShellAroundTheWheelPreventsAnIsolatedCut() {
        val surround = box(40.0, 40.0, 40.0, Vec3(-20.0, -20.0, -20.0), "surround")
        val stock = Body(sharp.faces + surround.faces)
        val was = Body(old.faces + surround.faces)
        val before = Booleans.runs
        assertNull(stock.turnedRim(was, rounds, radius, fit))
        assertEquals(before, Booleans.runs)
    }

    @Test
    fun oneCutCostsTheSameBesideUnrelatedShells() {
        val small = work(10)
        assertEquals(1L, small.first())
        assertEquals(small, work(1000))
    }

    private fun work(count: Int): List<Long> {
        val rest = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2), "other$it").faces }
        fun among(part: Body) = carriedBody(Body(part.faces + rest), emptyMap(), emptyList())
        val stock = among(sharp)
        val was = among(old)
        val edge = sharp.edges.first()
        assertTrue(stock.facesOn(edge).isNotEmpty())
        assertEquals(2, stock.usesOf.getValue(edge).size)
        assertTrue(stock.facesAt.getValue(edge.startVertex).isNotEmpty())
        assertEquals(count + 1, stock.shells.size)
        assertEquals(count + 1, was.shells.size)
        assertNotNull(was.faceNamed(rounds.first().single().face))
        val before = counts()
        val made = assertNotNull(stock.turnedRim(was, rounds, radius, fit))
        val work = counts().zip(before) { now, start -> now - start }
        val rim = made.facesAnswering(rounds.first().single().face).single()
        assertNear(radius, (rim.surface as Torus).minor)
        for (other in rest) assertEquals(other, made.faceNamed(other.name))
        return work
    }

    private fun counts() = listOf(Booleans.runs, FaceReads.faces, CheckWork.faces, CheckWork.piercingPairs, CheckWork.pierced)
}
