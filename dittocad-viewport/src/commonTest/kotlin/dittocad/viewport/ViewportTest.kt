package dittocad.viewport

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.numbers.LengthUnit
import dittocad.numbers.Notation
import dittocad.numbers.floatingPointArtifacts
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ViewportTest {
    private val plate: Body = Booleans.subtract(
        Solids.box(Vec3(60.0, 40.0, 20.0), "plate").orThrow(),
        Solids.cylinder(6.0, 40.0, "drill", Frame(Vec3(30.0, 20.0, -10.0), Vec3.X, Vec3.Y)).orThrow(),
    ).orThrow()

    private fun scene(vararg bodies: Pair<String, Body>) = Scene(
        bodies.map { (id, body) ->
            SceneBody(id, body, Tessellator(0.02).mesh(body).orThrow(), Rgb(150, 160, 175))
        },
    )

    /**
     * Every sampled pixel where the identity buffer and an exact pick on the B-rep disagree lies within one pixel of a
     * place where the buffer changes face: rasterising decides pixels on a boundary, exact picking does not.
     */
    @Test
    fun theIdentityBufferAgreesWithExactPickingAwayFromFaceBoundaries() {
        val scene = scene("plate" to plate)
        val camera = Camera.framing(plate.bounds)
        val width = 160
        val height = 120
        val frame = Rasterizer().render(scene, camera, width, height)
        var compared = 0
        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                val buffered = scene.keyOf(frame.idAt(x, y))
                val exact = pickExact(scene, camera.ray(x + 0.5, y + 0.5, width, height))
                if (buffered == null && exact == null) continue
                compared++
                if (buffered == exact) continue
                val neighbours = (-1..1).flatMap { dy -> (-1..1).map { dx -> frame.idAt(x + dx, y + dy) } }.toSet()
                assertTrue(
                    neighbours.size > 1,
                    "pixel ($x, $y) disagrees inside a face: buffer $buffered, exact $exact",
                )
            }
        }
        assertTrue(compared > 2000, "the plate covers too little of the image: $compared pixels")
    }

    @Test
    fun theHoleWallShowsItsDiameterOnceAcrossARimSquareToTheView() {
        val wall = plate.faces.single { it.name == FaceName("drill.side0") }
        val view = Vec3(1.0, 1.0, -1.0)
        val shown = annotate(FaceKey("plate", wall), view)
        assertEquals(listOf("Ø 12 mm"), shown.map { it.text }, "the two rims are one size")
        shown.filterIsInstance<Annotation.Span>().forEach { span ->
            val across = span.to - span.from
            assertEquals(null, span.away, "a diameter is drawn on its circle")
            assertTrue(abs(across.length - 12.0) < 1e-9 && abs(across dot Vec3.Z) < 1e-9 && abs(across dot view) < 1e-9)
        }
    }

    @Test
    fun theTopFaceShowsItsLengthAndWidthBesideItsEdgesTheHolesDiameterAndTheArea() {
        val top = plate.faces.single { it.name == FaceName("plate.top") }
        val shown = annotate(FaceKey("plate", top), Vec3(0.0, 0.0, -1.0))
        assertEquals(
            listOf("2286.9027 mm²", "40 mm", "60 mm", "Ø 12 mm"),
            shown.map { it.text }.sorted(),
            "60 x 40 less the 12 mm hole",
        )
        shown.filterIsInstance<Annotation.Span>().mapNotNull { span -> span.away?.let { (span.from + span.to) / 2.0 + it } }
            .forEach { beside -> assertTrue(beside.x !in 0.0..60.0 || beside.y !in 0.0..40.0, "$beside is off the face") }
    }

    @Test
    fun everySizeOnTheModelIsWrittenWithoutFloatingPointArtifacts() {
        val block = Solids.box(Vec3(40.1, 30.3, 20.7), "box", Frame(Vec3(100.1, 0.2, 0.3), Vec3.X, Vec3.Y)).orThrow()
        val top = (0..3).flatMap { Blends.edgesBetween(block, FaceName("box.top"), FaceName("box.side$it")) }
        val rounded = Blends.fillet(block, top, 2.7, "round").orThrow()
        val rod = Solids.cylinder(0.35, 12.7, "rod", Frame(Vec3(-50.0, 0.1, 0.0), Vec3(0.6, 0.8, 0.0), Vec3.Z)).orThrow()
        val texts = listOf("plate" to plate, "rounded" to rounded, "rod" to rod).flatMap { (id, body) ->
            body.faces.flatMap { face ->
                listOf(Vec3(0.0, 0.0, -1.0), Vec3(1.0, 1.0, -1.0), Vec3(-0.3, 0.7, 0.2)).flatMap { view ->
                    annotate(FaceKey(id, face), view).map { it.text } + annotate(FaceKey(id, face), view, notation = inches).map { it.text }
                }
            }
        } + clearance(0.1 + 0.2, Vec3.ZERO, Vec3.X, 0.02).text
        assertTrue(texts.size > 30, "${texts.size} sizes")
        texts.forEach { assertEquals(emptyList(), floatingPointArtifacts(it), it) }
        assertTrue("0.3 mm ± 0.02 mm" in texts && "Ø 0.7 mm" in texts && "30.3 mm" in texts, texts.toString())
    }

    @Test
    fun sizesAreWrittenInTheUnitsAsked() {
        val top = plate.faces.single { it.name == FaceName("plate.top") }
        val shown = annotate(FaceKey("plate", top), Vec3(0.0, 0.0, -1.0), notation = inches).map { it.text }.sorted()
        assertEquals(listOf("1.574803 in", "2.362205 in", "3.5447 in²", "Ø 0.472441 in"), shown)
    }

    private val inches = Notation(lengthUnit = LengthUnit.INCH)

    @Test
    fun theClearanceBetweenTwoBlocksIsMeasuredBetweenTheirNearestPoints() {
        val a = Solids.box(Vec3(10.0, 10.0, 10.0), "a").orThrow()
        val b = Solids.box(Vec3(10.0, 10.0, 10.0), "b", Frame(Vec3(17.0, 3.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val (distance, from, to) = meshClearance(Tessellator().mesh(a).orThrow(), Tessellator().mesh(b).orThrow())
        assertTrue(abs(distance - 7.0) < 1e-9, "distance $distance")
        assertTrue(abs(from.x - 10.0) < 1e-9 && abs(to.x - 17.0) < 1e-9)
    }

    @Test
    fun theClearanceFromACylinderIsWithinTheMeshTolerance() {
        val chord = 0.01
        val rod = Solids.cylinder(5.0, 10.0, "rod", Frame.WORLD).orThrow()
        val block = Solids.box(Vec3(10.0, 10.0, 10.0), "block", Frame(Vec3(9.0, 4.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val exact = Vec3(9.0, 4.0, 0.0).let { corner ->
            sqrt(corner.x * corner.x + corner.y * corner.y) -
                5.0
        }
        val (distance, _, _) = meshClearance(
            Tessellator(chord).mesh(rod).orThrow(),
            Tessellator(chord).mesh(block).orThrow(),
        )
        assertTrue(
            distance >= exact - 1e-9 && distance <= exact + chord,
            "mesh distance $distance against exact $exact",
        )
    }

    @Test
    fun orbitingKeepsTheTargetAndDistanceAndStopsAtThePoles() {
        val camera = Camera.framing(plate.bounds)
        val turned = camera.orbited(0.7, 10.0)
        assertEquals(camera.target, turned.target)
        assertTrue(abs(turned.eye.distanceTo(turned.target) - camera.distance) < 1e-9)
        assertEquals(PI / 2, turned.pitch)
    }

    @Test
    fun aViewStraightDownLooksAlongZWithXToTheRightAndTheFrontAtTheBottom() {
        val top = Camera.framing(plate.bounds).turnedTo(Vec3.Z)
        assertTrue((top.facing - Vec3.Z).length < 1e-12, "the eye is straight above the target")
        val right = top.onScreen(Vec3.X)
        val up = top.onScreen(Vec3.Y)
        assertTrue(abs(right.x - 1) < 1e-12 && abs(right.y) < 1e-12, "X runs to the right: $right")
        assertTrue(abs(up.y - 1) < 1e-12 && abs(up.x) < 1e-12, "Y, away from the front, runs up: $up")
        val pixel = top.project(top.target, 200, 100)!!.pixel
        assertTrue(abs(pixel.x - 100) < 1e-9 && abs(pixel.y - 50) < 1e-9, "the target stays in the middle")
    }

    @Test
    fun panningMovesWhatIsAtTheTargetWithThePointer() {
        val camera = Camera.framing(plate.bounds)
        val panned = camera.panned(30.0, -20.0, 400)
        val pixel = panned.project(camera.target, 600, 400)!!.pixel
        assertTrue(abs(pixel.x - 330) < 1e-6 && abs(pixel.y - 180) < 1e-6, "$pixel")
    }

    @Test
    fun zoomingKeepsWhatIsUnderThePointerOnTheTargetsPlaneUnderIt() {
        val camera = Camera.framing(plate.bounds)
        val ray = camera.ray(450.0, 120.0, 600, 400)
        val under = ray.origin + ray.direction * (camera.distance / (ray.direction dot (camera.target - camera.eye).normalized()))
        val zoomed = camera.zoomed(0.5, 450.0, 120.0, 600, 400)
        val pixel = zoomed.project(under, 600, 400)!!.pixel
        assertTrue(abs(pixel.x - 450) < 1e-6 && abs(pixel.y - 120) < 1e-6, "$pixel")
        assertTrue(abs(zoomed.distance - camera.distance / 2) < 1e-9)
    }

    @Test
    fun marksBlendAFacesPixelsTowardsTheirColourAndLeaveTheRestAlone() {
        val frame = RenderedFrame(2, 1, intArrayOf(Rgb(100, 100, 100).argb(), Rgb(10, 20, 30).argb()), intArrayOf(1, 0), DoubleArray(2))
        val marked = frame.marked(listOf(null, Mark(Rgb(200, 0, 100), 0.5)))
        assertEquals(Rgb(150, 50, 100).argb(), marked[0])
        assertEquals(frame.colors[1], marked[1], "the background is not marked")
    }
}
