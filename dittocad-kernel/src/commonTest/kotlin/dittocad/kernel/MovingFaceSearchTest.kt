package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.OffsetMove
import dittocad.kernel.construct.Resurfacing
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.carriedBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MovingFaceSearchTest {
    @Test
    fun runsAndStepsAreSoughtOnlyOnTheMovingWall() {
        val stock = Solids.box(Vec3(4.0, 3.0, 2.0), "stock").orThrow()
        val top = stock.faces.maxBy { it.bounds.center.z }
        val fit = Tolerance.DEFAULT
        val distance = 0.5
        fun work(count: Int): Long {
            val others = List(count) { index ->
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$index", Frame(Vec3.X * (20.0 + index * 2.0), Vec3.X, Vec3.Y)).orThrow()
            }.flatMap { it.faces }
            val body = carriedBody(Body(stock.faces + others), emptyMap(), emptyList())
            val move = OffsetMove({ if (it === top) distance else 0.0 }, fit, flips = true)
            val change = Resurfacing(body, move, fit)
            val read = FaceReads.faces
            val remade = change.remadeFaces()
            assertEquals(0L, FaceReads.faces - read)
            val all = Resurfacing(body, move, fit, rename = { it })
            val full = FaceReads.faces
            val expected = all.remadeFaces()
            assertTrue(FaceReads.faces - full >= body.faces.size)
            assertEquals(expected.keys.toList(), remade.keys.toList())
            expected.forEach { (face, made) -> assertSameFace(made.single(), remade.getValue(face).single()) }

            val before = MoveWork.movingFacesAsked
            val result = change.result()
            val asked = MoveWork.movingFacesAsked - before
            assertTrue(asked > 0)
            assertEquals(emptyList(), BodyCheck.findingsSince(result, listOf(body), fit))
            val block = Body(result.faces.take(stock.faces.size))
            assertEquals(4.0 * 3.0 * (2.0 + distance), block.properties.volume, fit.linear * stock.properties.area)
            others.forEach { face -> assertSame(face, result.faceCalled(face.name)) }
            return asked
        }
        assertEquals(work(10), work(1_000))
    }

    private fun assertSameFace(expected: Face, actual: Face) {
        assertEquals(expected.name, actual.name)
        assertEquals(expected.origins, actual.origins)
        assertEquals(expected.surface, actual.surface)
        assertEquals(expected.forward, actual.forward)
        fun paths(face: Face) = face.loops.map { loop ->
            loop.coedges.map { use -> listOf(use.startVertex.position, use.edge.midpoint, use.endVertex.position) }
        }
        assertEquals(paths(expected), paths(actual))
    }
}
