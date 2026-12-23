package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.written
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A face on a surface that closes on itself bounds a band between two rings. Left one ring it bounds nothing, and is
 * found, whichever surface it lies on and whichever way round it the ring runs; on a dome one ring is enough.
 */
class RingLeftAloneTest {
    private val torus = Torus(Frame.WORLD, MAJOR, MINOR)
    private val spine = Circle(Frame.WORLD, MAJOR)

    private fun ring(circle: Circle, forward: Boolean): Loop = Vertex(circle.point(0.0)).let { at ->
        Loop(listOf(Coedge(Edge(circle, 0.0, 2 * PI, at, at), forward)))
    }

    /** The ring round the axis at height [z] on the outside of the tube. */
    private fun roundTheAxis(z: Double, forward: Boolean) =
        ring(Circle(Frame.WORLD.copy(origin = Vec3(0.0, 0.0, z)), MAJOR + sqrt(MINOR * MINOR - z * z)), forward)

    /** The ring round the tube where it stands across x, or across y. */
    private fun roundTheTube(acrossX: Boolean, forward: Boolean): Loop {
        val out = if (acrossX) Vec3.X else Vec3.Y
        return ring(Circle(Frame(out * MAJOR, out, Vec3.Z), MINOR), forward)
    }

    /** Whether the check finds the face [loops] bound, or it is no face the check can take apart, as with one ring round a torus's tube. */
    private fun found(surface: Surface, loops: List<Loop>): Boolean =
        outcomeOf { BodyCheck.findings(Body(listOf(Face(surface, true, loops, FaceName("band"))))) }.orNull()
            ?.any { "bounds no area" in it.message } != false

    /** Whether the check finds the band of [one] and [other], drawn the way it bounds the least, and [one] and [other] alone. */
    private fun asked(surface: Surface, one: (Boolean) -> Loop, other: (Boolean) -> Loop): List<Boolean> = listOf(
        listOf(true, false).all { found(surface, listOf(one(it), other(!it))) },
        found(surface, listOf(one(true))),
        found(surface, listOf(one(false))),
        found(surface, listOf(other(true))),
    )

    private val onlyAlone = listOf(false, true, true, true)

    private val around = { z: Double -> { forward: Boolean -> roundTheAxis(z, forward) } }
    private val across = { x: Boolean -> { forward: Boolean -> roundTheTube(x, forward) } }

    @Test
    fun aRingRoundTheAxisOfATorus() = assertEquals(onlyAlone, asked(torus, around(LOW), around(-LOW)))

    @Test
    fun aRingRoundATorussTube() = assertEquals(onlyAlone, asked(torus, across(true), across(false)))

    @Test
    fun aRingOnAPipe() {
        val pipe = Pipe(spine, MINOR, Plane(Frame(Vec3(0.0, 0.0, MINOR), Vec3.X, Vec3.Y)), 0.0)
        assertEquals(onlyAlone, asked(pipe, around(LOW), around(-LOW)), "along the spine")
        assertEquals(onlyAlone, asked(pipe, across(true), across(false)), "round the tube")
    }

    @Test
    fun aRingOnABSplineSurface() =
        assertEquals(onlyAlone, asked(torus.written(Vec3(MAJOR + MINOR, 0.0, 0.0), true), around(LOW), around(-LOW)))

    @Test
    fun oneRingIsEnoughForADome() {
        val dome = Sphere(Frame.WORLD, MAJOR)
        assertEquals(listOf(false, false), listOf(true, false).map { found(dome, listOf(ring(spine, it))) })
    }

    private companion object {
        const val MAJOR = 5.0
        const val MINOR = 1.0
        const val LOW = 0.5
    }
}
