package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.sharpRidge
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RidgeTest {
    private val base = box(40.0, 40.0, 5.0, Vec3(-15.0, -15.0, -5.0), "base")

    private fun post(lean: Double, slope: Double): Body {
        val top = Frame(Vec3(-15.0, -10.0, 15.0 + 10.0 * slope), Vec3.X, Vec3(0.0, 1.0, -slope).normalized())
        val roof = Solids.box(Vec3(40.0, 40.0, 20.0), "roof", top).orThrow()
        val frame = Frame(Vec3(0.0, 0.0, -3.0), Vec3.X, Vec3(0.0, 1.0, -lean).normalized())
        val pad = Solids.box(Vec3(10.0, 10.0, 22.0), "pad", frame).orThrow()
        val upright = pad.edges.single { edge ->
            val ends = listOf(edge.startVertex.position, edge.endVertex.position)
            frame.origin in ends && ends.any { it.z > 10.0 }
        }
        val round = Blends.fillet(pad, listOf(upright), 1.0, "corner").orThrow()
        val joined = Booleans.union(Booleans.union(base, round).orThrow(), roof).orThrow()
        return listOf("base.top", "roof.bottom").fold(joined) { body, wall ->
            val edges = body.edges.filter { edge ->
                val names = body.facesOn(edge).map { it.name.value }
                names.any { it.startsWith(wall) } &&
                    names.any { it.startsWith("corner") || it.startsWith("pad.side0") || it.startsWith("pad.side3") }
            }
            Blends.fillet(body, edges, 1.0, "foot$wall").orThrow()
        }
    }

    private fun remove(lean: Double, count: Int): Long {
        val rounded = post(lean, 8.0 / 15.0)
        val corner = rounded.faces.single { it.name.value.startsWith("corner") }
        val sides = rounded.facesBeside(corner).filter { it.surface is Plane }.map { it.name }
        val others = List(count) { box(1.0, 1.0, 1.0, Vec3(40.0 + it * 2.0, 0.0, 0.0), "other$it") }
        val body = Body(rounded.faces + others.flatMap { it.faces })
        val before = RoundWork.ridgeEnds
        val made = Rounds.remove(body, setOf(corner.name)).orThrow()
        val work = RoundWork.ridgeEnds - before
        val result = if (count == 0) checkedProperties(made) else made.properties
        assertTrue(result.volume > body.properties.volume)
        assertEquals(body.faces.size - 1, made.faces.size)
        assertNull(made.faceOfName(corner.name))
        val ridge = made.edges.single { edge -> made.facesOn(edge).map { it.name }.toSet() == sides.toSet() }
        val line = ridge.curve as Line
        val rolls = made.faces.filter { it.surface is Pipe }
        assertEquals(2, rolls.size)
        rolls.forEach { roll ->
            val pipe = roll.surface as Pipe
            val rail = roll.edges.single { it.curve is Line }
            val p = rail.midpoint
            assertNear(0.0, line.point(line.parameter(p)).distanceTo(p))
            val centre = pipe.spine.point(pipe.spine.parameter(p))
            assertNear(1.0, centre.distanceTo(p))
            assertNear(1.0, abs(pipe.reference.signedDistance(centre)))
        }
        return work
    }

    @Test
    fun bothRoundsRollOnTheNewSharpEdge() {
        remove(0.2, 0)
        remove(0.25, 0)
    }

    @Test
    fun onlyFourRunsMeetTheEndsOfTheRidge() {
        assertEquals(4L, remove(0.2, 10))
        assertEquals(4L, remove(0.2, 1000))
    }

    @Test
    fun aRollThatFoldsAtTheTopIsNotUsed() {
        val body = post(0.25, 0.0)
        val corner = body.faces.single { it.name.value.startsWith("corner") }
        assertNull(body.sharpRidge(setOf(corner.name), Tolerance.DEFAULT))
    }
}
