package dittocad.model

import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.evaluation.Volume
import dittocad.model.evaluation.plane
import dittocad.model.evaluation.standingPlane
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A volume whose motion reflects, a mirror image read through its source's one solid, answers as the image laid out
 * does: a flat face's plane faces outward with the same frame (a sketch on it keeps its side), and a draft read where
 * the solid stands tapers the image as drafting the laid-out image does. Frames are never carried by hand.
 */
class MirroredVolumeReadsTest {
    private val block = Solids.box(Vec3(10.0, 8.0, 6.0), "b", Frame(Vec3(2.0, 1.0, 0.5), Vec3.X, Vec3.Y)).orThrow()
    private val mirror = Transform.reflection(Vec3(20.0, 0.0, 0.0), Vec3(1.0, 0.3, 0.2).normalized()) after
        Transform.rotation(Vec3.Z, 0.4, Vec3.ZERO)
    private val volume = Volume.of(block, mirror)
    private val laidOut: Body = volume.laidOut()

    @Test
    fun aMirroredFlatFacesPlaneIsTheLaidOutImagesPlane() {
        assertTrue(volume.reflects, "the motion reflects")
        block.faces.forEach { face ->
            val plane = (face.surface as Plane).frame
            val read = volume.plane(plane)
            val image = (laidOut.faces.single { it.name == face.name }.surface as Plane).frame
            assertTrue(read.origin.distanceTo(image.origin) < 1e-9, "${face.name}: the same origin")
            assertTrue(
                read.x.distanceTo(image.x) < 1e-9 && read.y.distanceTo(image.y) < 1e-9,
                "${face.name}: the same frame: $read, $image",
            )
            val outward = if (face.forward) read.z else -read.z
            val middle = laidOut.faces.single { it.name == face.name }.edges.map { it.midpoint }.reduce(Vec3::plus) * 0.25
            assertTrue(outward dot (middle - laidOut.properties.centroid) > 0.0, "${face.name}: still facing out of the image")
            val back = volume.standingPlane(read)
            assertTrue(
                back.z.distanceTo(plane.z) < 1e-9 && back.origin.distanceTo(plane.origin) < 1e-9,
                "${face.name}: read back as it stood",
            )
        }
    }

    @Test
    fun aDraftReadWhereAMirroredSolidStandsTapersAsTheLaidOutImage() {
        val sides = block.faces.filter { abs((it.surface as Plane).frame.z.z) < 0.5 }.map { it.name }.toSet<FaceName>()
        val neutral = Frame(mirror.point(Vec3(2.0, 1.0, 0.5)), mirror.direction(Vec3.X), mirror.direction(Vec3.Y))
            .let { Frame(it.origin, it.x, -it.y) }
        val angle = 5.0 * PI / 180.0
        val standing = Shells.draft(block, sides, angle, volume.standingPlane(neutral)).orThrow()
        val image = Shells.draft(laidOut, sides, angle, neutral).orThrow()
        val read = Volume.of(standing, mirror).laidOut()
        assertTrue(abs(read.properties.volume - image.properties.volume) < 1e-6 * image.properties.volume, "the same volume")
        assertTrue(
            read.bounds.min.distanceTo(image.bounds.min) < 1e-6 && read.bounds.max.distanceTo(image.bounds.max) < 1e-6,
            "the same shape",
        )
    }
}
