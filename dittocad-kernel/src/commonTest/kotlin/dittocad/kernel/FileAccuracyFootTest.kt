package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.readTo
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Decision 10: a file's edges lie off their faces by up to the accuracy the file states its solid to, and a point of
 * one found beside the last point along the edge is trusted that near: the whole surface is searched only past it.
 * The magnet door's edges lie 1 to 10 µm off its walls, in a file stating 10 µm: each of its 366 points past a micron
 * asked a search of the whole wall, which found the very point found beside the last (4e-14 mm apart at most).
 */
class FileAccuracyFootTest {
    /** [longWallPrism] with its wall [OFF] aside from its edges, read from a file stating [accuracy], or one stating none. */
    private fun looseWall(accuracy: Double?): Pair<Body, BSplineSurface> {
        val body = longWallPrism(PIECES)
        val moved = (body.faces.first { it.surface is BSplineSurface }.surface as BSplineSurface)
            .transformed(Transform.translation(Vec3(0.0, OFF, 0.0)))
        val wall = accuracy?.let(moved::readTo) ?: moved
        return Body(body.faces.map { if (it.surface is BSplineSurface) Face(wall, it.forward, it.loops, it.name) else it }) to wall
    }

    @Test
    fun anEdgeAFewMicronsOffAWallInAFileStatingThatIsFoundAlongTheWallWithoutSearchingItWhole() {
        val (loose, unread) = looseWall(null)
        val (stated, read) = looseWall(ACCURACY)
        val strays = loose.faces.associate { it.name to it.strays.values.sorted() }
        val searched = unread.searches
        val trusted = stated.faces.associate { it.name to it.strays.values.sorted() }
        assertTrue(searched > MANY, "with no accuracy stated the wall was searched whole only $searched times")
        assertTrue(read.searches <= FEW, "in a file stating ${ACCURACY * 1000} µm the wall was searched whole ${read.searches} times")
        strays.forEach { (name, off) ->
            off.zip(trusted.getValue(name)).forEach { (was, now) ->
                assertTrue(abs(was - now) <= SAME, "$name: an edge strays $now mm, $was found by searching the whole wall")
            }
        }
        assertTrue(abs(loose.properties.volume - stated.properties.volume) <= SAME * loose.properties.volume, "the volumes differ")
    }

    private companion object {
        const val PIECES = 64
        const val OFF = 0.004
        const val ACCURACY = 0.01
        const val MANY = 20L
        const val FEW = 4L
        const val SAME = 1e-9
    }
}
