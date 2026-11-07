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
    fun theHoleWallReportsItsDiameterAndAxisAngles() {
        val wall = plate.faces.single { it.name == FaceName("drill.side0") }
        val shown = inspect(FaceKey("plate", wall)).associate { it.label to it.value }
        assertEquals("12 mm", shown["diameter"])
        assertEquals("(0, 0, 1)", shown["axis"])
        assertEquals("0°", shown["axis to Z"])
        assertEquals("90°", shown["axis to X"])
    }

    @Test
    fun theTopFaceReportsItsNormalAreaAndAxisAngles() {
        val top = plate.faces.single { it.name == FaceName("plate.top") }
        val shown = inspect(FaceKey("plate", top)).associate { it.label to it.value }
        assertEquals("(0, 0, 1)", shown["normal"])
        assertEquals("0°", shown["normal to Z"])
        assertEquals("90°", shown["normal to Y"])
        assertEquals("2286.903 mm²", shown["area"], "60 x 40 less the 12 mm hole")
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
