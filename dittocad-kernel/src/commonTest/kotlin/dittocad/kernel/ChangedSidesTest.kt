package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ResizedInPlace
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A tube that bends in to a cone stands in a plate past the plate's side, and a fillet at its foot runs on from the
 * plate's floor over the rounded rim of that side and up the side. The foot's ball leaves the bend for the cone 0.41 mm
 * up: past the end of a rim of 0.25 mm, and short of the end of one of 0.5 mm. Resizing the rim from the one to the
 * other turns round which of the two the ball leaves first.
 */
class ChangedSidesTest {
    private val plate: Body = Solids.extrude(
        Profile.polygon(listOf(Vec2(-LONG, -12.0), Vec2(LONG, -12.0), Vec2(LONG, SIDE), Vec2(-LONG, SIDE))),
        Frame.WORLD,
        4.0,
        "p",
    ).orThrow()

    private val tube: Body = Solids.revolve(
        Profile.polygon(listOf(Vec2(0.0, -5.0), Vec2(8.0, -5.0), Vec2(8.0, BEND), Vec2(3.6, 6.0 + BEND), Vec2(0.0, 6.0 + BEND))),
        Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        2 * PI,
        "t",
    ).orThrow().let { sharp ->
        val corner = sharp.edges.filter { abs(it.startVertex.position.z - BEND) < NEAR && abs(it.endVertex.position.z - BEND) < NEAR }
        Blends.fillet(sharp, corner, FOOT, "b").orThrow()
    }

    private val filleted: Body = Booleans.union(plate, tube).orThrow().let { joined ->
        val rims = joined.edges.filter { edge -> named(joined, edge).containsAll(listOf("p.bottom", "p.side2")) }
        val rimmed = rims.foldIndexed(joined) { at, body, rim ->
            Blends.fillet(body, listOf(body.edges.first { it.distanceTo(rim.midpoint) < NEAR }), SMALL, "r$at").orThrow()
        }
        val foot = rimmed.edges.filter { edge ->
            named(rimmed, edge).let { on -> on.count { it.startsWith("t.") || it.startsWith("b[") } == 1 && on.any(::floor) }
        }
        Blends.fillet(rimmed, foot, FOOT, "f").orThrow()
    }

    private fun named(body: Body, edge: Edge): List<String> = body.facesOn(edge).map { it.name.value }

    private fun floor(name: String): Boolean = name == "p.bottom" || name == "p.side2" || name.startsWith("r")

    private fun resized(body: Body, from: Double, to: Double): Body {
        val rims = body.faces.filter { (it.surface as? Cylinder)?.radius == from }.mapTo(LinkedHashSet()) { it.name }
        assertEquals(2, rims.size)
        val made = ResizedInPlace.of(body, rims, to, Tolerance.DEFAULT).orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT))
        return made
    }

    /** How many of the foot's pieces lie along [body]'s cone. */
    private fun besideCone(body: Body): Int =
        body.faces.count { face -> face.surface is Pipe && beside(body, face).any { it.startsWith("t.side2") } }

    private fun beside(body: Body, face: Face): List<String> = face.edges.flatMap { named(body, it) }

    @Test
    fun theFootLeavesTheBendBeforeTheRim() {
        assertEquals(1, besideCone(filleted), "the foot along the plate's side alone")
        val wider = resized(filleted, SMALL, LARGE)
        assertEquals(3, besideCone(wider), "and along the rim either side of it")
        assertTrue(wider.faces.mapNotNull { it.surface as? Pipe }.all { abs(it.radius - FOOT) < NEAR })
    }

    @Test
    fun andAfterItAgain() {
        val back = resized(resized(filleted, SMALL, LARGE), LARGE, SMALL)
        assertEquals(1, besideCone(back))
        assertEquals(filleted.faces.map { it.name }.toSet(), back.faces.map { it.name }.toSet())
        assertEquals(MassProperties.of(filleted).volume, MassProperties.of(back).volume, 1e-6)
    }

    private companion object {
        const val LONG = 15.0
        const val SIDE = 5.8
        const val BEND = 0.15
        const val FOOT = 0.3
        const val SMALL = 0.25
        const val LARGE = 0.5
        const val NEAR = 1e-9
    }
}
