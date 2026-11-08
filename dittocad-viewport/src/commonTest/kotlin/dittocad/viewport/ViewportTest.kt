package dittocad.viewport

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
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
            listOf("2286.903 mm²", "40 mm", "60 mm", "Ø 12 mm"),
            shown.map { it.text }.sorted(),
            "60 x 40 less the 12 mm hole",
        )
        shown.filterIsInstance<Annotation.Span>().mapNotNull { span -> span.away?.let { (span.from + span.to) / 2.0 + it } }
            .forEach { beside -> assertTrue(beside.x !in 0.0..60.0 || beside.y !in 0.0..40.0, "$beside is off the face") }
    }

    @Test
    fun sizesAreWrittenToTheMicrometreWithoutExponentsOrStrayDigits() {
        val values = listOf(0.1 + 0.2, 1e7, 2286.9026, -0.0004, -1.5, 12.0)
        assertEquals(listOf("0.3", "10000000", "2286.903", "0", "-1.5", "12"), values.map(::decimal))
    }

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
    fun orbitingKeepsTheTargetAndDistanceAndStopsShortOfThePoles() {
        val camera = Camera.framing(plate.bounds)
        val turned = camera.orbited(0.7, 10.0)
        assertEquals(camera.target, turned.target)
        assertTrue(abs(turned.eye.distanceTo(turned.target) - camera.distance) < 1e-9)
        assertEquals(1.5, turned.pitch)
    }
}
