package dittocad.kernel

import dittocad.kernel.construct.FaceWalk
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FaceWalkCrossingsTest {
    private val outline = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(2.0, 0.0), Vec2(3.0, 2.0), Vec2(0.0, 2.0)))
    private val plate = Solids.extrude(outline, Frame.WORLD, 1.0, "plate").orThrow()
    private val wall = plate.faces.single { it.normalAt(it.edges.first().midpoint).y > 0.99 }

    private fun walk(body: Body) = FaceWalk(body, wall.name, 1.0, Tolerance.DEFAULT, { true })

    @Test
    fun trialsReuseTheFirstCrossingOnlyAtTheSameDistance() {
        val search = walk(plate)
        val direct = search.direct(0.25).orThrow().result()
        val first = search.towards(0.25)
        assertTrue(first.arrives)
        assertEquals(checkedProperties(direct).volume, checkedProperties(search.moved(first)).volume)
        val further = search.towards(0.5)
        assertTrue(further.arrives)
        val reference = walk(plate).direct(0.5).orThrow().result()
        val result = search.moved(further)
        assertEquals(checkedProperties(reference).volume, checkedProperties(result).volume)
        assertEquals(reference.faces.map { it.name }, result.faces.map { it.name })
        assertTrue(checkedProperties(result).volume > checkedProperties(direct).volume)
    }

    @Test
    fun anotherTrialOfTheDirectMoveWalksNoEdgesAgain() {
        fun crossings(count: Int): Long {
            val remote = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + 2.0 * it), "far$it").faces }
            val search = walk(Body(plate.faces + remote))
            val before = MoveWork.wallWalks
            assertTrue(search.direct(0.25).orThrow().settles())
            val done = MoveWork.wallWalks
            val reused = MoveWork.wallWalksReused
            assertTrue(search.towards(0.25).arrives)
            assertEquals(done, MoveWork.wallWalks)
            assertEquals(done - before, MoveWork.wallWalksReused - reused)
            return done - before
        }
        val small = crossings(10)
        assertTrue(small > 0)
        assertEquals(small, crossings(1_000))
    }
}
