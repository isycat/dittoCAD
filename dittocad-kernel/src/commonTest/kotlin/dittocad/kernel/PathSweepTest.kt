package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.PathPiece
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.Splits
import dittocad.kernel.construct.SweepPath
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Profiles carried along paths of lines and arcs, each against Pappus: along a line a profile sweeps its area times the
 * length, round a bend its area times the turn times its centroid's distance from the bend's axis, and its sides the
 * same of its outline's length and centroid.
 */
class PathSweepTest {
    private val quarter = PI / 2

    /** Up 30, a quarter bend of radius 20 towards +x about +y, then 30 along +x. */
    private val elbow = SweepPath(
        Vec3.ZERO,
        listOf(
            PathPiece.LineTo(Vec3(0.0, 0.0, 30.0)),
            PathPiece.ArcTo(Vec3(20.0, 0.0, 50.0), Vec3(20.0, 0.0, 30.0), Vec3.Y),
            PathPiece.LineTo(Vec3(50.0, 0.0, 50.0)),
        ),
    )

    private fun swept(profile: Profile, path: SweepPath): Body = Solids.sweep(profile, Frame.WORLD, path, "s").orThrow()

    private fun refusal(profile: Profile, path: SweepPath): FailureKind =
        assertIs<Outcome.Failed>(Solids.sweep(profile, Frame.WORLD, path, "s")).failure.kind

    private fun meshVolume(body: Body): Double = Tessellator(chordTolerance = 0.001).mesh(body).orThrow().faces.sumOf { face ->
        (face.triangles.indices step 3).sumOf { t ->
            val (p, q, w) = (0..2).map { face.positions[face.triangles[t + it]] }
            (p dot (q cross w)) / 6
        }
    }

    /** Drawn within a thousandth of a millimetre of the surface, the mesh's volume is within that much of the solid's skin. */
    private fun assertMeshAgrees(body: Body) {
        val exact = checkedProperties(body)
        val mesh = meshVolume(body)
        assertTrue(abs(mesh - exact.volume) <= exact.area * 0.001, "mesh volume $mesh against ${exact.volume}")
    }

    /**
     * Report 275: a sweep along part of its path. A circle carried a portion of the elbow sweeps its area along that
     * much of the path's length, wherever the portion ends: on the first line, halfway round the bend, on the last
     * line; the whole of it at 1.
     */
    @Test
    fun aSweepAlongAPortionOfItsPathStopsThatFarAlongItsLength() {
        val radius = 3.0
        val length = 30.0 + 20.0 * quarter + 30.0
        assertNear(length, elbow.length, what = "the elbow's length")
        assertEquals(elbow, elbow.upTo(1.0))
        listOf(0.25, 0.5, 0.9).forEach { portion ->
            val part = elbow.upTo(portion)
            assertNear(length * portion, part.length, what = "the length of $portion of the path")
            val pipe = swept(Profile.circle(radius), part)
            assertNear(PI * radius * radius * length * portion, checkedProperties(pipe).volume, what = "$portion of the pipe")
            assertMeshAgrees(pipe)
        }
        // Halfway along the elbow is halfway round its bend: the path ends there, on the bend's bisector.
        assertNear(Vec3(20.0 - 20.0 * cos(quarter / 2), 0.0, 30.0 + 20.0 * sin(quarter / 2)), elbow.upTo(0.5).pieces.last().end)
    }

    @Test
    fun aCircleAlongALineABendAndALineIsTwoCylindersAndAQuarterTorus() {
        val radius = 3.0
        val pipe = swept(Profile.circle(radius), elbow)
        val section = PI * radius * radius
        val length = 30.0 + 20.0 * quarter + 30.0
        // The bend's centroid lies (R² + r²/4)/R · sin(θ/2)/(θ/2) from its axis, along its bisector.
        val out = (400.0 + radius * radius / 4) / 20.0 * sin(quarter / 2) / (quarter / 2)
        val bend = Vec3(20.0, 0.0, 30.0) + Vec3(-1.0, 0.0, 1.0) * (out / sqrt(2.0))
        val centroid = (Vec3(0.0, 0.0, 15.0) * 30.0 + bend * (20.0 * quarter) + Vec3(35.0, 0.0, 50.0) * 30.0) / length
        assertSolid(pipe, section * length, 2 * PI * radius * length + 2 * section, faces = 5, centroid = centroid)
        // The oracle's own figures, worked the same way.
        assertNear(2584.7244290365306, checkedProperties(pipe).volume, what = "oracle volume")
        assertNear(1779.6982871223033, checkedProperties(pipe).area, what = "oracle area")
        assertNear(Vec3(13.958930123810118, 0.0, 36.04106987618987), checkedProperties(pipe).centroid, what = "oracle centroid")
        // The circle's two halves are one face along each leg, answering to both halves' names.
        assertEquals(1, pipe.faces.count { it.surface is Torus })
        assertEquals(2, pipe.faces.count { it.surface is Cylinder })
        assertEquals(pipe.faceNamed(FaceName("s.side0.leg1")), pipe.faceNamed(FaceName("s.side1.leg1")))
        assertNotNull(pipe.faceNamed(FaceName("s.side0.leg1")))
        assertNotNull(pipe.faceNamed(FaceName("s.start")))
        assertMeshAgrees(pipe)
    }

    @Test
    fun aPlateWithAHoleOffThePathSweepsByItsCentroidsRoundTheBend() {
        // A 6 × 2 plate from x = -2 to 4 with a hole of radius 0.5 at (2, 0), round a bend whose axis stands at x = 20.
        val plate = Profile(Profile.rectangle(6.0, 2.0, Vec2(-2.0, -1.0)).outer, listOf(ProfileLoop.Round(Vec2(2.0, 0.0), 0.5)))
        val path = SweepPath(
            Vec3.ZERO,
            listOf(
                PathPiece.LineTo(Vec3(0.0, 0.0, 10.0)),
                PathPiece.ArcTo(Vec3(20.0, 0.0, 30.0), Vec3(20.0, 0.0, 10.0), Vec3.Y),
                PathPiece.LineTo(Vec3(25.0, 0.0, 30.0)),
            ),
        )
        val area = 12.0 - PI / 4
        val middle = (12.0 * 1.0 - PI / 4 * 2.0) / area
        val outline = 16.0 + PI
        val outlineMiddle = (16.0 * 1.0 + PI * 2.0) / outline
        val tube = swept(plate, path)
        assertSolid(
            tube,
            area * (10.0 + (20.0 - middle) * quarter + 5.0),
            outline * (10.0 + (20.0 - outlineMiddle) * quarter + 5.0) + 2 * area,
            faces = 17,
        )
        assertTrue(tube.faces.any { it.surface is Torus } && tube.faces.any { it.surface is Plane })
        assertMeshAgrees(tube)
    }

    @Test
    fun anArcCentredOnTheBendsAxisSweepsASphereAndASlantedLineACone() {
        // The bend's axis stands at x = 20; the profile's near side is an arc of radius 22 about it, 0.2 radians either way.
        val reach = 0.2
        val (low, high) = listOf(-reach, reach).map { Vec2(20.0 - 22.0 * cos(it), 22.0 * sin(it)) }
        val corners = listOf(Vec2(3.0, -4.0), Vec2(3.0, 4.0), high, low)
        val profile = Profile(
            ProfileLoop.Path(
                corners[0],
                listOf(
                    Segment.LineTo(corners[1]),
                    Segment.LineTo(high),
                    Segment.ArcTo(low, Vec2(20.0, 0.0), counterclockwise = true),
                    Segment.LineTo(corners[0]),
                ),
            ),
        )
        val path = SweepPath(Vec3.ZERO, listOf(PathPiece.ArcTo(Vec3(20.0, 0.0, 20.0), Vec3(20.0, 0.0, 0.0), Vec3.Y)))
        // The polygon by the shoelace rule, and the segment between the arc and its chord: r²(2a - sin 2a)/2, its
        // centroid 4r sin³a / (3(2a - sin 2a)) from the arc's centre.
        val edges = corners.indices.map { corners[it] to corners[(it + 1) % corners.size] }
        val polygon = edges.sumOf { (p, q) -> p cross q } / 2
        val polygonX = edges.sumOf { (p, q) -> (p.x + q.x) * (p cross q) } / (6 * polygon)
        val segment = 22.0 * 22.0 * (2 * reach - sin(2 * reach)) / 2
        val segmentX = 20.0 - 4 * 22.0 * sin(reach) * sin(reach) * sin(reach) / (3 * (2 * reach - sin(2 * reach)))
        val area = polygon + segment
        val volume = quarter * (polygon * (20.0 - polygonX) + segment * (20.0 - segmentX))
        // Each straight side sweeps its length times its midpoint's distance; the arc a zone of its sphere, turn × r × height.
        val straight = listOf(corners[0] to corners[1], corners[1] to high, low to corners[0])
            .sumOf { (p, q) -> p.distanceTo(q) * (20.0 - (p.x + q.x) / 2) }
        val sides = quarter * (straight + 22.0 * (high.y - low.y))
        val solid = swept(profile, path)
        assertSolid(solid, volume, sides + 2 * area, faces = 6)
        assertEquals(1, solid.faces.count { it.surface is Sphere })
        assertEquals(2, solid.faces.count { it.surface is Cone })
        assertMeshAgrees(solid)
    }

    @Test
    fun aPathThatLeavesItsPlaneCarriesTheProfileRoundEachBendAsItArrives() {
        // A 4 × 3 bar from (-1, -2) to (3, 1): up 10, a quarter bend of radius 8 towards +x, another of radius 6 towards +y, then 7.
        val bar = Profile.rectangle(4.0, 3.0, Vec2(-1.0, -2.0))
        val path = SweepPath(
            Vec3.ZERO,
            listOf(
                PathPiece.LineTo(Vec3(0.0, 0.0, 10.0)),
                PathPiece.ArcTo(Vec3(8.0, 0.0, 18.0), Vec3(8.0, 0.0, 10.0), Vec3.Y),
                PathPiece.ArcTo(Vec3(14.0, 6.0, 18.0), Vec3(8.0, 6.0, 18.0), Vec3.Z),
                PathPiece.LineTo(Vec3(14.0, 13.0, 18.0)),
            ),
        )
        // Round the first bend the bar's x runs towards the axis, its centroid 1 inside the path; round the second its y
        // does, its centroid half outside.
        val travel = 10.0 + (8.0 - 1.0) * quarter + (6.0 + 0.5) * quarter + 7.0
        val solid = swept(bar, path)
        assertSolid(solid, 12.0 * travel, 14.0 * travel + 2 * 12.0, faces = 18)
        assertNear(Vec3(14.0, 13.0, 18.0), solid.faceNamed(FaceName("s.end"))!!.let { (it.surface as Plane).frame.origin }, what = "end")
        assertMeshAgrees(solid)
    }

    @Test
    fun aPathThatEndsWhereItStartsClosesWithNoEnds() {
        // Up 10, half a turn of radius 5, down 10, half a turn back; the disc's centre half a millimetre inside the path.
        val disc = Profile(ProfileLoop.Round(Vec2(0.5, 0.0), 1.0))
        val track = SweepPath(
            Vec3.ZERO,
            listOf(
                PathPiece.LineTo(Vec3(0.0, 0.0, 10.0)),
                PathPiece.ArcTo(Vec3(10.0, 0.0, 10.0), Vec3(5.0, 0.0, 10.0), Vec3.Y),
                PathPiece.LineTo(Vec3(10.0, 0.0, 0.0)),
                PathPiece.ArcTo(Vec3.ZERO, Vec3(5.0, 0.0, 0.0), Vec3.Y),
            ),
        )
        val travel = 20.0 + 2 * PI * 4.5
        val ring = swept(disc, track)
        assertSolid(ring, PI * travel, 2 * PI * travel, faces = 4)
        assertMeshAgrees(ring)
        // A whole circle alone is two legs of half a turn: a torus.
        val circle = SweepPath(Vec3.ZERO, listOf(PathPiece.ArcTo(Vec3.ZERO, Vec3(5.0, 0.0, 0.0), Vec3.Y)))
        val torus = swept(disc, circle)
        assertSolid(torus, PI * 2 * PI * 4.5, 2 * PI * 2 * PI * 4.5, faces = 2)
        assertTrue(torus.faces.all { it.surface is Torus })
    }

    /**
     * A square swept round a skew hexagon along six edges of a cube, each corner a quarter turn of radius 5: the path is
     * not flat, so a frame carried round it comes back turned, and the square meets its own start turned. The tube's
     * volume is its square's area along the path's length, the square centred on the path.
     */
    @Test
    fun aClosedPathRoundACubesEdgesClosesTheTubeTurned() {
        val corners = listOf(0 to 0 to 0, 1 to 0 to 0, 1 to 1 to 0, 1 to 1 to 1, 0 to 1 to 1, 0 to 0 to 1)
            .map { (xy, z) -> Vec3(20.0 * xy.first, 20.0 * xy.second, 20.0 * z) }
        // Laid so the path leaves the origin along +z, square to the profile's plane.
        val laid = { v: Vec3 -> Vec3(v.y, v.z, v.x - 10.0) }
        val turn = { v: Vec3 -> Vec3(v.y, v.z, v.x) }
        val radius = 5.0
        val pieces = (1..6).flatMap { i ->
            val corner = corners[i % 6]
            val coming = (corner - corners[i - 1]).normalized()
            val going = (corners[(i + 1) % 6] - corner).normalized()
            listOf(
                PathPiece.LineTo(laid(corner - coming * radius)),
                PathPiece.ArcTo(laid(corner + going * radius), laid(corner - coming * radius + going * radius), turn(coming cross going)),
            )
        } + PathPiece.LineTo(Vec3.ZERO)
        val tube = swept(Profile.rectangle(2.0, 2.0, Vec2(-1.0, -1.0)), SweepPath(Vec3.ZERO, pieces))
        assertNear(4.0 * (6 * 10.0 + 6 * PI / 2 * radius), checkedProperties(tube).volume, 1e-12)
    }

    @Test
    fun aPathMayLeaveToEitherSideOfItsProfile() {
        val bar = Profile.rectangle(4.0, 3.0, Vec2(-1.0, -2.0))
        val down = SweepPath(
            Vec3.ZERO,
            listOf(PathPiece.LineTo(Vec3(0.0, 0.0, -10.0)), PathPiece.ArcTo(Vec3(8.0, 0.0, -18.0), Vec3(8.0, 0.0, -10.0), -Vec3.Y)),
        )
        val travel = 10.0 + (8.0 - 1.0) * quarter
        val solid = swept(bar, down)
        assertSolid(solid, 12.0 * travel, 14.0 * travel + 2 * 12.0, faces = 10)
        // The bar's far side, 1 outside the path, turns 9 from the axis, which stands at z = -10.
        assertNear(-19.0, solid.bounds.min.z, what = "lowest")
    }

    @Test
    fun aSweptSolidTakesCutsAcrossItsLegsAndItsBend() {
        val radius = 3.0
        val pipe = swept(Profile.circle(radius), elbow)
        val whole = checkedProperties(pipe).volume
        // A slab across the first leg takes a length of it.
        val slab = box(20.0, 20.0, 4.0, at = Vec3(-10.0, -10.0, 8.0))
        assertNear(whole - PI * radius * radius * 4.0, checkedProperties(Booleans.subtract(pipe, slab).orThrow()).volume, 1e-8, "cut leg")
        // The plane through the bend's axis along its bisector halves the elbow, its two legs alike.
        val halves = Splits.byPlane(pipe, Vec3(20.0, 0.0, 30.0), Vec3(1.0, 0.0, 1.0), "cut").orThrow()
        (halves.rear + halves.front).forEach { assertNear(whole / 2, checkedProperties(it).volume, 1e-8, "half") }
        assertEquals(2, halves.rear.size + halves.front.size)
    }

    private fun lines(vararg points: Vec3) = SweepPath(points.first(), points.drop(1).map(PathPiece::LineTo))

    @Test
    fun aCornerBetweenTwoLinesIsAMitreEachLegEndingOnThePlaneThatHalvesIt() {
        // A 4 × 3 bar from (-1, -2) to (3, 1), up 10 and then 12 along +x. A point of it x towards the corner's inside runs
        // 10 - x up to the mitre and 12 - x on from it, so the bar sweeps its area times 22 - 2x at its centroid, x = 1,
        // and each side its length times that at its middle.
        val bar = Profile.rectangle(4.0, 3.0, Vec2(-1.0, -2.0))
        val solid = swept(bar, lines(Vec3.ZERO, Vec3(0.0, 0.0, 10.0), Vec3(12.0, 0.0, 10.0)))
        val sides = 3.0 * (22.0 + 2.0) + 3.0 * (22.0 - 6.0) + 2 * 4.0 * (22.0 - 2.0)
        assertSolid(solid, 12.0 * (22.0 - 2.0), sides + 2 * 12.0, faces = 10)
        assertNear(Vec3(12.0, 0.0, 10.0), solid.faceNamed(FaceName("s.end"))!!.let { (it.surface as Plane).frame.origin }, what = "end")
        assertMeshAgrees(solid)
    }

    @Test
    fun aRoundBarsMitreIsAnEllipseAndTheBarTakesACutBeyondIt() {
        // A bar of radius 2, up 10, then 8 on at 45° to that: its centre runs the path's own length.
        val away = Vec3(1.0, 0.0, 1.0) * (8.0 / sqrt(2.0))
        val solid = swept(Profile.circle(2.0), lines(Vec3.ZERO, Vec3(0.0, 0.0, 10.0), Vec3(0.0, 0.0, 10.0) + away))
        assertSolid(solid, PI * 4.0 * 18.0, 2 * PI * 2.0 * 18.0 + 2 * PI * 4.0, faces = 4)
        assertEquals(1, solid.edges.count { it.curve is Ellipse }, "the mitre's ellipse")
        assertMeshAgrees(solid)
        // Cut square across its second leg half way along: 4 of it beyond, the rest behind.
        val halves = Splits.byPlane(solid, Vec3(0.0, 0.0, 10.0) + away * 0.5, away, "cut").orThrow()
        assertNear(PI * 4.0 * 14.0, checkedProperties(halves.rear.single()).volume, 1e-8, "behind the cut")
        assertNear(PI * 4.0 * 4.0, checkedProperties(halves.front.single()).volume, 1e-8, "beyond the cut")
    }

    @Test
    fun aClosedPathOfLinesIsAFrameMitredAtEveryCornerWhereverItStarts() {
        // A 2 × 3 bar from (1, -1) to (3, 2), its centroid 2 inside the path: each corner takes 2x off what a point runs.
        val bar = Profile.rectangle(2.0, 3.0, Vec2(1.0, -1.0))
        // A 20 × 20 frame begun half way up a side.
        val square = lines(
            Vec3.ZERO,
            Vec3(0.0, 0.0, 10.0),
            Vec3(20.0, 0.0, 10.0),
            Vec3(20.0, 0.0, -10.0),
            Vec3(0.0, 0.0, -10.0),
            Vec3.ZERO,
        )
        val frame = swept(bar, square)
        assertSolid(frame, 6.0 * (80.0 - 16.0), 3.0 * (80.0 - 8.0) + 3.0 * (80.0 - 24.0) + 2 * 2.0 * (80.0 - 16.0), faces = 20)
        assertMeshAgrees(frame)
        // A 20 × 10 frame begun at a corner, which is mitred as the rest are.
        val cornered = swept(bar, lines(Vec3.ZERO, Vec3(0.0, 0.0, 10.0), Vec3(20.0, 0.0, 10.0), Vec3(20.0, 0.0, 0.0), Vec3.ZERO))
        assertSolid(cornered, 6.0 * (60.0 - 16.0), 3.0 * (60.0 - 8.0) + 3.0 * (60.0 - 24.0) + 2 * 2.0 * (60.0 - 16.0), faces = 16)
    }

    @Test
    fun aPathNotSquareToItsProfileOrCorneredAtAnArcIsNotBuiltYet() {
        val bar = Profile.rectangle(4.0, 3.0, Vec2(-1.0, -2.0))
        val slanted = lines(Vec3.ZERO, Vec3(1.0, 0.0, 10.0))
        // The arc leaves the line's end along -x, not on up it.
        val atAnArc = SweepPath(
            Vec3.ZERO,
            listOf(PathPiece.LineTo(Vec3(0.0, 0.0, 10.0)), PathPiece.ArcTo(Vec3(0.0, 0.0, 30.0), Vec3(0.0, 0.0, 20.0), Vec3.Y)),
        )
        listOf(slanted, atAnArc).forEach { assertEquals(FailureKind.UNSUPPORTED_GEOMETRY, refusal(bar, it)) }
        val away = lines(Vec3(0.0, 0.0, 1.0), Vec3(0.0, 0.0, 10.0))
        val back = lines(Vec3.ZERO, Vec3(0.0, 0.0, 10.0), Vec3(0.0, 0.0, 5.0))
        // A line 1 long between two corners, where the bar reaches 3 to their inside.
        val short = lines(Vec3.ZERO, Vec3(0.0, 0.0, 10.0), Vec3(1.0, 0.0, 10.0), Vec3(1.0, 0.0, 0.0))
        listOf(away, back, short).forEach { assertEquals(FailureKind.INVALID_INPUT, refusal(bar, it)) }
    }

    /** Up [rise], a quarter bend of [radius] towards +x about +y, then [run] along +x. */
    private fun bent(radius: Double, rise: Double = 20.0, run: Double = 20.0) = SweepPath(
        Vec3.ZERO,
        listOf(
            PathPiece.LineTo(Vec3(0.0, 0.0, rise)),
            PathPiece.ArcTo(Vec3(radius, 0.0, rise + radius), Vec3(radius, 0.0, rise), Vec3.Y),
            PathPiece.LineTo(Vec3(radius + run, 0.0, rise + radius)),
        ),
    )

    @Test
    fun aBendAsTightAsItsDiscClosesItsInnerSideToAPoint() {
        // A disc of radius 5 round a bend of radius 5. Pappus holds while the bend is no
        // tighter than the disc: π r² L, and 2 π r L with the two ends.
        val length = 20.0 + 5.0 * quarter + 20.0
        val pipe = swept(Profile.circle(5.0), bent(5.0))
        assertSolid(pipe, PI * 25.0 * length, 2 * PI * 5.0 * length + 2 * PI * 25.0, faces = 6)
        assertNear(3758.4429286578784, checkedProperties(pipe).volume, what = "oracle volume")
        assertNear(1660.4568041426407, checkedProperties(pipe).area, what = "oracle area")
        assertNear(Vec3(6.436662063480004, 0.0, 18.563337936519996), checkedProperties(pipe).centroid, what = "oracle centroid")
        assertMeshAgrees(pipe)
        // Bent towards +y instead, the disc touches the bend's axis part way round each of its two arcs, which are split there.
        val sideways = SweepPath(
            Vec3.ZERO,
            listOf(
                PathPiece.LineTo(Vec3(0.0, 0.0, 20.0)),
                PathPiece.ArcTo(Vec3(0.0, 5.0, 25.0), Vec3(0.0, 5.0, 20.0), -Vec3.X),
                PathPiece.LineTo(Vec3(0.0, 25.0, 25.0)),
            ),
        )
        val turned = swept(Profile.circle(5.0), sideways)
        assertSolid(turned, PI * 25.0 * length, 2 * PI * 5.0 * length + 2 * PI * 25.0, faces = 7)
        assertMeshAgrees(turned)
    }

    @Test
    fun aSideOfTheProfileOnTheBendsAxisSweepsNothingAndACornerOnItAConesApex() {
        // A 4 × 3 bar from (-1, -2) to (3, 1) round a bend of radius 3, whose axis its side at x = 3 lies along: that side
        // sweeps nothing round the bend, and the bar its area by its centroid's turn, 2 from the axis.
        val bar = swept(Profile.rectangle(4.0, 3.0, Vec2(-1.0, -2.0)), bent(3.0, rise = 10.0, run = 7.0))
        val sides = 3.0 * (17.0 + 4.0 * quarter) + 3.0 * 17.0 + 2 * 4.0 * (17.0 + 2.0 * quarter)
        assertSolid(bar, 12.0 * (17.0 + 2.0 * quarter), sides + 2 * 12.0, faces = 13)
        assertMeshAgrees(bar)
        // A triangle with a corner on the axis at (3, 0) and its far side at x = -1: its slanted sides sweep cones to their apex.
        val triangle = Profile.polygon(listOf(Vec2(3.0, 0.0), Vec2(-1.0, 2.0), Vec2(-1.0, -2.0)))
        val wedge = swept(triangle, bent(3.0, rise = 10.0, run = 7.0))
        val slanted = 2 * sqrt(20.0) * (17.0 + 2.0 * quarter)
        assertSolid(wedge, 8.0 * (17.0 + 8.0 / 3 * quarter), slanted + 4.0 * (17.0 + 4.0 * quarter) + 2 * 8.0, faces = 11)
        assertEquals(2, wedge.faces.count { it.surface is Cone })
        assertMeshAgrees(wedge)
    }

    @Test
    fun aBendTighterThanItsProfileIsRefused() {
        assertEquals(FailureKind.INVALID_INPUT, refusal(Profile.circle(5.0), bent(4.0)))
        // The cap of a circle of radius 10 beyond x = 8, round a bend the other way whose axis stands at x = -3: the cap
        // clears the axis, but its circle crosses it, and would sweep a torus through itself.
        val cap = Profile(
            ProfileLoop.Path(
                Vec2(8.0, -6.0),
                listOf(Segment.ArcTo(Vec2(8.0, 6.0), Vec2(0.0, 0.0), counterclockwise = true), Segment.LineTo(Vec2(8.0, -6.0))),
            ),
        )
        val away = SweepPath(
            Vec3.ZERO,
            listOf(PathPiece.LineTo(Vec3(0.0, 0.0, 10.0)), PathPiece.ArcTo(Vec3(-3.0, 0.0, 13.0), Vec3(-3.0, 0.0, 10.0), -Vec3.Y)),
        )
        assertEquals(FailureKind.UNSUPPORTED_GEOMETRY, refusal(cap, away))
    }
}
