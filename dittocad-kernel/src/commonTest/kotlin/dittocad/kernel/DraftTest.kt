package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.interiorPoints
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Faces drafted for pulling from a mould, against volumes integrated over the height, slice by slice. */
class DraftTest {
    private val angle = 5 * PI / 180
    private val t = tan(angle)
    private val sides = (0..3).map { FaceName("box.side$it") }.toSet()

    /** ∫ [area] from [from] to [to], by Simpson's rule, exact for the quadratics here. */
    private fun integral(from: Double, to: Double, area: (Double) -> Double): Double =
        (to - from) / 6 * (area(from) + 4 * area((from + to) / 2) + area(to))

    @Test
    fun aBlocksSidesDraftedNarrowItAlongThePullFromTheNeutralPlane() {
        val drafted = Shells.draft(box(40.0, 30.0, 20.0), sides, angle, Frame.WORLD).orThrow()
        val expected = integral(0.0, 20.0) { z -> (40 - 2 * z * t) * (30 - 2 * z * t) }
        assertNear(expected, checkedProperties(drafted).volume, what = "narrowing from the bottom")
        val middle = Frame(Vec3(0.0, 0.0, 10.0), Vec3.X, Vec3.Y)
        val fromMiddle = Shells.draft(box(40.0, 30.0, 20.0), sides, angle, middle).orThrow()
        assertNear(
            integral(0.0, 20.0) { z -> (40 - 2 * (z - 10) * t) * (30 - 2 * (z - 10) * t) },
            checkedProperties(fromMiddle).volume,
            what = "wider below the neutral plane, narrower above",
        )
    }

    @Test
    fun aCylinderDraftedIsAConeAndAHoleDraftedWidens() {
        val post = Shells.draft(cylinder(10.0, 30.0), setOf(FaceName("cylinder.side0")), angle, Frame.WORLD).orThrow()
        assertNear(integral(0.0, 30.0) { z -> PI * (10 - z * t) * (10 - z * t) }, checkedProperties(post).volume, what = "a cone")
        val plate = Booleans.subtract(
            box(40.0, 40.0, 10.0),
            cylinder(5.0, 10.0, Frame(Vec3(20.0, 20.0, 0.0), Vec3.X, Vec3.Y), "hole"),
        ).orThrow()
        val hole = plate.faces.single { it.name.value.startsWith("hole.side") }.name
        val widened = Shells.draft(plate, setOf(hole), angle, Frame.WORLD).orThrow()
        assertNear(
            40.0 * 40.0 * 10.0 - integral(0.0, 10.0) { z -> PI * (5 + z * t) * (5 + z * t) },
            checkedProperties(widened).volume,
            what = "the hole widening upwards",
        )
    }

    @Test
    fun roundedCornersDraftWithTheSidesTheyJoin() {
        val (r, body) = 5.0 to box(40.0, 30.0, 20.0)
        val upright = (0..3).flatMap { Blends.edgesBetween(body, FaceName("box.side$it"), FaceName("box.side${(it + 1) % 4}")) }
        val rounded = Blends.fillet(body, upright, r, "f").orThrow()
        val walls = rounded.faces.map { it.name }.filter { it in sides || it.value.startsWith("f") }.toSet()
        val drafted = Shells.draft(rounded, walls, angle, Frame.WORLD).orThrow()
        // Each slice is the rounded rectangle moved in by z tan α all round: its corners' radius shrinks by as much.
        val slice = { z: Double -> (z * t).let { d -> (40 - 2 * d) * (30 - 2 * d) - (4 - PI) * (r - d) * (r - d) } }
        assertNear(integral(0.0, 20.0, slice), checkedProperties(drafted).volume, relative = 1e-8, what = "rounded corners drafted")
    }

    /**
     * Report 396a: a fillet picked on one straight edge between a top and a drafted side, which runs on smoothly into the
     * cone of a drafted rounded corner. It follows the whole rim round the top, as picking every edge of it would, and
     * the result is valid. Picked alone, without its chain, it ends on the cone it runs on into, valid too.
     */
    @Test
    fun aFilletOnADraftedRimFollowsItRoundTheCorners() {
        val (r, body) = 5.0 to box(40.0, 30.0, 20.0)
        val upright = (0..3).flatMap { Blends.edgesBetween(body, FaceName("box.side$it"), FaceName("box.side${(it + 1) % 4}")) }
        val rounded = Blends.fillet(body, upright, r, "f").orThrow()
        val walls = rounded.faces.map { it.name }.filter { it in sides || it.value.startsWith("f") }.toSet()
        val drafted = Shells.draft(rounded, walls, 3 * PI / 180, Frame.WORLD).orThrow()
        val rim = checkNotNull(drafted.faceNamed(FaceName("box.top"))).edges
        assertEquals(8, rim.size, "four lines and four arcs round the top")
        val side = Blends.edgesBetween(drafted, FaceName("box.top"), FaceName("box.side0"))
        val alone = checkedProperties(Blends.fillet(drafted, side, 0.5, "t").orThrow()).volume
        val picked = Blends.fillet(drafted, side, 0.5, "t", chain = true).orThrow()
        val all = Blends.fillet(drafted, rim, 0.5, "t").orThrow()
        assertNear(checkedProperties(all).volume, checkedProperties(picked).volume, what = "one edge picked or the whole rim")
        assertTrue(checkedProperties(picked).volume < alone, "the rim takes more than its one edge")
        assertEquals(8, picked.faces.count { it.name.value.startsWith("t") }, "a fillet face along each edge of the rim")
    }

    /** A chamfer drafted about the top it ends on stands at the angle to the pull, whatever angle it was cut at. */
    @Test
    fun aSlantedFaceDraftedStandsAtTheAngleToThePull() {
        val body = box(40.0, 30.0, 20.0)
        val edge = Blends.edgesBetween(body, FaceName("box.top"), FaceName("box.side0")).single()
        val chamfered = Blends.chamfer(body, listOf(edge), 1.0, "c").orThrow()
        val chamfer = chamfered.faces.single { it.name.value.startsWith("c") }
        val drafted = Shells.draft(chamfered, setOf(chamfer.name), angle, Frame(Vec3(0.0, 0.0, 20.0), Vec3.X, Vec3.Y)).orThrow()
        // From the line it keeps on the top the face falls 1/tan α before it has gone the chamfer's 1 mm out to the side.
        val length = edge.startVertex.position.distanceTo(edge.endVertex.position)
        assertNear(40.0 * 30.0 * 20.0 - length * (1.0 / t) / 2, checkedProperties(drafted).volume, what = "a chamfer set at the angle")
        val normal = checkNotNull(drafted.faceNamed(chamfer.name)).let { it.normalAt(it.interiorPoints().first()) }
        assertNear(sin(angle), normal dot Vec3.Z, what = "its normal leans the angle towards the pull")
    }

    /** A chamfer's cone about the pull, drafted about the flat end it rings, is the cone of the draft's own angle. */
    @Test
    fun aConeAboutThePullDraftedTakesTheDraftsAngle() {
        val post = cylinder(10.0, 30.0)
        val top = post.faces.filter { it.surface is Plane }.maxBy { it.bounds.center.z }
        val side = post.faces.single { it.surface is Cylinder }
        val chamfered = Blends.chamfer(post, Blends.edgesBetween(post, top.name, side.name), 1.0, "c").orThrow()
        val chamfer = chamfered.faces.filter { it.surface is Cone }.map { it.name }.toSet()
        val drafted = Shells.draft(chamfered, chamfer, angle, Frame(Vec3(0.0, 0.0, 30.0), Vec3.X, Vec3.Y)).orThrow()
        val fall = 1.0 / t
        assertNear(
            PI * 100.0 * (30.0 - fall) + PI * fall / 3 * (100.0 + 90.0 + 81.0),
            checkedProperties(drafted).volume,
            what = "a cone from the end's circle out to the wall",
        )
    }

    /**
     * A fillet drafted about the side it runs smoothly into crosses that side's plane on one line, and goes flat through
     * it. The other side it ran into stays as it was, a wall standing where the fillet ended.
     */
    @Test
    fun aRoundLyingAlongTheNeutralPlaneGoesFlat() {
        val (r, steep) = 5.0 to PI / 3
        val body = box(40.0, 30.0, 20.0)
        val rounded = Blends.fillet(body, Blends.edgesBetween(body, FaceName("box.side0"), FaceName("box.side1")), r, "f").orThrow()
        val side = checkNotNull(rounded.faceNamed(FaceName("box.side0")))
        val on = side.interiorPoints().first()
        val round = rounded.faces.single { it.surface is Cylinder }
        val drafted = Shells.draft(rounded, setOf(round.name), steep, Frame.fromZ(on, side.normalAt(on))).orThrow()
        val left = 40.0 * 30.0 * 20.0 - 20.0 * (r * r - r * r * tan(steep) / 2)
        assertNear(left, checkedProperties(drafted).volume, what = "the corner cut flat")
        assertIs<Plane>(checkNotNull(drafted.faceNamed(round.name)).surface)
    }

    /** A ball's band between two flat cuts, drafted about the lower, is the cone through the circle it is cut on there. */
    @Test
    fun aBallDraftedIsTheConeThroughItsCircleInTheNeutralPlane() {
        val ball = Solids.revolve(
            Profile(
                ProfileLoop.Path(
                    Vec2(0.0, -10.0),
                    listOf(Segment.ArcTo(Vec2(0.0, 10.0), Vec2(0.0, 0.0), true), Segment.LineTo(Vec2(0.0, -10.0))),
                ),
            ),
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "ball",
        ).orThrow()
        val band = Booleans.intersect(ball, box(40.0, 40.0, 5.0, Vec3(-20.0, -20.0, 0.0), "slab")).orThrow()
        val round = band.faces.single { it.surface is Sphere }
        val drafted = Shells.draft(band, setOf(round.name), angle, Frame.WORLD).orThrow()
        val narrow = 10.0 - 5.0 * t
        assertNear(PI * 5.0 / 3 * (100.0 + 10.0 * narrow + narrow * narrow), checkedProperties(drafted).volume, what = "a cone's band")
        assertIs<Cone>(checkNotNull(drafted.faceNamed(round.name)).surface)
    }

    @Test
    fun aFaceLyingAlongTheNeutralPlaneCannotBeDrafted() {
        val failed = assertIs<Outcome.Failed>(Shells.draft(box(40.0, 30.0, 20.0), setOf(FaceName("box.top")), angle, Frame.WORLD))
        assertEquals(FailureKind.INVALID_INPUT, failed.failure.kind, failed.failure.message)
    }

    /** Drafting a planar face pierced by a perpendicular circular bore keeps the bore cylindrical without shearing it. */
    @Test
    fun aDraftedPlanarFaceWithAPerpendicularCircularHoleKeepsTheHoleCylindrical() {
        val block = box(40.0, 30.0, 20.0)
        val hole = cylinder(4.0, 36.0, Frame(Vec3(20.0, -3.0, 10.0), Vec3.X, -Vec3.Z), "bore")
        val pierced = Booleans.subtract(block, hole).orThrow()
        val topEdge = Blends.edgesBetween(pierced, FaceName("box.top"), FaceName("box.side0")).single()
        val stepped = Blends.chamfer(pierced, listOf(topEdge), 2.0, "ch").orThrow()
        val drafted = Shells.draft(stepped, setOf(FaceName("box.side0")), angle, Frame.WORLD).orThrow()
        assertTrue(checkedProperties(drafted).volume > 0.0)
        assertTrue(drafted.faces.any { it.surface is Cylinder }, "perpendicular circular hole should stay a cylinder")
        val oldEdges = stepped.edges.toSet()
        val fof = drafted.facesOf
        val newCreases = drafted.edges.mapNotNull { edge ->
            if (edge in oldEdges) return@mapNotNull null
            val faces = fof[edge].orEmpty()
            if (faces.size != 2) return@mapNotNull null
            val p = edge.midpoint
            val deg = acos((faces[0].normalAt(p) dot faces[1].normalAt(p)).coerceIn(-1.0, 1.0)) * 180.0 / PI
            deg.takeIf { it in 0.5..10.0 }
        }
        assertEquals(emptyList(), newCreases, "drafting around a perpendicular circular bore should leave no creases")
    }
}
