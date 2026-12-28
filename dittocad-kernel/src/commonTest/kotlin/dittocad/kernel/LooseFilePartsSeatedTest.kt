package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.area
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.laidBeside
import dittocad.kernel.topology.meeting
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Parts of an assembly file seated in one another, as its screws sit in their holes: the screw's surfaces are the
 * hole's, a tenth of a micron off where the file placed them, and the plate's edges lie off its faces by up to a few
 * microns, one of them further than a file is held to. The plate is worked at the accuracy its other edges hold to,
 * at which the screw and its hole are one surface: they touch and share nothing. Worked at the model's own resolution
 * instead, the pin's cylinder crossed the hole's in two lines a tenth of a micron apart and the intersection was refused
 * as meeting itself, and the countersunk head's cone was traced cell by cell until the search was refused as too
 * intricate (an RC buggy's M3 screws in its chassis).
 */
class LooseFilePartsSeatedTest {
    @Test
    fun aLooseEdgeAwayFromAHoleCannotLeaveASectorOutOfItsWall() {
        val drilled = Booleans.subtract(box(20.0, 20.0, 10.0, name = "plate"), cylinder(PIN, 12.0, at(-1.0), "hole")).orThrow()
        val plate = loosened(drilled)
        val wall = 0.5
        val fit = Tolerance.DEFAULT
        val hollow = assertNotNull(DeMorganShell.hollow(plate, wall, emptySet(), "shell", fit))
        val inside = hollow.faces.single { face ->
            val tube = face.surface as? Cylinder
            tube != null && abs(tube.radius - PIN - wall) <= HELD
        }
        assertNear(2 * PI * (PIN + wall) * (10.0 - 2 * wall), inside.area())
        assertTrue(inside.edges.all { it.isClosed })
    }

    @Test
    fun aPinInItsHoleTouchesIt() {
        val plate = loosened(Booleans.subtract(box(20.0, 20.0, 10.0, name = "plate"), cylinder(PIN, 12.0, at(-1.0), "hole")).orThrow())
        for (off in listOf(OFF, TENTH_MICRON)) {
            assertSeated(plate, cylinder(PIN, 16.0, at(-3.0, off), "pin"), "a pin in its hole")
        }
    }

    @Test
    fun aCountersunkScrewInItsSinkTouchesIt() {
        val sink =
            turned(listOf(Vec2(6.0, 11.0), Vec2(6.0, 10.0), Vec2(3.0, 7.0), Vec2(3.0, -1.0), Vec2(0.0, -1.0), Vec2(0.0, 11.0)), 0.0, "sink")
        val plate = loosened(Booleans.subtract(box(20.0, 20.0, 10.0, name = "plate"), sink).orThrow())
        val profile = listOf(Vec2(6.0, 10.0), Vec2(3.0, 7.0), Vec2(3.0, -3.0), Vec2(0.0, -3.0), Vec2(0.0, 10.0))
        for (off in listOf(OFF, TENTH_MICRON)) {
            assertSeated(plate, turned(profile, off, "screw"), "a countersunk screw in its sink")
        }
    }

    @Test
    fun aLocalEditStillCutsTheMaterialBeyondTheBore() {
        val drilled = Booleans.subtract(box(20.0, 20.0, 10.0, name = "plate"), cylinder(PIN, 12.0, at(-1.0), "hole")).orThrow()
        val remote = loosened(box(20.0, 20.0, 10.0, Vec3(0.0, 40.0, 0.0), name = "remote"))
        val whole = Body(drilled.faces + remote.faces)
        val bore = drilled.faces.single { it.surface is Cylinder }
        val near = whole.laidBeside(listOf(bore), Tolerance.DEFAULT)
        val pin = cylinder(PIN + TENTH_MICRON, 16.0, at(-3.0), "pin")
        val cut = Booleans.intersect(near.body, pin, near.tolerance).orThrow()
        val expected = PI * TENTH_MICRON * (2 * PIN + TENTH_MICRON) * 10
        assertNear(expected, MassProperties.of(cut).volume)
        assertEquals(Tolerance.DEFAULT, Tolerance.DEFAULT.over(whole))
        assertEquals(Tolerance.DEFAULT.linear, near.tolerance.meeting(whole).linear)
        assertTrue(Tolerance.DEFAULT.meeting(whole).linear > TENTH_MICRON)
    }

    private fun assertSeated(plate: Body, part: Body, what: String) {
        assertTrue(plate.fit > LOOSEST_FIT, "the plate is loose: ${plate.fit}")
        listOf(plate to part, part to plate).forEach { (one, other) ->
            val cells = TracingWork.cells
            when (val met = Booleans.intersect(one, other)) {
                is Outcome.Done -> assertTrue(
                    met.value.isEmpty || abs(MassProperties.of(met.value).volume) <= SHARED,
                    "$what shares nothing: ${if (met.value.isEmpty) 0.0 else MassProperties.of(met.value).volume}",
                )
                is Outcome.Failed -> fail("$what refused: ${met.failure}")
            }
            assertEquals(0L, TracingWork.cells - cells)
        }
    }

    private fun at(z: Double, x: Double = 0.0) = Frame.WORLD.copy(origin = Vec3(CENTRE + x, CENTRE, z))

    /** The [path] turned about an upright axis at the plate's middle, [off] along x. */
    private fun turned(path: List<Vec2>, off: Double, name: String): Body = Solids.revolve(
        Profile(ProfileLoop.Path(path.last(), path.map(Segment::LineTo))),
        Frame(Vec3(CENTRE + off, CENTRE, 0.0), Vec3.X, Vec3.Z),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        2 * PI,
        name,
    ).orThrow()

    /**
     * [body] with two of its straight edges along y written off its faces, as a file's are: one at the bottom front
     * [HELD] off, within the loosest fit, and one at the bottom back [WRONG] off, beyond it.
     */
    private fun loosened(body: Body): Body {
        val along = { y: Double ->
            body.edges.single { e ->
                (e.curve as? Line)?.let { abs(it.direction.y) > 0.5 } == true &&
                    e.midpoint.let { abs(it.x - y) < 1e-9 && abs(it.z) < 1e-9 }
            }
        }
        val moved = mapOf(along(0.0) to Vec3(0.0, 0.0, HELD), along(20.0) to Vec3(0.0, 0.0, WRONG)).mapValues { (edge, off) ->
            val line = edge.curve as Line
            Edge(Line(line.origin + off, line.direction), edge.start, edge.end, edge.startVertex, edge.endVertex)
        }
        val retraced = { loop: Loop -> Loop(loop.coedges.map { use -> moved[use.edge]?.let { Coedge(it, use.forward) } ?: use }) }
        return Body(body.faces.map { Face(it.surface, it.forward, it.loops.map(retraced), it.name, it.origins) })
    }

    private companion object {
        const val CENTRE = 10.0
        const val PIN = 1.5

        /** How far off the hole's axis the file placed the screw's, in millimetres. */
        const val OFF = 1.2e-7
        const val TENTH_MICRON = 1e-4
        const val HELD = 6e-4
        const val WRONG = 2 * LOOSEST_FIT

        /** The most two parts that touch may be found to share: a sheet the thickness of [OFF] round the hole. */
        const val SHARED = 1e-9
    }
}
