package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A half round bead along a plate, a small fillet along each side of its foot (the electronics holder of the buggy). The
 * bead is no fillet: moved, or given another radius, its middle stays, its face moves parallel, and the foot fillets go
 * out with it at their own size.
 */
class BeadBetweenFootFilletsMoveTest {
    @Test
    fun theFootFilletsGoOutWithTheBead() {
        val body = beaded(BEAD)
        val bead = body.beadOf(BEAD)
        listOf(0.5, 0.2, -0.3).forEach { distance ->
            val moved = Shells.moveFace(body, bead, distance).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "the bead moved $distance: the check")
            assertEquals(body.faces.map { it.name }.toSet(), moved.faces.map { it.name }.toSet(), "the bead moved $distance: its faces")
            assertNear(
                beaded(BEAD + distance).properties.volume,
                moved.properties.volume,
                1e-9,
                "the bead moved $distance, beside one made so:",
            )
        }
    }

    @Test
    fun theBeadsBallEndsGoOutWithIt() {
        val body = capsuled(BEAD, LONG)
        listOf(0.2, -0.3).forEach { distance ->
            val moved = Shells.moveFace(body, body.beadOf(BEAD), distance).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "the bead moved $distance: the check")
            assertEquals(body.faces.map { it.name }.toSet(), moved.faces.map { it.name }.toSet(), "the bead moved $distance: its faces")
            val afresh = capsuled(BEAD + distance, LONG).properties.volume
            assertNear(afresh, moved.properties.volume, 1e-9, "the bead moved $distance, beside one made so:")
        }
    }

    @Test
    fun aBeadThatReachesPastThePlatesEdgeEndsFlushWithIt() {
        val out = 0.5
        val moved = capsuled(BEAD, SHORT).let { Shells.moveFace(it, it.beadOf(BEAD), out).orThrow() }
        assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "the check")
        // The bead made so on a plate long enough for it, cut off where the short plate ends.
        val long = capsuled(BEAD + out, LONG)
        val slab = Solids.box(
            Vec3(SHORT, 2 * HALF, 2 * THICK + 2 * BEAD),
            "slab",
            Frame(Vec3(-SHORT / 2, -HALF, -2 * THICK), Vec3.X, Vec3.Y),
        ).orThrow()
        val cut = Booleans.intersect(long, slab).orThrow()
        assertNear(cut.properties.volume, moved.properties.volume, 1e-7, "the bead cut off at the plate's ends:")
        assertEquals(cut.faces.size, moved.faces.size, "its faces: no wall between the bead and its fillets")
    }

    private fun Body.beadOf(radius: Double) =
        faces.single { (it.surface as? Cylinder)?.radius?.let { r -> abs(r - radius) < 1e-9 } == true }.name

    /** A plate [length] long with a bead of radius [bead] and straight length [STRAIGHT], a quarter ball at each end, its foot rounded [FOOT]. */
    private fun capsuled(bead: Double, length: Double): Body {
        val plate = Solids.box(Vec3(length, 2 * HALF, THICK), "plate", Frame(Vec3(-length / 2, -HALF, -THICK), Vec3.X, Vec3.Y)).orThrow()
        val half = STRAIGHT / 2
        val outline = ProfileLoop.Path(
            Vec2(-half - bead, 0.0),
            listOf(
                Segment.LineTo(Vec2(half + bead, 0.0)),
                Segment.ArcTo(Vec2(half, bead), Vec2(half, 0.0), true),
                Segment.LineTo(Vec2(-half, bead)),
                Segment.ArcTo(Vec2(-half - bead, 0.0), Vec2(-half, 0.0), true),
            ),
        )
        // Turned half round about its own length, from the plate on one side over to the other.
        val capsule = Solids.revolve(
            Profile(outline),
            Frame(Vec3(0.0, 0.0, 0.0), Vec3.X, Vec3.Y),
            Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)),
            PI,
            "bead",
        ).orThrow()
        val body = Booleans.union(plate, capsule).orThrow()
        val foot = body.edges.filter { edge ->
            body.facesOn(edge).let { on ->
                on.any { it.surface is Plane } &&
                    on.any { it.surface !is Plane }
            }
        }
        assertEquals(4, foot.size, "the edges at the bead's foot")
        return Blends.fillet(body, foot, FOOT, "foot").orThrow()
    }

    /** The plate with its bead of radius [bead], its foot rounded [FOOT] along both sides. */
    private fun beaded(bead: Double): Body {
        val path = ProfileLoop.Path(
            Vec2(-HALF, -THICK),
            listOf(
                Segment.LineTo(Vec2(HALF, -THICK)),
                Segment.LineTo(Vec2(HALF, 0.0)),
                Segment.LineTo(Vec2(bead, 0.0)),
                Segment.ArcTo(Vec2(-bead, 0.0), Vec2(0.0, 0.0), true),
                Segment.LineTo(Vec2(-HALF, 0.0)),
                Segment.LineTo(Vec2(-HALF, -THICK)),
            ),
        )
        val body = Solids.extrude(Profile(path), Frame(Vec3(0.0, 0.0, 0.0), Vec3.Y, Vec3.Z), LONG, "a").orThrow()
        val foot = body.edges.filter { edge ->
            edge.curve is Line && abs(edge.midpoint.z) < 1e-9 && abs(abs(edge.midpoint.y) - bead) < 1e-9
        }
        assertEquals(2, foot.size, "the edges at the bead's foot")
        return Blends.fillet(body, foot, FOOT, "foot").orThrow()
    }

    private companion object {
        const val BEAD = 1.0
        const val FOOT = 0.2
        const val HALF = 3.0
        const val THICK = 2.0
        const val LONG = 126.0
        const val STRAIGHT = 20.0

        /** So long that the bead's ends lie [BEAD] and half as much again from the plate's: room for it, none for one 0.5 wider with its fillet. */
        const val SHORT = STRAIGHT + 3.0
    }
}
