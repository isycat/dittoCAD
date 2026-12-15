package dittocad.model.evaluation

import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.FaceReference
import dittocad.model.document.ShellFeature

/** Whether a shell's walls go outward rather than inward; one taking both ways, or neither, is refused. */
internal fun ShellFeature.wallsOutward(): Boolean {
    val problem = when {
        inward && outward ->
            Problem("a shell whose walls go both inward and outward is not built yet", remedy = "pick inward or outward, one of the two")
        !inward && !outward ->
            Problem("a shell's walls go inward, outward or both, and it takes neither", remedy = "pick inward or outward")
        else -> return outward
    }
    throw FeatureFailure(problem)
}

/** The plane of [body]'s flat face [neutral] as a draft's neutral plane: pulled along its outward normal, or against it where [flipped]. */
internal fun neutralOn(body: Body, neutral: FaceReference, flipped: Boolean): Frame {
    val face = body.faceNamed(FaceName(neutral.value))
    val plane = face?.surface as? Plane
    val problem = when {
        face == null ->
            Problem("the face it takes as neutral plane is not a face of the solid it drafts", remedy = "pick a flat face of that solid")
        plane == null -> Problem("the face it takes as neutral plane is not flat", remedy = "pick a flat face, or a plane")
        else -> {
            val outward = if (face.forward) plane.frame.z else -plane.frame.z
            return Frame.fromZ(plane.frame.origin, if (flipped) -outward else outward)
        }
    }
    throw FeatureFailure(problem)
}
