package dittocad.model

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.RotationAxis
import dittocad.model.evaluation.Measures
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.Turning
import dittocad.model.evaluation.Volume
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A face of a mirror image turned where the image's solid stands, its source's, turns as turning the image laid out
 * does, for every kind of line it turns about: a line carried in from the part, a round face's axis, a flat face's own
 * x and y axes, and a straight edge on the face turned or off it.
 */
class MirroredFaceTurnsTest {
    private val id = BodyId("B1")
    private val block: Body = Booleans.subtract(
        Solids.box(Vec3(20.0, 10.0, 10.0), "b", Frame.WORLD).orThrow(),
        Solids.cylinder(2.0, 30.0, "hole", Frame(Vec3(-5.0, 5.0, 4.0), Vec3.Y, Vec3.Z)).orThrow(),
    ).orThrow()
    private val mirror = Transform.reflection(Vec3(30.0, 0.0, 0.0), Vec3(1.0, 0.2, 0.1).normalized()) after
        Transform.rotation(Vec3.Z, 0.3, Vec3.ZERO)
    private val image: Body = Volume.of(block, mirror).laidOut()

    private val measures = object : Measures {
        override fun length(expression: String, what: String) = expression.removeSuffix(" mm").trim().toDouble()

        override fun angle(expression: String, what: String) = expression.toDouble()

        override fun number(expression: String, what: String) = expression.toDouble()

        override fun refuse(problem: Problem): Nothing = error(problem.said.toString())
    }
    private val turning = Turning(Document().parts.single(), emptyMap(), Transform.IDENTITY, measures)

    private fun flat(normal: Vec3): Face = block.faces.single { face ->
        (face.surface as? Plane)?.frame?.z?.let { (if (face.forward) it else -it).distanceTo(normal) < 1e-9 } == true
    }

    private fun ref(face: Face) = FaceReference(face.name.value)

    private val top = flat(Vec3.Z)
    private val front = flat(-Vec3.Y)
    private val back = flat(Vec3.Y)
    private val bottom = flat(-Vec3.Z)
    private val hole = block.faces.single { it.surface is Cylinder }

    private fun normalOf(body: Body): Vec3 = body.faces.single { it.name == top.name }.let { face ->
        (face.surface as Plane).frame.z.let { if (face.forward) it else -it }
    }

    @Test
    fun aMirrorImagesFaceTurnsAsTheImageLaidOutForEveryKindOfLine() {
        val lines = mapOf(
            "a line carried in" to RotationAxis.Principal(Axis.X, listOf("0 mm", "5 mm", "6 mm")),
            "a round face's axis" to RotationAxis.OfFace(ref(hole)),
            "a flat face's own x axis" to RotationAxis.OwnAxis(ref(top), 0),
            "a flat face's own y axis" to RotationAxis.OwnAxis(ref(top), 1),
            "an edge on the face" to RotationAxis.Edge(EdgeReference(ref(top), ref(back))),
            "an edge off the face" to RotationAxis.Edge(EdgeReference(ref(front), ref(bottom))),
        )
        val angle = 4.0 * PI / 180.0
        lines.forEach { (what, about) ->
            val turn = FaceRotation(ref(top), about, "$angle")
            val standing = turning.turned(turn, angle, mapOf(id to block), Tolerance.DEFAULT, own = { mirror }).getValue(id)
            val read = Volume.of(standing, mirror).laidOut()
            val laid = turning.turned(turn, angle, mapOf(id to image), Tolerance.DEFAULT).getValue(id)
            assertTrue(abs(read.properties.volume - laid.properties.volume) < 1e-6 * laid.properties.volume, "$what: the same volume")
            val (turned, expected) = normalOf(read) to normalOf(laid)
            assertTrue(expected.distanceTo(normalOf(image)) > 1e-3, "$what: the face turned")
            assertTrue(turned.distanceTo(expected) < 1e-9, "$what: turned the same way: $turned, $expected")
        }
    }
}
