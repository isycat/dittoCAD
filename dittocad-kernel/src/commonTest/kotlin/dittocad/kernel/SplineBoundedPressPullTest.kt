package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Prisms
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.conicArc
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val EXACT = 1e-6

/**
 * Pressing, pulling and extruding from a flat face whose edges are curves other than lines and circular arcs: a
 * B-spline side, an elliptical hole, the floor of a shell inside such an outline (report 634). The face's region is
 * swept as it is, its edges carried as B-splines in its plane.
 */
class SplineBoundedPressPullTest {
    // A plate 40 wide, its far side a cubic bulging out, with an elliptical hole 12 by 6 across.
    private val bulge = BSplineCurve(
        3,
        listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
        listOf(Vec3(40.0, 30.0, 0.0), Vec3(28.0, 38.0, 0.0), Vec3(12.0, 34.0, 0.0), Vec3(0.0, 30.0, 0.0)),
    )
    private val hole = ProfileLoop.Path(
        Vec2(26.0, 15.0),
        listOf(
            Segment.CurveTo(Vec2(14.0, 15.0), conicArc(Vec3(20.0, 15.0, 0.0), Vec3(6.0, 0.0, 0.0), Vec3(0.0, 3.0, 0.0), 0.0, PI)),
            Segment.CurveTo(Vec2(26.0, 15.0), conicArc(Vec3(20.0, 15.0, 0.0), Vec3(6.0, 0.0, 0.0), Vec3(0.0, 3.0, 0.0), PI, 2 * PI)),
        ),
    ).let { if (it.isCounterclockwise) it.reversed() else it }
    private val outline = ProfileLoop.Path(
        Vec2(0.0, 0.0),
        listOf(
            Segment.LineTo(Vec2(40.0, 0.0)),
            Segment.LineTo(Vec2(40.0, 30.0)),
            Segment.CurveTo(Vec2(0.0, 30.0), bulge),
            Segment.LineTo(Vec2(0.0, 0.0)),
        ),
    )
    private val plate = Solids.extrude(Profile(outline, listOf(hole)), Frame.WORLD, 5.0, "plate").orThrow()
    private val volume = MassProperties.of(plate).volume

    private fun flatAt(body: Body, z: Double, up: Boolean): Face = body.faces.single { face ->
        (face.surface as? Plane)?.let { plane ->
            val normal = if (face.forward) plane.frame.z else -plane.frame.z
            abs(plane.frame.origin.z - z) < 1e-9 && (normal.z > 0.0) == up && abs(normal.z) > 1 - 1e-9
        } == true
    }

    @Test
    fun aTopWithASplineSideAndAnEllipticalHolePullsAndPresses() {
        val top = flatAt(plate, 5.0, up = true)
        assertTrue(top.edges.any { it.curve !is Line && it.curve !is Circle }, "the top has edges of other kinds: ${top.edges}")
        val pulled = Prisms.of(top, 3.0, "pulled").orThrow()
        assertTrue(
            abs(MassProperties.of(pulled).volume - volume * 3.0 / 5.0) <= volume * EXACT,
            "pulled 3: ${MassProperties.of(pulled).volume}",
        )
        val raised = Shells.moveFace(plate, top.name, 3.0).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(raised).map { it.message })
        assertTrue(
            abs(MassProperties.of(raised).volume - volume * 8.0 / 5.0) <= volume * EXACT,
            "raised 3: ${MassProperties.of(raised).volume}",
        )
        val pressed = Shells.moveFace(plate, top.name, -2.0).orThrow()
        assertTrue(
            abs(MassProperties.of(pressed).volume - volume * 3.0 / 5.0) <= volume * EXACT,
            "pressed 2: ${MassProperties.of(pressed).volume}",
        )
        val (frame, profile) = Prisms.outline(top).orThrow()
        val extruded = Prisms.of(frame, profile, 4.0, "extruded").orThrow()
        assertTrue(
            abs(MassProperties.of(extruded).volume - volume * 4.0 / 5.0) <= volume * EXACT,
            "extruded 4: ${MassProperties.of(extruded).volume}",
        )
    }

    /**
     * The floor of a pocket the plate's outline cuts 6 deep into a block, as a shell's floor inside such an outline: it
     * pulls up and presses down, and comes back as it was.
     */
    @Test
    fun aPocketsFloorInsideASplineOutlinePullsAndPresses() {
        val block = Solids.box(Vec3(60.0, 60.0, 10.0), "block", Frame.WORLD.copy(origin = Vec3(-10.0, -10.0, 0.0))).orThrow()
        val pocket = Solids.extrude(Profile(outline), Frame.WORLD.copy(origin = Vec3(0.0, 0.0, 4.0)), 10.0, "pocket").orThrow()
        val cut = Booleans.subtract(block, pocket).orThrow()
        val floor = flatAt(cut, 4.0, up = true)
        val before = MassProperties.of(cut).volume
        val prism = MassProperties.of(Prisms.of(floor, 2.0, "floor").orThrow()).volume
        val up = Shells.moveFace(cut, floor.name, 2.0).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(up).map { it.message })
        assertTrue(abs(MassProperties.of(up).volume - (before + prism)) <= before * EXACT, "floor up 2: ${MassProperties.of(up).volume}")
        val down = Shells.moveFace(up, floor.name, -2.0).orThrow()
        assertTrue(abs(MassProperties.of(down).volume - before) <= before * EXACT, "floor back down: ${MassProperties.of(down).volume}")
    }

    /** A plate cut through by a leaning cylinder: the hole's rims on its flat faces are ellipses, and the top still pulls. */
    @Test
    fun aTopWithAnEllipseCutThroughItPulls() {
        val box = Solids.box(Vec3(40.0, 30.0, 5.0), "box").orThrow()
        val lean = PI / 6
        val axis = Vec3(sin(lean), 0.0, cos(lean))
        val drill = Solids.cylinder(4.0, 40.0, "drill", Frame.fromZ(Vec3(20.0, 15.0, 2.5) - axis * 20.0, axis)).orThrow()
        val drilled = Booleans.subtract(box, drill).orThrow()
        val top = flatAt(drilled, 5.0, up = true)
        val area = MassProperties.of(drilled).volume / 5.0
        val pulled = Prisms.of(top, 2.0, "pulled").orThrow()
        assertTrue(
            abs(MassProperties.of(pulled).volume - area * 2.0) <= area * 1e-4,
            "pulled 2: ${MassProperties.of(pulled).volume}, ${area * 2.0}",
        )
    }
}
