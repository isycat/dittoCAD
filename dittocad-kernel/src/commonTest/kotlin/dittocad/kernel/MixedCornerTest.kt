package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TorusSection
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Blends of both kinds meeting at a corner of three faces, each against a hand-worked volume. */
class MixedCornerTest {
    private fun block() = box(40.0, 30.0, 20.0, name = "box")

    private fun edge(body: Body, a: String, b: String) = Blends.edgesBetween(body, FaceName(a), FaceName(b))

    /** A box with a step on its left half: its riser's foot is concave, its front edges convex. */
    private fun stepped() = Booleans.union(block(), box(20.0, 30.0, 10.0, Vec3(0.0, 0.0, 20.0), "step")).orThrow()

    /** A post on a plate: its foot concave, its uprights convex. */
    private fun post() =
        Booleans.union(box(40.0, 30.0, 10.0, name = "box"), box(10.0, 10.0, 10.0, Vec3(15.0, 10.0, 10.0), "post")).orThrow()

    /** The section a fillet of radius [r] takes from a right-angled wedge: a square of side r less a quarter disc. */
    private fun filletSection(r: Double) = r * r * (1 - PI / 4)

    /**
     * The volume a fillet of radius [r] takes from, or adds to, a quarter turn round an axis it keeps r from: its section,
     * a square of side r less a quarter disc, turned through π/2 about the axis, by Pappus, at its centroid's distance.
     */
    private fun quarterTurn(r: Double) = PI / 2 * r * r * r * (11.0 / 6.0 - PI / 2)

    /** Every edge of [patch] but those [cut] across it meets the face beyond it without a crease. */
    private fun assertSmooth(body: Body, patch: Face, cut: (Edge) -> Boolean = { false }) {
        for (edge in patch.edges.filterNot(cut)) {
            val neighbour = body.faces.single { it !== patch && edge in it.edges }
            for (t in (1..9).map { edge.start + (edge.end - edge.start) * it / 10 }) {
                val p = edge.curve.point(t)
                assertTrue(
                    (patch.normalAt(p) - neighbour.normalAt(p)).length < 1e-9,
                    "the corner meets ${neighbour.name} at an angle at $p",
                )
            }
        }
    }

    private fun assertMeshAgrees(body: Body) {
        val mesh = Tessellator().mesh(body).orThrow()
        val meshVolume = mesh.faces.sumOf { face ->
            (face.triangles.indices step 3).sumOf { t ->
                val (p, q, w) = (0..2).map { face.positions[face.triangles[t + it]] }
                (p dot (q cross w)) / 6
            }
        }
        val volume = checkedProperties(body).volume
        assertTrue(abs(meshVolume / volume - 1) < 2e-3, "mesh volume $meshVolume against $volume")
    }

    /**
     * All three edges at the step's corner filleted, the riser's foot concave and the two front edges convex: the front
     * fillets come round the concave one's end in a torus, as if the foot were filleted first and the front's outline
     * then followed. Its full length adds 30 sections; the front fillets take theirs on to the torus, and the torus a
     * quarter turn about the foot's axis.
     */
    @Test
    fun aStepsCornerWithAllThreeEdgesFilletedComesRoundTheConcaveOneInATorus() {
        val r = 2.0
        val stepped = stepped()
        val all = edge(stepped, "box.top", "step.side1") + edge(stepped, "box.top", "box.side0") + edge(stepped, "step.side1", "box.side0")
        val section = filletSection(r)
        val result = Blends.fillet(stepped, all, r, "f").orThrow()
        val expected = 30000.0 + section * (30.0 - (20.0 - r) - (10.0 - r)) - quarterTurn(r)
        assertNear(expected, checkedProperties(result).volume, what = "the filler, less the front fillets and the quarter turn")
        val patch = result.faces.single { it.surface is Torus }
        assertSmooth(result, patch)
        assertMeshAgrees(result)
    }

    /** [quarterTurn] about an axis the section of radius [r] keeps [from] away from. */
    private fun quarterTurn(r: Double, from: Double): Double {
        val disc = PI * r * r / 4
        return PI / 2 * (r * r * (from + r / 2) - disc * (from + r - 4 * r / (3 * PI)))
    }

    private fun stepFront(body: Body, foot: Double, plate: Double, riser: Double): Map<Edge, Double> =
        edge(body, "box.top", "step.side1").associateWith { foot } +
            edge(body, "box.top", "box.side0").associateWith { plate } +
            edge(body, "step.side1", "box.side0").associateWith { riser }

    /** The concave fillet's size is its own: the front fillets, of one size, come round it in a torus that much wider. */
    @Test
    fun aStepsFrontFilletsComeRoundAConcaveOneOfAnotherSize() {
        for ((foot, front) in listOf(2.0 to 4.0, 4.0 to 2.0, 1.0 to 5.0)) {
            val stepped = stepped()
            val result = Blends.filletEach(stepped, stepFront(stepped, foot, front, front), "f").orThrow()
            val lengths = (20.0 - foot) + (10.0 - foot)
            val expected = 30000.0 + filletSection(foot) * 30.0 - filletSection(front) * lengths - quarterTurn(front, foot)
            assertNear(expected, checkedProperties(result).volume, what = "$front round $foot")
            assertSmooth(result, result.faces.single { it.surface is Torus })
            assertMeshAgrees(result)
        }
    }

    /**
     * Three sizes, the foot's and either front edge's: the larger front ball comes round the foot's fillet in a torus, and the
     * smaller one rolls on over that torus, to a point. No two of the faces meet at an angle.
     */
    @Test
    fun aStepsFrontFilletsOfTwoSizesRunIntoEachOtherRoundTheConcaveOne() {
        for (foot in SIZES) {
            for ((plate, riser) in SIZES.flatMap { a -> (SIZES - a).map { a to it } }) {
                val stepped = Booleans.union(
                    box(60.0, 50.0, 30.0, name = "box"),
                    box(25.0, 50.0, 20.0, Vec3(0.0, 0.0, 30.0), "step"),
                ).orThrow()
                val result = Blends.filletEach(stepped, stepFront(stepped, foot, plate, riser), "f").orThrow()
                checkedProperties(result)
                val pipe = result.faces.single { it.surface is Pipe }
                assertEquals(3, pipe.edges.size, "the smaller ball's face runs out to a point")
                assertEquals(minOf(plate, riser), (pipe.surface as Pipe).radius)
                assertSmooth(result, pipe)
                assertSmooth(result, result.faces.single { it.surface is Torus })
                assertMeshAgrees(result)
            }
        }
    }

    /**
     * A post on a plate with its foot and its uprights filleted: at each corner of its foot the concave fillets come round
     * the upright's convex one in a torus. The uprights take their sections all the way up, the foot's fillets add theirs
     * between the tori, and each torus adds a quarter turn about its upright's axis.
     */
    @Test
    fun aPostsFootAndUprightsFilletedComeRoundEachUprightInATorus() {
        val r = 2.0
        val post = post()
        val foot = (0..3).flatMap { edge(post, "box.top", "post.side$it") }
        val uprights = (0..3).flatMap { edge(post, "post.side$it", "post.side${(it + 1) % 4}") }
        val section = filletSection(r)
        val result = Blends.fillet(post, foot + uprights, r, "f").orThrow()
        val expected = 13000.0 - 4 * section * 10.0 + 4 * section * (10.0 - 2 * r) + 4 * quarterTurn(r)
        assertNear(expected, checkedProperties(result).volume, what = "the uprights' fillets, the foot's and four quarter turns")
        val tori = result.faces.filter { it.surface is Torus }
        assertEquals(4, tori.size)
        tori.forEach { assertSmooth(result, it) }
        assertMeshAgrees(result)
    }

    /**
     * The step's three edges chamfered: the riser's foot first, then the front's outline, a line, the foot's chamfer's
     * slanted end and a line. The front chamfers take a strip d − depth wide at each depth along that outline, whose
     * corners are reflex, so their mitres reach out by w tan 22.5°: ∫ (L w + 2 w² tan 22.5°) dw over the distance,
     * from the filler's 15 d².
     */
    @Test
    fun aStepsCornerWithAllThreeEdgesChamferedMitresIntoAFacet() {
        val d = 2.0
        val stepped = stepped()
        val all = edge(stepped, "box.top", "step.side1") + edge(stepped, "box.top", "box.side0") + edge(stepped, "step.side1", "box.side0")
        val outline = (20.0 - d) + sqrt(2.0) * d + (10.0 - d)
        val front = outline * d * d / 2 + 2 * (sqrt(2.0) - 1) * d * d * d / 3
        val result = Blends.chamfer(stepped, all, d, "c").orThrow()
        assertNear(30000.0 + 15 * d * d - front, checkedProperties(result).volume, what = "the filler less the front's mitred strip")
        assertMeshAgrees(result)
    }

    /**
     * The post's foot and uprights chamfered: the uprights take their prisms all the way up, and the foot's chamfers add
     * a strip along the outline the uprights leave, whose eight corners are reflex seen from the plate, so the strip's
     * mitres reach out there too.
     */
    @Test
    fun aPostsFootAndUprightsChamferedMitreIntoAFacetAtEachCorner() {
        val d = 2.0
        val post = post()
        val foot = (0..3).flatMap { edge(post, "box.top", "post.side$it") }
        val uprights = (0..3).flatMap { edge(post, "post.side$it", "post.side${(it + 1) % 4}") }
        val outline = 4 * (10.0 - 2 * d) + 4 * sqrt(2.0) * d
        val strip = outline * d * d / 2 + 8 * (sqrt(2.0) - 1) * d * d * d / 3
        val result = Blends.chamfer(post, foot + uprights, d, "c").orThrow()
        assertNear(
            13000.0 - 4 * d * d / 2 * 10.0 + strip,
            checkedProperties(result).volume,
            what = "the uprights' prisms less, the foot's strip more",
        )
        assertMeshAgrees(result)
    }

    /**
     * A convex chamfer of length [convex] and a concave one of length [concave] meeting at a square corner, the concave
     * climbing over the convex: the convex prism goes whole; the concave one is mitred where it meets the facet, its
     * centroid there d + (1 − √2) d / 3 along from the corner; the facet adds a prism of d²/2 along a centroid line
     * (2/3)(2√2 − 1) d long, between the mitre and the face that cuts it.
     */
    private fun climbing(convex: Double, concave: Double, d: Double) =
        -d * d / 2 * convex + d * d / 2 * (concave - d - (1 - sqrt(2.0)) * d / 3) + d * d * d / 3 * (2 * sqrt(2.0) - 1)

    @Test
    fun aConcaveChamferClimbsOverAConvexOneInAFacet() {
        val d = 2.0
        val stepped = stepped()
        val meeting = edge(stepped, "box.top", "step.side1") + edge(stepped, "box.top", "box.side0")
        val result = Blends.chamfer(stepped, meeting, d, "c").orThrow()
        assertNear(30000.0 + climbing(20.0, 30.0, d), checkedProperties(result).volume, what = "a step's foot over its front edge")
        assertMeshAgrees(result)
        val post = post()
        val corner = edge(post, "box.top", "post.side0") + edge(post, "post.side0", "post.side1")
        val climbed = Blends.chamfer(post, corner, d, "c").orThrow()
        assertNear(13000.0 + climbing(10.0, 10.0, d), checkedProperties(climbed).volume, what = "a post's foot over its upright")
        assertMeshAgrees(climbed)
    }

    /**
     * A post's foot filleted with one of its uprights: the concave fillet wraps the convex one in a torus, which the
     * upright's other face cuts, as at a step, but the third edge, the other side's foot, is concave, so it now runs past
     * the corner to the torus. The corner adds what the step's wrap does: at w across, a disc of 2r − √(r² − w²).
     */
    @Test
    fun aConcaveFilletWrapsAConvexOneAtAPostsFoot() {
        val r = 2.0
        val post = post()
        val corner = edge(post, "box.top", "post.side0") + edge(post, "post.side0", "post.side1")
        val reach = { rho: Double -> r / 2 * sqrt(rho * rho - r * r) + rho * rho / 2 * asin(r / rho) }
        val wrap = simpson(0.0, PI / 2) { theta -> (reach(r * (2 - sin(theta))) - r * r) * r * sin(theta) }
        val result = Blends.fillet(post, corner, r, "f").orThrow()
        assertNear(13000.0 + wrap, checkedProperties(result).volume, what = "the upright's fillet less, the foot's more, and the wrap")
        assertSmooth(result, result.faces.single { it.surface is Torus }) { it.curve is TorusSection }
        assertMeshAgrees(result)
    }

    private fun simpson(from: Double, to: Double, f: (Double) -> Double): Double {
        val n = 2000
        val h = (to - from) / n
        return h / 3 * (f(from) + f(to) + (1 until n).sumOf { (if (it % 2 == 1) 4 else 2) * f(from + it * h) })
    }

    /** The step with its front face leaning back by [lean] about its bottom edge: the riser's foot is not square to it. */
    private fun leaningFront(lean: Double): Body {
        val cut = box(100.0, 100.0, 100.0, Vec3(-30.0, -100.0, -30.0), "cut").transformed(Transform.rotation(Vec3.X, -lean))
        return Booleans.subtract(stepped(), cut).orThrow()
    }

    /**
     * The step's three edges filleted with its front leaning back: the front fillets' balls come round the foot's fillet
     * along an ellipse, sweeping a pipe. The solid is valid, its mesh agrees, the pipe meets every face round it without
     * a crease, and what the fillets change runs on into the square corner's exact change as the front straightens, at a
     * steady rate: the same per radian of lean within a tenth between a thousandth and a hundredth of a radian.
     */
    @Test
    fun aStepsCornerWhoseFrontLeansComesRoundTheConcaveFilletAlongAnEllipse() {
        val r = 2.0
        val square = filletSection(r) * (30.0 - (20.0 - r) - (10.0 - r)) - quarterTurn(r)
        val leans = listOf(0.001, 0.01, 0.05)
        val rates = leans.map { lean ->
            val body = leaningFront(lean)
            val all = edge(body, "box.top", "step.side1") + edge(body, "box.top", "cut.side2") + edge(body, "step.side1", "cut.side2")
            val result = Blends.fillet(body, all, r, "f").orThrow()
            assertSmooth(result, result.faces.single { it.surface is Pipe })
            assertMeshAgrees(result)
            (checkedProperties(result).volume - checkedProperties(body).volume - square) / lean
        }
        assertTrue(abs(rates[0] - rates[1]) < 0.1 * abs(rates[1]), "the change per radian of lean: $rates")
        assertTrue(rates.all { abs(it) < 30.0 }, "the change per radian of lean: $rates")
    }

    private companion object {
        val SIZES = listOf(2.0, 3.0, 4.0)
    }
}
