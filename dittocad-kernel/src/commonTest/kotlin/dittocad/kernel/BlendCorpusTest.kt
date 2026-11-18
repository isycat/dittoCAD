package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.Ease
import dittocad.kernel.blend.EasedStretch
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Blends with hand-worked answers, after SolidCraft's corpora (MIT OR Apache-2.0, re-expressed, no files copied). */
class BlendCorpusTest {
    private fun block(x: Double = 40.0, y: Double = 30.0, z: Double = 20.0) = box(x, y, z, name = "box")

    private fun edge(body: Body, a: String, b: String) = Blends.edgesBetween(body, FaceName(a), FaceName(b))

    private fun topEdges(body: Body) = (0..3).flatMap { edge(body, "box.top", "box.side$it") }

    private fun allEdges(body: Body) = topEdges(body) +
        (0..3).flatMap { edge(body, "box.bottom", "box.side$it") + edge(body, "box.side$it", "box.side${(it + 1) % 4}") }

    private fun properties(outcome: Outcome<Body>): MassProperties = checkedProperties(outcome.orThrow())

    /** The section a fillet of radius [r] takes from a wedge of angle [wedge]: the kite to the ball's centre less its sector. */
    private fun filletSection(r: Double, wedge: Double) = r * r * (1 / tan(wedge / 2) - (PI - wedge) / 2)

    /** Two square 90° fillet sweeps overlap by ∫ w(s)² ds, with w = r - √(r² - s²) the depth a fillet cuts at height s. */
    private fun squareMitreOverlap(r: Double) = (5.0 / 3.0 - PI / 2) * r * r * r

    @Test
    fun oneTopEdgeChamfered() {
        val body = block()
        assertNear(24000.0 - 2.0 * 2.0 / 2 * 40.0, properties(Blends.chamfer(body, edge(body, "box.top", "box.side0"), 2.0, "c")).volume)
    }

    @Test
    fun fourTopEdgesChamferedMeetInMitredCorners() {
        val body = block()
        val expected = 40.0 * 30.0 * 18.0 + (2400.0 - 280.0 + 32.0 / 3.0)
        val volume = properties(Blends.chamfer(body, topEdges(body), 2.0, "c")).volume
        assertNear(expected, volume, what = "∫ (40 - 2u)(30 - 2u) du over the top 2 mm")
    }

    @Test
    fun twelveEdgesChamferedMeetAtAnApexAtEachCorner() {
        val body = block()
        val (x, y, z, d) = listOf(40.0, 30.0, 20.0, 2.0)
        // Each prism takes d²/2 along its edge; at each corner three pairs overlap by d³/3 and all three by d³/4.
        val removed = d * d / 2 * 4 * (x + y + z) - 8 * 3 * d * d * d / 3 + 8 * d * d * d / 4
        // Each face shrinks by d from every edge; each chamfer is a strip d√2 wide ending in a triangle under its apex.
        val faces = 2 * ((x - 2 * d) * (y - 2 * d) + (y - 2 * d) * (z - 2 * d) + (x - 2 * d) * (z - 2 * d))
        val area = faces + 4 * sqrt(2.0) * d * (x + y + z) - 18 * sqrt(2.0) * d * d
        assertSolid(Blends.chamfer(body, allEdges(body), d, "c").orThrow(), x * y * z - removed, area, faces = 18)
    }

    @Test
    fun oneEdgeFilleted() {
        val body = block()
        val removed = filletSection(3.0, PI / 2) * 40.0
        assertNear(24000.0 - removed, properties(Blends.fillet(body, edge(body, "box.top", "box.side0"), 3.0, "f")).volume)
    }

    @Test
    fun aFilletFollowsBothPiecesOfAnEdgeANotchSplit() {
        val notched = Booleans.subtract(block(), box(6.0, 8.0, 8.0, Vec3(17.0, -1.0, 15.0), "notch")).orThrow()
        val pieces = edge(notched, "box.top", "box.side0")
        assertEquals(2, pieces.size, "the notch splits the edge in two")
        val before = MassProperties.of(notched).volume
        assertNear(before - filletSection(3.0, PI / 2) * (40.0 - 6.0), properties(Blends.fillet(notched, pieces, 3.0, "f")).volume)
    }

    /** The box with its top edges filleted: four quarter-round sweeps meeting in square mitres. */
    private fun topRounded(x: Double, y: Double, z: Double, r: Double): Pair<Double, Double> {
        val volume = x * y * z - filletSection(r, PI / 2) * 2 * (x + y) + 4 * squareMitreOverlap(r)
        val area = x * y + (x - 2 * r) * (y - 2 * r) + 2 * (x + y) * (z - r) + PI * r * (x + y) - 4 * (PI - 2) * r * r
        return volume to area
    }

    @Test
    fun fourTopEdgesFilletedMeetInMitres() {
        val body = block()
        val (volume, area) = topRounded(40.0, 30.0, 20.0, 3.0)
        assertSolid(Blends.fillet(body, topEdges(body), 3.0, "f").orThrow(), volume, area, faces = 10)
    }

    @Test
    fun aRadiusSweptUpToTheLargestThatFitsStaysExact() {
        val body = block()
        for (r in listOf(0.1, 1.0, 5.0, 10.0, 14.9, 14.999)) {
            val (volume, area) = topRounded(40.0, 30.0, 20.0, r)
            assertSolid(Blends.fillet(body, topEdges(body), r, "f").orThrow(), volume, area, faces = 10)
        }
        val (volume, area) = topRounded(40.0, 30.0, 20.0, 15.0)
        assertSolid(Blends.fillet(body, topEdges(body), 15.0, "f").orThrow(), volume, area, faces = 8)
    }

    /** The box with every edge filleted: the inner box grown by the radius, faces, quarter-rounds and ball corners. */
    private fun allRounded(x: Double, y: Double, z: Double, r: Double): Pair<Double, Double> {
        val (a, b, c) = Triple(x - 2 * r, y - 2 * r, z - 2 * r)
        val volume = a * b * c + 2 * r * (a * b + b * c + c * a) + PI * r * r * (a + b + c) + 4.0 / 3.0 * PI * r * r * r
        val area = 2 * (a * b + b * c + c * a) + 2 * PI * r * (a + b + c) + 4 * PI * r * r
        return volume to area
    }

    @Test
    fun twelveEdgesFilletedMeetInBallCorners() {
        val body = block()
        val (volume, area) = allRounded(40.0, 30.0, 20.0, 3.0)
        assertSolid(Blends.fillet(body, allEdges(body), 3.0, "f").orThrow(), volume, area, faces = 26)
    }

    @Test
    fun editsThatMoveTheEdgesMoveTheBlends() {
        for ((x, y, z) in listOf(Triple(40.0, 30.0, 20.0), Triple(12.0, 50.0, 7.5), Triple(100.0, 8.25, 33.0))) {
            val body = block(x, y, z)
            val (volume, area) = allRounded(x, y, z, 2.0)
            assertSolid(Blends.fillet(body, allEdges(body), 2.0, "f").orThrow(), volume, area, faces = 26)
            val (topVolume, topArea) = topRounded(x, y, z, 2.0)
            assertSolid(Blends.fillet(body, topEdges(body), 2.0, "f").orThrow(), topVolume, topArea, faces = 10)
        }
    }

    private fun prism(corners: List<Vec2>, height: Double): Body =
        Solids.extrude(Profile.polygon(corners), Frame.WORLD, height, "tri").orThrow()

    @Test
    fun aTriangularPrismsTopEdgesMeetInSixtyDegreeMitres() {
        val (s, h, r) = Triple(30.0, 12.0, 2.0)
        val body = prism(listOf(Vec2(0.0, 0.0), Vec2(s, 0.0), Vec2(s / 2, s * sqrt(3.0) / 2)), h)
        val edges = (0..2).flatMap { edge(body, "tri.top", "tri.side$it") }
        val base = sqrt(3.0) / 4 * s * s
        val perimeter = 3 * s
        val corners = 3 * sqrt(3.0) // the sum of cot(φ/2) over the triangle's corners
        val volume = base * h - perimeter * filletSection(r, PI / 2) + corners * squareMitreOverlap(r)
        val top = base - perimeter * r + corners * r * r
        val area = base + top + perimeter * (h - r) + PI / 2 * r * perimeter - (PI - 2) * corners * r * r
        assertSolid(Blends.fillet(body, edges, r, "f").orThrow(), volume, area, faces = 8)
    }

    @Test
    fun aSixtyDegreeEdgeFilletedEndsOnTheFacesSquareToIt() {
        val (s, h, r) = Triple(30.0, 12.0, 2.0)
        val body = prism(listOf(Vec2(0.0, 0.0), Vec2(s, 0.0), Vec2(s / 2, s * sqrt(3.0) / 2)), h)
        val vertical = edge(body, "tri.side0", "tri.side1")
        val before = sqrt(3.0) / 4 * s * s * h
        assertNear(before - filletSection(r, PI / 3) * h, properties(Blends.fillet(body, vertical, r, "f")).volume)
    }

    /** The 60° fillet reaches further down the hypotenuse than the top one, so its cylinder cuts the top face: sweeps less overlap. */
    @Test
    fun anUnevenMitreGainsAnEdgeOnTheFaceItCuts() {
        val (s, h, r) = Triple(20.0, 15.0, 2.0)
        val body = prism(listOf(Vec2(0.0, 0.0), Vec2(s * sqrt(3.0), 0.0), Vec2(0.0, s)), h)
        val edges = edge(body, "tri.top", "tri.side2") + edge(body, "tri.side1", "tri.side2")
        val root3 = sqrt(3.0)
        val topSweep = filletSection(r, PI / 2) * s - r * r * r * (5.0 / 6 - PI / 4) / root3
        val sideSweep = filletSection(r, PI / 3) * h
        val overlap = r * r * r * (root3 - root3 * PI / 4 - PI / 4 + 2.0 / 3 - 1 / (2 * root3) + PI / (4 * root3) - 1 / (3 * root3))
        val result = Blends.fillet(body, edges, r, "f").orThrow()
        assertNear(root3 / 2 * s * s * h - topSweep - sideSweep + overlap, checkedProperties(result).volume)
        val top = result.faceNamed(FaceName("tri.top"))!!
        assertTrue(top.edges.any { it.curve !is Line }, "the vertical fillet's cylinder cuts the top face")
    }

    /** A parallelogram prism's top edge ends on parallel slanted sides, so each blend ends on ellipses and keeps section × length. */
    @Test
    fun blendsEndOnSlantedFacesAlongEllipses() {
        val (length, side, h, r) = listOf(30.0, 20.0, 10.0, 2.0)
        val (c, s) = 0.6 to 0.8
        val body = prism(listOf(Vec2(0.0, 0.0), Vec2(length, 0.0), Vec2(length + side * c, side * s), Vec2(side * c, side * s)), h)
        val before = length * side * s * h
        val front = edge(body, "tri.top", "tri.side0")
        val filleted = Blends.fillet(body, front, r, "f").orThrow()
        assertNear(before - filletSection(r, PI / 2) * length, checkedProperties(filleted).volume)
        assertTrue(filleted.edges.any { it.curve is Ellipse }, "the fillet ends on the slanted sides along ellipses")
        assertNear(before - r * r / 2 * length, properties(Blends.chamfer(body, front, r, "c")).volume)
    }

    /** Concave chamfers in a pocket add their prisms; at each floor corner three pairs overlap by d³/3 and all three by d³/4. */
    @Test
    fun aPocketsInsideEdgesChamferedMeetAtConcaveApexes() {
        val (a, b, c, d) = listOf(20.0, 14.0, 12.0, 1.5)
        val pocketed = Booleans.subtract(block(), box(a, b, c + 1, Vec3(10.0, 8.0, 20.0 - c), "pocket")).orThrow()
        val edges = (0..3).flatMap {
            edge(pocketed, "pocket.bottom", "pocket.side$it") + edge(pocketed, "pocket.side$it", "pocket.side${(it + 1) % 4}")
        }
        val added = d * d / 2 * (2 * a + 2 * b + 4 * c) - 4 * 3 * d * d * d / 3 + 4 * d * d * d / 4
        assertNear(24000.0 - a * b * c + added, properties(Blends.chamfer(pocketed, edges, d, "c")).volume)
    }

    @Test
    fun aRoundedBoxMeshesClassifiesAndCutsLikeAnyOtherSolid() {
        val (x, y, z, r) = listOf(40.0, 30.0, 20.0, 3.0)
        val body = block()
        val rounded = Blends.fillet(body, allEdges(body), r, "f").orThrow()
        val exact = allRounded(x, y, z, r).first
        val mesh = Tessellator().mesh(rounded).orThrow()
        val meshVolume = mesh.faces.sumOf { face ->
            (face.triangles.indices step 3).sumOf { t ->
                val (p, q, w) = (0..2).map { face.positions[face.triangles[t + it]] }
                (p dot (q cross w)) / 6
            }
        }
        assertTrue(kotlin.math.abs(meshVolume - exact) / exact < 2e-3, "mesh volume $meshVolume against $exact")
        assertEquals(Containment.INSIDE, rounded.locate(Vec3(1.5, 1.5, 1.5), Tolerance.DEFAULT), "inside the ball at a corner")
        assertEquals(Containment.OUTSIDE, rounded.locate(Vec3(0.5, 0.5, 0.5), Tolerance.DEFAULT), "cut away by the ball")
        // Cut through the four ball corners at x = 38: the slab beyond is ∫ section over x from 38 to 40, the section the
        // inner rectangle grown by ρ = √(r² - t²) with t = x - 37.
        val (w, hh) = (y - 2 * r) to (z - 2 * r)
        val slab = w * hh * 2 + 2 * (w + hh) * (9 * PI / 4 - sqrt(2.0) - 4.5 * kotlin.math.asin(1.0 / 3)) + PI * 28.0 / 3
        val cut = Booleans.subtract(rounded, box(10.0, 40.0, 30.0, Vec3(38.0, -5.0, -5.0), "cut")).orThrow()
        assertNear(exact - slab, checkedProperties(cut).volume, what = "a rounded box cut through its ball corners")
    }

    /** A square pyramid built by four cuts: a lateral edge filleted ends at the apex, where four faces meet, cut by the two far faces. */
    @Test
    fun aBlendEndsAtAVertexWhereFourFacesMeet() {
        val pyramid = pyramid()
        assertNear(20.0 * 20.0 * 10.0 / 3, checkedProperties(pyramid).volume, what = "the pyramid")
        val lateral = edge(pyramid, "c0.bottom", "c1.bottom").single()
        val apex = listOf(lateral.startVertex, lateral.endVertex).maxBy { it.position.z }
        assertEquals(4, pyramid.faces.count { face -> face.edges.any { it.startVertex === apex || it.endVertex === apex } })
        val r = 1.5
        val filleted = Blends.fillet(pyramid, listOf(lateral), r, "f").orThrow()
        val removed = Booleans.subtract(pyramid, sweptSection(pyramid, lateral, r)).orThrow()
        assertNear(
            checkedProperties(removed).volume,
            checkedProperties(filleted).volume,
            what = "the fillet against its swept section cut away",
        )
    }

    /** A square pyramid on a 20 mm base, 10 mm high, its faces at 45°, cut from a block by four planes through its apex. */
    private fun pyramid(): Body = listOf(
        Transform.rotation(Vec3.X, PI / 4),
        Transform.rotation(Vec3.Y, -PI / 4),
        Transform.translation(Vec3(0.0, 20.0, 0.0)) after Transform.rotation(Vec3.X, -PI / 4),
        Transform.translation(Vec3(20.0, 0.0, 0.0)) after Transform.rotation(Vec3.Y, PI / 4),
    ).mapIndexed { index, placement -> box(100.0, 100.0, 100.0, Vec3(-50.0, -50.0, 0.0), "c$index").transformed(placement) }
        .fold(block(20.0, 20.0, 15.0)) { body, cut -> Booleans.subtract(body, cut).orThrow() }

    /** Every edge of the pyramid filleted is its inner pyramid grown by the radius, so its volume and area are Steiner's. */
    @Test
    fun aPyramidRoundedAllOverMeetsInAFourSidedBallAtItsApex() {
        val body = pyramid()
        val sides = (0..3).map { "c$it.bottom" }
        val edges = sides.indices.flatMap { edge(body, sides[it], sides[(it + 1) % 4]) + edge(body, "box.bottom", sides[it]) }
        assertEquals(8, edges.size)
        val r = 1.5
        val a = 10 - r - r * sqrt(2.0)
        val skin = (4 + 4 * sqrt(2.0)) * a * a
        val ridges = 3 * PI * a + 2 * sqrt(3.0) * PI / 3 * a
        val volume = 4.0 / 3 * a * a * a + skin * r + ridges * r * r + 4 * PI / 3 * r * r * r
        val area = skin + 2 * ridges * r + 4 * PI * r * r
        assertSolid(Blends.fillet(body, edges, r, "f").orThrow(), volume, area, faces = 5 + 8 + 5)
    }

    /** The section a fillet of radius [r] takes from [edge], swept past both its ends: what the fillet removes, cut by the body. */
    private fun sweptSection(body: Body, edge: Edge, r: Double): Body {
        val faces = body.faces.filter { edge in it.edges }
        val along = (edge.endVertex.position - edge.startVertex.position).normalized()
        val into = faces.map { face ->
            val use = face.loops.flatMap { it.coedges }.first { it.edge === edge }
            face.normalAt(edge.midpoint) cross (if (use.forward) along else -along)
        }
        val frame = Frame(edge.startVertex.position - along * 5.0, into[0], along cross into[0])
        val other = Vec2(into[1] dot frame.x, into[1] dot frame.y)
        val angle = acos(other.x)
        val tangent = r / tan(angle / 2)
        val centre = (Vec2(1.0, 0.0) + other) * (r / sin(angle))
        val onA = Vec2(tangent, 0.0)
        val onB = other * tangent
        val counterclockwise = ((onA - centre) cross (onB - centre)) > 0.0
        val section = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.LineTo(onA),
                    Segment.ArcTo(onB, centre, counterclockwise),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                ),
            ),
        )
        val length = edge.startVertex.position.distanceTo(edge.endVertex.position) + 10.0
        return Solids.extrude(section, frame, length, "sweep").orThrow()
    }

    @Test
    fun aConcaveEdgeFilletedAddsItsSection() {
        val stepped = Booleans.union(block(), box(20.0, 30.0, 10.0, Vec3(0.0, 0.0, 20.0), "step")).orThrow()
        val concave = edge(stepped, "box.top", "step.side1")
        assertEquals(1, concave.size)
        assertNear(30000.0 + filletSection(2.0, PI / 2) * 30.0, properties(Blends.fillet(stepped, concave, 2.0, "f")).volume)
    }

    /** The pocket becomes the balls that fit in it: near the floor the inner rectangle grown by √(r² - (r - z)²), above a rounded one. */
    @Test
    fun aPocketsInsideEdgesFilletedMeetInConcaveBallCorners() {
        val (a, b, c, r) = listOf(20.0, 14.0, 12.0, 2.0)
        val pocketed = Booleans.subtract(block(), box(a, b, c + 1, Vec3(10.0, 8.0, 20.0 - c), "pocket")).orThrow()
        val edges = (0..3).flatMap {
            edge(pocketed, "pocket.bottom", "pocket.side$it") + edge(pocketed, "pocket.side$it", "pocket.side${(it + 1) % 4}")
        }
        assertEquals(8, edges.size)
        val pocket = (a - 2 * r) * (b - 2 * r) * r + PI / 2 * (a + b - 4 * r) * r * r + 2 * PI / 3 * r * r * r +
            (c - r) * (a * b - (4 - PI) * r * r)
        assertNear(24000.0 - pocket, properties(Blends.fillet(pocketed, edges, r, "f")).volume)
    }

    /** A pocket 14 wide: fillets in its inside edges have no room past 7, and no blend is carried past an inside corner's ends. */
    @Test
    fun aBlendThatDoesNotFitSaysHowLargeOneCanBe() {
        val pocketed = Booleans.subtract(block(), box(20.0, 14.0, 13.0, Vec3(10.0, 8.0, 8.0), "pocket")).orThrow()
        val edges = (0..3).flatMap {
            edge(pocketed, "pocket.bottom", "pocket.side$it") + edge(pocketed, "pocket.side$it", "pocket.side${(it + 1) % 4}")
        }
        val failed = assertIs<Outcome.Failed>(Blends.fillet(pocketed, edges, 7.5, "f"))
        assertEquals(FailureKind.INVALID_INPUT, failed.failure.kind)
        assertEquals("use a radius under 7 mm", failed.failure.remedy, failed.failure.message)
        checkedProperties(Blends.fillet(pocketed, edges, 6.999, "f").orThrow())
    }

    /** The centroid of a 90° fillet's section lies r(10 - 3π)/(12 - 3π) from each face; Pappus sweeps it round the axis. */
    private fun sectionCentroid(r: Double) = r * (10 - 3 * PI) / (12 - 3 * PI)

    private fun torusBand(major: Double, r: Double, outer: Boolean) = 2 * PI * r * (major * PI / 2 + if (outer) r else -r)

    @Test
    fun aDiscsRimsFilletedSweepTori() {
        val (radius, height, r) = Triple(10.0, 5.0, 2.0)
        val disc = cylinder(radius, height)
        val top = edge(disc, "cylinder.top", "cylinder.side0")
        val removed = 2 * PI * (radius - sectionCentroid(r)) * filletSection(r, PI / 2)
        val volume = PI * radius * radius * height - removed
        val area = PI * (radius - r) * (radius - r) + PI * radius * radius + 2 * PI * radius * (height - r) + torusBand(radius - r, r, true)
        val filleted = Blends.fillet(disc, top, r, "f").orThrow()
        assertSolid(filleted, volume, area, faces = 4)
        assertTrue(filleted.faces.any { it.surface is Torus }, "the rim's fillet is a torus")
        val both = top + edge(disc, "cylinder.bottom", "cylinder.side0")
        assertNear(PI * radius * radius * height - 2 * removed, properties(Blends.fillet(disc, both, r, "f")).volume)
        val mesh = Tessellator().mesh(filleted).orThrow()
        val meshVolume = mesh.faces.sumOf { face ->
            (face.triangles.indices step 3).sumOf { t ->
                val (p, q, w) = (0..2).map { face.positions[face.triangles[t + it]] }
                (p dot (q cross w)) / 6
            }
        }
        assertTrue(kotlin.math.abs(meshVolume - volume) / volume < 2e-3, "mesh volume $meshVolume against $volume")
        assertEquals(Containment.OUTSIDE, filleted.locate(Vec3(9.8, 0.0, 4.8), Tolerance.DEFAULT), "cut away by the fillet")
        assertEquals(Containment.INSIDE, filleted.locate(Vec3(8.5, 0.0, 4.5), Tolerance.DEFAULT), "under the fillet")
    }

    @Test
    fun aDiscsRimChamferedSweepsACone() {
        val (radius, height, d) = Triple(10.0, 5.0, 1.5)
        val disc = cylinder(radius, height)
        val chamfered = Blends.chamfer(disc, edge(disc, "cylinder.top", "cylinder.side0"), d, "c").orThrow()
        val volume = PI * radius * radius * height - 2 * PI * (radius - d / 3) * d * d / 2
        val area = PI * (radius - d) * (radius - d) + PI * radius * radius + 2 * PI * radius * (height - d) +
            PI * (2 * radius - d) * d * sqrt(2.0)
        assertSolid(chamfered, volume, area, faces = 4)
        assertTrue(chamfered.faces.any { it.surface is Cone }, "the rim's chamfer is a cone")
    }

    @Test
    fun aHolesRimFilletedSweepsTheInsideOfATorus() {
        val (radius, r) = 6.0 to 2.0
        val hole = cylinder(radius, 12.0, Frame(Vec3(20.0, 15.0, -1.0), Vec3.X, Vec3.Y), "hole")
        val plate = Booleans.subtract(block(40.0, 30.0, 10.0), hole).orThrow()
        val before = 12000.0 - PI * radius * radius * 10.0
        val removed = 2 * PI * (radius + sectionCentroid(r)) * filletSection(r, PI / 2)
        assertNear(before - removed, properties(Blends.fillet(plate, edge(plate, "box.top", "hole.side0"), r, "f")).volume)
    }

    @Test
    fun aBossesFootFilletedAddsATorusOfMaterial() {
        val (radius, r) = 6.0 to 1.5
        val post = cylinder(radius, 10.0, Frame(Vec3(20.0, 15.0, 5.0), Vec3.X, Vec3.Y), "boss")
        val boss = Booleans.union(block(40.0, 30.0, 5.0), post).orThrow()
        val before = 6000.0 + PI * radius * radius * 10.0
        val added = 2 * PI * (radius + sectionCentroid(r)) * filletSection(r, PI / 2)
        assertNear(before + added, properties(Blends.fillet(boss, edge(boss, "box.top", "boss.side0"), r, "f")).volume)
    }

    /** Rims that meet across their wall are built ([BlendPastEdgeTest]); a blend wider than its rim leaves no face inside it. */
    @Test
    fun aBlendWiderThanItsRimSaysHowLargeOneCanBe() {
        val disc = cylinder(10.0, 5.0)
        val both = edge(disc, "cylinder.top", "cylinder.side0") + edge(disc, "cylinder.bottom", "cylinder.side0")
        val wide = mapOf("radius" to Blends.fillet(disc, both, 12.0, "f"), "distance" to Blends.chamfer(disc, both, 12.0, "c"))
        wide.forEach { (noun, made) ->
            val failed = assertIs<Outcome.Failed>(made)
            assertEquals(FailureKind.INVALID_INPUT, failed.failure.kind)
            assertEquals("use a $noun under 10 mm", failed.failure.remedy, failed.failure.message)
        }
        checkedProperties(Blends.fillet(disc, both, 2.499, "f").orThrow())
    }

    /** A box with its upright edges filleted, then its whole top: straight sweeps and quarter tori meeting smoothly. */
    @Test
    fun aRoundedBoxsTopIsFilletedAcrossTheEarlierFillets() {
        val (r1, r2) = 5.0 to 2.0
        val body = block()
        val uprights = (0..3).flatMap { edge(body, "box.side$it", "box.side${(it + 1) % 4}") }
        val rounded = Blends.fillet(body, uprights, r1, "v").orThrow()
        val top = checkNotNull(rounded.faceNamed(FaceName("box.top"))).edges
        assertEquals(8, top.size)
        val straight = 2 * (40.0 - 2 * r1) + 2 * (30.0 - 2 * r1)
        val corners = 4 * PI / 2 * (r1 - sectionCentroid(r2))
        val before = 24000.0 - 4 * filletSection(r1, PI / 2) * 20.0
        val result = Blends.fillet(rounded, top, r2, "t").orThrow()
        assertNear(before - filletSection(r2, PI / 2) * (straight + corners), checkedProperties(result).volume)
        assertEquals(4, result.faces.count { it.surface is Torus }, "a quarter torus round each upright fillet")
    }

    /** A step's concave fillet climbs over its lip's convex one in a torus; at w across, a disc of 2r − √(r² − w²). */
    @Test
    fun aConcaveFilletWrapsAConvexOneInATorus() {
        val r = 2.0
        val stepped = Booleans.union(block(), box(20.0, 30.0, 10.0, Vec3(0.0, 0.0, 20.0), "step")).orThrow()
        val meeting = edge(stepped, "box.top", "step.side1") + edge(stepped, "box.top", "box.side0")
        val reach = { rho: Double -> r / 2 * sqrt(rho * rho - r * r) + rho * rho / 2 * asin(r / rho) }
        val corner = simpson(0.0, PI / 2) { theta -> (reach(r * (2 - sin(theta))) - r * r) * r * sin(theta) }
        val section = filletSection(r, PI / 2)
        val result = Blends.fillet(stepped, meeting, r, "f").orThrow()
        assertNear(30000.0 - section * (20.0 - r) + section * (30.0 - r) + corner, checkedProperties(result).volume)
        assertTrue(result.faces.any { it.surface is Torus }, "the corner is a torus patch")
        val mesh = Tessellator().mesh(result).orThrow()
        val meshVolume = mesh.faces.sumOf { face ->
            (face.triangles.indices step 3).sumOf { t ->
                val (p, q, w) = (0..2).map { face.positions[face.triangles[t + it]] }
                (p dot (q cross w)) / 6
            }
        }
        assertTrue(kotlin.math.abs(meshVolume / checkedProperties(result).volume - 1) < 2e-3, "mesh volume $meshVolume")
    }

    /** The step of the wrap test with its riser's far end moved [lean] along x, turning the riser about the vertical. */
    private fun leaningStep(lean: Double): Body {
        val corners = listOf(Vec2(0.0, 0.0), Vec2(20.0, 0.0), Vec2(20.0 + lean, 30.0), Vec2(0.0, 30.0))
        val riser = Solids.extrude(
            Profile.polygon(corners),
            Frame.WORLD,
            10.0,
            "step",
        ).orThrow().transformed(Transform.translation(Vec3(0.0, 0.0, 20.0)))
        return Booleans.union(block(), riser).orThrow()
    }

    /**
     * A step whose riser is turned about the vertical: the concave fillet's ball climbs the convex one along an ellipse,
     * sweeping a pipe that the front face cuts from the point where it touches it. The solid is valid, its mesh agrees,
     * the pipe is tangent to the wall, the convex fillet and the concave one where it meets them, and its volume runs on
     * into the square step's exact one as the riser straightens: beyond the riser's own growth of 150 mm³ per millimetre
     * of lean, the fillets change by less than a tenth of that.
     */
    @Test
    fun convexAndConcaveFilletsMeetingWhereTheirFacesAreNotSquareWrapAlongAnEllipse() {
        val r = 2.0
        val volumeAt = { lean: Double ->
            val stepped = leaningStep(lean)
            val meeting = edge(stepped, "box.top", "step.side1") + edge(stepped, "box.top", "box.side0")
            Blends.fillet(stepped, meeting, r, "f").orThrow()
        }
        val square = checkedProperties(volumeAt(0.0)).volume
        for (lean in listOf(0.1, 1.0, 5.0)) {
            val result = volumeAt(lean)
            val volume = checkedProperties(result).volume
            assertTrue(
                abs(volume - square - 150.0 * lean) < 0.1 * lean,
                "at a lean of $lean the fillets changed by ${volume - square - 150.0 * lean}",
            )
            val patch = result.faces.single { it.surface is dittocad.kernel.geometry.Pipe }
            for (edge in patch.edges.filter { it.curve !is dittocad.kernel.geometry.TouchingBranch }) {
                val neighbour = result.faces.single { it !== patch && edge in it.edges }
                for (t in (1..9).map { edge.start + (edge.end - edge.start) * it / 10 }) {
                    val p = edge.curve.point(t)
                    assertTrue((patch.normalAt(p) - neighbour.normalAt(p)).length < 1e-7, "the wrap meets ${neighbour.name} at an angle")
                }
            }
            val mesh = Tessellator().mesh(result).orThrow()
            val meshVolume = mesh.faces.sumOf { face ->
                (face.triangles.indices step 3).sumOf { t ->
                    val (p, q, w) = (0..2).map { face.positions[face.triangles[t + it]] }
                    (p dot (q cross w)) / 6
                }
            }
            assertTrue(kotlin.math.abs(meshVolume / volume - 1) < 2e-3, "mesh volume $meshVolume against $volume")
        }
    }

    @Test
    fun twoOfFourEdgesFilletedAtAVertexMeetInAMitreTheFourthFaceCuts() {
        val body = pyramid()
        val (first, second) = edge(body, "c0.bottom", "c1.bottom").single() to edge(body, "c1.bottom", "c2.bottom").single()
        val r = 1.5
        val filleted = Blends.fillet(body, listOf(first, second), r, "f").orThrow()
        val removed = Booleans.subtract(
            Booleans.subtract(body, sweptSection(body, first, r)).orThrow(),
            sweptSection(body, second, r),
        ).orThrow()
        assertNear(
            checkedProperties(removed).volume,
            checkedProperties(filleted).volume,
            what = "the fillets against their swept sections cut away",
        )
    }

    /** A pyramid whose four faces slope unevenly to an apex at (10, 15, 15), so fillets at its apex have balls meeting at no one point. */
    private fun unevenPyramid(): Body = listOf(
        Transform.rotation(Vec3.X, kotlin.math.atan(1.0)),
        Transform.rotation(Vec3.Y, -kotlin.math.atan(1.5)),
        Transform.translation(Vec3(0.0, 20.0, 0.0)) after Transform.rotation(Vec3.X, -kotlin.math.atan(3.0)),
        Transform.translation(Vec3(20.0, 0.0, 0.0)) after Transform.rotation(Vec3.Y, kotlin.math.atan(1.5)),
    ).mapIndexed { index, placement -> box(100.0, 100.0, 100.0, Vec3(-50.0, -50.0, 0.0), "c$index").transformed(placement) }
        .fold(block(20.0, 20.0, 20.0)) { body, cut -> Booleans.subtract(body, cut).orThrow() }

    /**
     * Every edge of the uneven pyramid filleted: the ball rolls round its apex over two corners of the cap the moved-in
     * planes leave, with a strip between the faces across the cap. The result is the inner pyramid grown by the radius,
     * whose volume and area Steiner's formula gives from the inner pyramid's own: V + rA + r²ΣLθ/2 + 4πr³/3.
     */
    @Test
    fun anUnevenPyramidRoundedAllOverRollsTheBallRoundItsApex() {
        val body = unevenPyramid()
        val sides = (0..3).map { "c$it.bottom" }
        val edges = sides.indices.flatMap { edge(body, sides[it], sides[(it + 1) % 4]) + edge(body, "box.bottom", sides[it]) }
        assertEquals(8, edges.size)
        val r = 1.0
        val inner = Polytope(
            listOf(
                Vec3(0.0, -1.0, 1.0) to 0.0,
                Vec3(-1.5, 0.0, 1.0) to 0.0,
                Vec3(0.0, 3.0, 1.0) to 60.0,
                Vec3(1.5, 0.0, 1.0) to 30.0,
                Vec3(0.0, 0.0, -1.0) to 0.0,
            )
                .map { (n, d) -> n.normalized() to d / n.length - r },
        )
        val volume = inner.volume + r * inner.area + r * r * inner.ridges / 2 + 4 * PI * r * r * r / 3
        val area = inner.area + r * inner.ridges + 4 * PI * r * r
        val rounded = Blends.fillet(body, edges, r, "f").orThrow()
        assertSolid(rounded, volume, area)
        assertEquals(
            6,
            rounded.faces.count {
                it.surface is dittocad.kernel.geometry.Sphere
            },
            "two ball patches at the apex, one at each base corner",
        )
        assertTrue(
            rounded.faces.any {
                it.name.value in setOf("f[c0.bottom|c2.bottom]", "f[c1.bottom|c3.bottom]")
            },
            "a strip across the cap",
        )
    }

    /** A convex polytope `n·p ≤ d` from its planes: its corners, faces, volume, area, and the sum over edges of length times turn. */
    private class Polytope(planes: List<Pair<Vec3, Double>>) {
        private val corners: List<Pair<Vec3, Set<Int>>> = planes.indices.flatMap { i ->
            (i + 1 until planes.size).flatMap { j -> (j + 1 until planes.size).map { k -> listOf(i, j, k) } }
        }.mapNotNull { (i, j, k) ->
            val (a, b, c) = listOf(planes[i], planes[j], planes[k])
            val det = a.first dot (b.first cross c.first)
            if (kotlin.math.abs(det) <
                1e-12
            ) {
                null
            } else {
                (
                    (b.first cross c.first) * a.second + (c.first cross a.first) * b.second +
                        (a.first cross b.first) * c.second
                    ) /
                    det
            }
        }.filter { p -> planes.all { (n, d) -> (n dot p) <= d + 1e-9 } }
            .fold(emptyList<Vec3>()) { kept, p -> if (kept.any { it.distanceTo(p) < 1e-9 }) kept else kept + p }
            .map { p -> p to planes.indices.filter { kotlin.math.abs((planes[it].first dot p) - planes[it].second) < 1e-9 }.toSet() }

        private val faceAreas: List<Pair<Double, Double>> = planes.indices.map { i ->
            val on = corners.filter { i in it.second }.map { it.first }
            val centre = on.reduce(Vec3::plus) / on.size.toDouble()
            val n = planes[i].first
            val u = n.anyPerpendicular()
            val v = n cross u
            val ring = on.sortedBy { kotlin.math.atan2((it - centre) dot v, (it - centre) dot u) }
            val area = (ring.indices.sumOf { (ring[it] - centre) cross (ring[(it + 1) % ring.size] - centre) dot n }) / 2
            area to planes[i].second
        }

        val area: Double = faceAreas.sumOf { it.first }
        val volume: Double = faceAreas.sumOf { (a, d) -> a * d } / 3
        val ridges: Double = planes.indices.sumOf { i ->
            (i + 1 until planes.size).sumOf { j ->
                val shared = corners.filter { i in it.second && j in it.second }.map { it.first }
                if (shared.size ==
                    2
                ) {
                    shared[0].distanceTo(shared[1]) * kotlin.math.acos((planes[i].first dot planes[j].first).coerceIn(-1.0, 1.0))
                } else {
                    0.0
                }
            }
        }
    }

    /**
     * A circular segment's arc and chord top edges both filleted meet at its corners in a seam where both balls' paths,
     * moved out towards their walls, cross. Over the top each point loses r − √(r² − m²), m the larger of how far it lies
     * beyond the arc's path circle and beyond the chord's path line: split where each is the larger, those integrate in
     * one variable each.
     */
    @Test
    fun anArcFilletMeetingAStraightOneAtACornerMeetsItInASeam() {
        val (radius, chord, height, r) = listOf(10.0, 4.0, 6.0, 1.5)
        val half = sqrt(radius * radius - chord * chord)
        val profile = Profile(
            ProfileLoop.Path(
                Vec2(chord, -half),
                listOf(Segment.ArcTo(Vec2(chord, half), Vec2(0.0, 0.0), counterclockwise = true), Segment.LineTo(Vec2(chord, -half))),
            ),
        )
        val segment = Solids.extrude(profile, Frame.WORLD, height, "seg").orThrow()
        val both = edge(segment, "seg.top", "seg.side0") + edge(segment, "seg.top", "seg.side1")
        val filleted = Blends.fillet(segment, both, r, "f").orThrow()
        val angle = acos(chord / radius)
        val before = height * radius * radius * (2 * angle - sin(2 * angle)) / 2
        val arcSide = simpson(0.0, PI / 2) { phi ->
            val rho = radius - r + r * sin(phi)
            (r - r * cos(phi)) * 2 * acos((chord + radius - rho) / rho) * rho * r * cos(phi)
        }
        val chordSide = simpson(0.0, PI / 2) { phi ->
            val x = chord + r - r * sin(phi)
            (r - r * cos(phi)) * 2 * sqrt((chord + radius - x) * (chord + radius - x) - x * x) * r * cos(phi)
        }
        assertNear(
            before - arcSide - chordSide,
            checkedProperties(filleted).volume,
            what = "an arc's fillet and a chord's meeting in seams",
        )
    }

    /**
     * A lens, two discs of radius R whose centres lie D apart, filleted along both its top arcs: they meet at its corners in
     * seams. A point at distance ρ from one centre lies beyond that arc's path by ρ − (R − r), and that arc is the deeper
     * one where the other centre is no nearer than ρ by the law of cosines: an angle of 2 acos((ρ² + D² − ρ²)/(2ρD)) = 2
     * acos(D / 2ρ) round each centre.
     */
    @Test
    fun twoArcFilletsMeetingAtACornerMeetInASeam() {
        val (radius, apart, height, r) = listOf(10.0, 12.0, 5.0, 1.5)
        val half = sqrt(radius * radius - apart * apart / 4)
        val profile = Profile(
            ProfileLoop.Path(
                Vec2(apart / 2, -half),
                listOf(
                    Segment.ArcTo(Vec2(apart / 2, half), Vec2(0.0, 0.0), counterclockwise = true),
                    Segment.ArcTo(Vec2(apart / 2, -half), Vec2(apart, 0.0), counterclockwise = true),
                ),
            ),
        )
        val lens = Solids.extrude(profile, Frame.WORLD, height, "lens").orThrow()
        val both = edge(lens, "lens.top", "lens.side0") + edge(lens, "lens.top", "lens.side1")
        val filleted = Blends.fillet(lens, both, r, "f").orThrow()
        val angle = acos(apart / (2 * radius))
        val before = height * radius * radius * (2 * angle - sin(2 * angle))
        val perArc = simpson(0.0, PI / 2) { phi ->
            val rho = radius - r + r * sin(phi)
            (r - r * cos(phi)) * 2 * acos(apart / (2 * rho)) * rho * r * cos(phi)
        }
        assertNear(before - 2 * perArc, checkedProperties(filleted).volume, what = "two arcs' fillets meeting in seams")
    }

    /**
     * A box's upright filleted, then only the quarter circle it leaves on the top: the arc runs on smoothly into the two
     * straight edges beside it. Alone its fillet runs out along the edges it runs on into, which are left sharp: it
     * takes its section turned the quarter turn and, at each end, what a fillet easing from its size to nothing over
     * the stretch the kernel's rule gives it takes ([MatrixSweep.easedTaken]). With its tangent chain the fillet follows them to the box's
     * corners, as picking all three would (396b).
     */
    @Test
    fun aFilletOnAnArcFollowsTheEdgesItRunsOnIntoSmoothly() {
        val (r1, r2) = 5.0 to 2.0
        val body = block()
        val rounded = Blends.fillet(body, edge(body, "box.side0", "box.side1"), r1, "v").orThrow()
        val top = rounded.faceNamed(FaceName("box.top"))!!.edges
        val arc = top.filter { it.curve !is Line }
        assertEquals(1, arc.size)
        val chain = arc + edge(rounded, "box.top", "box.side0") + edge(rounded, "box.top", "box.side1")
        val before = 24000.0 - filletSection(r1, PI / 2) * 20.0
        val path = (40.0 - r1) + (30.0 - r1) + PI / 2 * (r1 - sectionCentroid(r2))
        val alone = checkedProperties(Blends.fillet(rounded, arc, r2, "t").orThrow())
        val runOuts = 2 * MatrixSweep.easedTaken(EasedStretch.lengthFor(Ease(r2, 0.0, 25.0, roundRoom = 25.0 * 0.45)), r2, 0.0, true)
        assertNear(before - filletSection(r2, PI / 2) * PI / 2 * (r1 - sectionCentroid(r2)) - runOuts, alone.volume, what = "the arc alone")
        val picked = checkedProperties(Blends.fillet(rounded, arc, r2, "t", chain = true).orThrow())
        assertNear(before - filletSection(r2, PI / 2) * path, picked.volume, what = "the arc and the straight edges it runs on into")
        assertNear(checkedProperties(Blends.fillet(rounded, chain, r2, "t").orThrow()).volume, picked.volume)
        // A chain ends at a corner: the top's other edges, square to these, are not blended.
        val chamfered = Blends.chamfer(rounded, edge(rounded, "box.top", "box.side0"), 1.0, "c", chain = true).orThrow()
        assertEquals(3, chamfered.faces.count { it.name.value.startsWith("c") }, "the straight edge, the arc and the edge after it")
    }

    /**
     * A box's top front edge runs on in line into the front edge of a ramp beside it, whose top slopes away from it: the
     * edges continue, the faces beside them do not, so the chain stops there and the fillet is the edge's alone (report
     * 396a's Wabeco solid ran a chain on past such a vertex, into a groove).
     */
    @Test
    fun aChainStopsWhereTheFacesBesideItsEdgesTurn() {
        val ramp = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(Vec2(30.0, 0.0), Vec2(30.0, 10.0), Vec2(0.0, 20.0), Vec2(0.0, 0.0)).map(Segment::LineTo),
            ),
        )
        val beside = Solids.extrude(ramp, Frame(Vec3(40.0, 0.0, 0.0), Vec3.Y, Vec3.Z), 20.0, "ramp").orThrow()
        val body = Booleans.union(block(), beside).orThrow()
        val inLine = body.edges.filter { edge ->
            edge.curve is Line && edge.midpoint.let { abs(it.y) < 1e-9 && abs(it.z - 20.0) < 1e-9 }
        }
        assertEquals(2, inLine.size, "the box's top front edge, and the ramp's front edge in line with it beyond x = 40")
        val front = inLine.filter { it.midpoint.x < 40.0 }
        val alone = Blends.fillet(body, front, 1.0, "f")
        val chained = Blends.fillet(body, front, 1.0, "f", chain = true)
        assertEquals(properties(alone).volume, properties(chained).volume, "the chain is the edge alone")
    }

    /** Round a whole circle a radius running from 1 to 2 would have to jump back to 1 where it started. */
    @Test
    fun aFilletOfVaryingRadiusRoundAWholeRimIsRefusedAsInvalid() {
        val disc = cylinder(10.0, 5.0)
        val outcome = assertIs<Outcome.Failed>(Blends.filletVarying(disc, edge(disc, "cylinder.top", "cylinder.side0"), 1.0, 2.0, "f"))
        assertEquals(FailureKind.INVALID_INPUT, outcome.failure.kind, outcome.failure.message)
    }

    private fun simpson(from: Double, to: Double, f: (Double) -> Double): Double {
        val steps = 4000
        val h = (to - from) / steps
        return (0..steps).sumOf { i ->
            f(from + h * i) * if (i == 0 || i == steps) {
                1.0
            } else if (i % 2 == 1) {
                4.0
            } else {
                2.0
            }
        } * h / 3
    }
}
