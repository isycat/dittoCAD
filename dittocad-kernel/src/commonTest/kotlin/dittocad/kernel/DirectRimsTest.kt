package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.construct.FaceMoves
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Resurfacing
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.RimWork
import dittocad.kernel.topology.TrieWork
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DirectRimsTest {
    private val radius = 90.0
    private val distance = 0.2
    private val tolerance = Tolerance.DEFAULT

    private fun plate(holes: Int): Body {
        val width = 100.0
        val row = ceil(sqrt(holes.toDouble())).toInt()
        fun offset(i: Int) = width * ((i + 0.5) / row - 0.5)
        val bores = (0 until holes).map { ProfileLoop.Round(Vec2(offset(it % row), offset(it / row)), 1.0) }
        val profile = Profile(ProfileLoop.Round(Vec2(0.0, 0.0), radius), bores)
        return Solids.extrude(profile, Frame.WORLD, 10.0, "plate").orThrow()
    }

    private fun wall(body: Body) = body.faces.single { (it.surface as? Cylinder)?.radius == radius }

    private fun counts() = listOf(
        MoveWork.surfacesRead,
        MoveWork.cornersRead,
        MoveWork.edgesRead,
        CheckWork.rimFaces,
        CheckWork.boundaryReads,
        RimWork.loopsRead,
        TrieWork.entries,
    )

    private fun work(holes: Int): List<Long> {
        val body = plate(holes)
        val pick = wall(body).name
        Shells.moveFace(body, pick, distance / 2).orThrow()
        val before = counts()
        val made = Shells.moveFace(body, pick, distance).orThrow()
        val work = counts().zip(before, Long::minus)
        assertNotNull(made.descent?.rims)
        assertEquals(holes + 3, made.faces.size)
        assertEquals(listOf(3L, 2L, 2L, 3L), work.take(4))
        assertTrue(work.all { it > 0L })
        assertEquals(radius + distance, (made.faceCalled(pick)?.surface as Cylinder).radius)
        return work
    }

    @Test
    fun onlyTheWallAndItsRimsAreRead() {
        assertEquals(work(16), work(256))
        assertEquals(work(10 - 3), work(1000 - 3))
    }

    private fun compare(body: Body, picked: Face, by: Double) {
        val sign = if (by > 0.0) 1.0 else -1.0
        val move = FaceMoves.moverOf(body, picked.name, sign, tolerance)(abs(by))
        val expected = Resurfacing(body, move, tolerance).result()
        val moved = Shells.moveFace(body, picked.name, by).orThrow()
        val rims = assertNotNull(moved.descent?.rims)
        assertEquals(expected.faces.map { it.name }, moved.faces.map { it.name })
        assertEquals(expected.properties.volume, moved.properties.volume, tolerance.linear)
        assertTrue(BodyCheck.findings(Body(moved.faces.toList())).isEmpty())
        expected.faces.zip(moved.faces).forEach { (reference, face) ->
            assertEquals(reference.surface, face.surface)
            assertEquals(reference.forward, face.forward)
            assertEquals(reference.origins, face.origins)
            val was = rims.before[face]
            if (was == null) {
                assertSame(body.faceCalled(face.name), face)
            } else {
                val changed = rims.changed.getValue(face)
                face.loops.forEachIndexed { index, loop ->
                    if (index !in changed) assertSame(was.loops[index], loop)
                }
            }
        }
    }

    @Test
    fun bothSidesOfARimAgreeWithTheFullMove() {
        val body = plate(16)
        compare(body, wall(body), distance)
        compare(body, wall(body), -distance)
        val bore = body.faces.first { (it.surface as? Cylinder)?.radius == 1.0 }
        compare(body, bore, -distance)
        compare(body, bore, distance)
    }

    @Test
    fun aSweepAcrossAHoleUsesTheGeneralSolver() {
        val body = plate(16)
        val through = Shells.moveFace(body, wall(body).name, -radius / 2).orNull()
        assertNull(through?.descent?.rims)
    }
}
