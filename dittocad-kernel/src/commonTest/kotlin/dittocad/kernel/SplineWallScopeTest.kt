package dittocad.kernel

import dittocad.kernel.boolean.withWallsRunOnBeside
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame

class SplineWallScopeTest {
    private val fit = Tolerance.DEFAULT

    private class Reads(private val faces: List<Face>) : AbstractList<Face>() {
        var count = 0
            private set
        override val size: Int get() = faces.size

        override fun get(index: Int): Face {
            count++
            return faces[index]
        }
    }

    private fun written(face: Face): Face {
        val surface = face.surface as Plane
        val corners = face.edges.map { surface.parameters(it.startVertex.position) } +
            face.edges.map { surface.parameters(it.endVertex.position) }
        val u = listOf(corners.minOf { it.x }, corners.maxOf { it.x })
        val v = listOf(corners.minOf { it.y }, corners.maxOf { it.y })
        val knots = listOf(0.0, 0.0, 1.0, 1.0)
        val rows = u.map { x -> v.map { y -> surface.frame.origin + surface.frame.x * x + surface.frame.y * y } }
        return Face(BSplineSurface(1, 1, knots, knots, rows), face.forward, face.loops, face.name, face.origins)
    }

    @Test
    fun aWallAcrossTheApexRunsOnWithThePickedWallAndItsNeighbours() {
        val pyramid = Solids.loft(
            listOf(LoftSection.Planar(Profile.rectangle(4.0, 4.0), Frame.WORLD), LoftSection.Point(Vec3(2.0, 2.0, 2.0))),
            "pyramid",
        ).orThrow()
        val walls = pyramid.faces.map(::written)
        val picked = walls.first { it.edges.size == 3 }
        val across = walls.single { face -> face.edges.none { it in picked.edges } }
        val far = box(1.0, 1.0, 1.0, Vec3.X * 8.0, "far").faces.map(::written)
        val stock = Body(walls + far)
        val made = stock.withWallsRunOnBeside(picked.name, fit, 1.0)
        assertEquals(stock.faces.map { it.name }, made.faces.map { it.name })
        assertNotSame(across, made.faceCalled(across.name))
        for (face in walls) {
            val actual = checkNotNull(made.faceCalled(face.name))
            assertEquals((face.surface as BSplineSurface).runOnPastBorders(1.0, fit), actual.surface)
            assertSame(face.loops, actual.loops)
            assertEquals(face.origins, actual.origins)
            assertEquals(face.forward, actual.forward)
        }
        far.forEach { assertSame(it, made.faceCalled(it.name)) }
    }

    @Test
    fun aFreshReachDoesNotReadTheRestOfAnIndexedBody() {
        for (count in listOf(10, 1000)) {
            val block = box(4.0, 4.0, 4.0)
            val picked = block.faces.first()
            val wall = block.faces.first { face -> face !== picked && face.edges.any { it in picked.edges } }
            val local = block.faces.map { if (it === wall) written(it) else it }
            val others = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (10.0 + 2.0 * i), "other$i") }
            val faces = Reads(local + others.flatMap { it.faces })
            val stock = Body(faces)
            val first = stock.withWallsRunOnBeside(picked.name, fit, 1.0)
            val before = faces.count
            val second = stock.withWallsRunOnBeside(picked.name, fit, 2.0)
            assertEquals(0, faces.count - before)
            assertNotSame(first.faceCalled(wall.name), second.faceCalled(wall.name))
            assertSame(picked, second.faceCalled(picked.name))
            assertSame(others.last().faces.last(), second.faces.last())
        }
    }
}
