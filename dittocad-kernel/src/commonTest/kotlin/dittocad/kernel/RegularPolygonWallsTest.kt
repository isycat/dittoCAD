package dittocad.kernel

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class RegularPolygonWallsTest {
    @Test
    fun wallsAllAtNothingMakeTheRegularPolygon() {
        val regular = Profile.regularPolygon(10.0, 6)
        val walled = Profile.regularPolygon(10.0, 6, walls = List(6) { 0.0 })
        assertEquals(areaOf(regular), areaOf(walled), 1e-9)
    }

    @Test
    fun oneWallMovedOutGrowsByItsStripLessTheCornersItsNeighboursCloseIn() {
        val walled = Profile.regularPolygon(10.0, 6, walls = listOf(1.0) + List(5) { 0.0 })
        val expected = 6 * sqrt(3.0) / 4 * 100 + 10 - 1 / sqrt(3.0)
        assertEquals(expected, areaOf(walled), 1e-9)
    }

    @Test
    fun aWallMovedPastWhereItsNeighboursMeetIsRefusedWithWhy() {
        // A triangle's wall pulled in past the far corner leaves no wall.
        val refused = assertFailsWith<IllegalArgumentException> { Profile.regularPolygon(10.0, 3, walls = listOf(-20.0, 0.0, 0.0)) }
        assertEquals("a wall of the polygon is moved past where its neighbours meet", refused.message)
    }

    private fun areaOf(profile: Profile): Double = assertIs<ProfileLoop.Path>(profile.outer).signedArea()
}
