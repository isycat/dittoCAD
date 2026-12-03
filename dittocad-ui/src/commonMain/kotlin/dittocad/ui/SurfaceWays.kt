package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.FeatureId
import dittocad.model.document.FixedPlane
import dittocad.model.document.HandleNames
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Tie
import dittocad.model.evaluation.edgePointAt
import dittocad.model.evaluation.facePointAt
import dittocad.model.evaluation.laidOutView
import dittocad.model.evaluation.linkTo
import dittocad.viewport.FaceKey
import dittocad.viewport.inPart
import kotlin.math.PI

/**
 * The construction ways that take a face or an edge for what it is beyond a plane or a line (report 615): a plane on a
 * flat face or offset from a plane, its offset typed at once; a plane tangent to a cylinder at a point; a line normal
 * to a plane at a point; a point part way along an edge, its portion typed at once.
 */
internal object SurfaceWays {
    /** What a plane on a face starts offset by, and one offset from a construction plane: 0, as every size starts (owner, 2026-11-20). */
    const val ON_FACE = "0 mm"
    const val FROM_PLANE = "0 mm"

    /** The share of an edge a point along it starts at. */
    const val PORTION = "0.5"

    /** The plane of the one flat face picked, linked to it, its offset out from the face open to type. */
    fun planeOnFace(session: Session): Datum? {
        val face = session.pickedFace()?.takeIf { it.isOn(Plane::class) } ?: return null
        return Datum.OnFace(linkTo(BodyId(face.body), face.name), listOf("0 mm", "0 mm", ON_FACE))
    }

    /** A plane parallel to the one construction plane picked, offset from it along its normal. */
    fun planeOffset(session: Session): Datum? {
        if (session.view.selection.picks.faces.isNotEmpty()) return null
        val frame = session.constructionInputs().takeIf { it.only(planes = 1) }?.planes?.single() ?: return null
        return Datum.Fixed(fixedOf(frame), listOf("0 mm", "0 mm", FROM_PLANE))
    }

    /** What ties a plane offset from a construction plane: facing as it faces, located on it and out from it by [FROM_PLANE]. */
    fun planeOffsetTies(session: Session): List<Tie>? = session.pickedPlaces().planes.singleOrNull()?.let { plane ->
        listOf(
            Tie(listOf(HandleNames.FACING), plane),
            Tie(HandleNames.LOCATION.take(2), plane),
            Tie(listOf(HandleNames.LOCATION[2]), plane, FROM_PLANE),
        )
    }

    /** The plane touching the one cylinder picked along the line of it nearest the one point picked with it. */
    fun planeTangent(session: Session): Datum? = session.touching()?.let { (key, touches, out) ->
        val axis = (key.analytic as Cylinder).frame.z.normalized()
        Datum.Fixed(FixedPlane(numbers(touches), numbers(axis), numbers(out)))
    }

    /**
     * Its link parts: located where it touches the cylinder, a place on the round face that moves and turns with it,
     * facing out from the cylinder's axis through that place, and its x aimed along the axis.
     */
    fun planeTangentTies(session: Session): List<Tie>? {
        val (key, touches) = session.touching() ?: return null
        val at = key.anchorAt(session.active, touches, session.evaluation.bodies.laidOutView()) ?: return null
        val part = session.active
        // Its x along the axis, as it was made: aimed at the place on the face a step along the axis from where it touches.
        val way = (key.analytic as Cylinder).frame.z.normalized()
        val aim = key.anchorAt(session.active, touches + way, session.evaluation.bodies.laidOutView()) ?: return null
        return listOf(
            // Out from the axis: the way across the cylinder from the place opposite to where it touches.
            Tie(listOf(HandleNames.FACING), Anchor.Between(part, listOf(at.copy(at = listOf(at.at[0] + PI, at.at[1])), at))),
            Tie(listOf(HandleNames.AIMING), aim),
            Tie(HandleNames.LOCATION, at),
        )
    }

    /**
     * The one cylinder picked, where it touches the plane tangent to it nearest the one point picked with it, and the
     * way out from its axis there; null where anything else is picked, or the point is on the axis.
     */
    private fun Session.touching(): Triple<FaceKey, Vec3, Vec3>? {
        val key = view.selection.rows.flatMap { it.picks.faces }.singleOrNull()?.let(view.shown::asDrawn) ?: return null
        val cylinder = key.analytic as? Cylinder ?: return null
        // The cylinder is the one pick construction takes for no plane, line or point.
        val point = constructionInputs().takeIf { it.others == 1 && it.lines.isEmpty() && it.planes.isEmpty() }
            ?.points?.singleOrNull() ?: return null
        val axis = cylinder.frame.z.normalized()
        val foot = cylinder.frame.origin + axis * ((point - cylinder.frame.origin) dot axis)
        val out = (point - foot).takeIf { it.length > NEAR }?.normalized() ?: return null
        return Triple(key, foot + out * cylinder.radius, out)
    }

    /** The line through the one point picked, square to the one plane or flat face picked with it. */
    fun lineNormal(session: Session): Datum? = session.constructionInputs().takeIf { it.only(points = 1, planes = 1) }?.let {
        lineAt(it.points.single(), it.planes.single().z, Direction.BOTH)
    }

    /** The point part way along the one edge picked, straight or curved, linked to it, its portion open to type. */
    fun pointAlong(session: Session): Datum? {
        val key = (session.view.selection as? Selection.Edges)?.edges?.singleOrNull()?.let(session.view.shown::asDrawn) ?: return null
        val anchor = edgePointAt(session.active, BodyId(key.body), key.inPart(key.midpoint), NEAR, session.evaluation.bodies.laidOutView())
            ?: return null
        return Datum.Between(listOf(anchor), along = PORTION)
    }

    /** The line through the one point picked, parallel to the one straight line picked with it. */
    fun lineParallel(session: Session): Datum? = session.constructionInputs().takeIf { it.only(points = 1, lines = 1) }?.let {
        lineAt(it.points.single(), it.lines.single().direction, Direction.BOTH)
    }

    /** The line midway between the two parallel lines picked, parallel to them. */
    fun lineMidway(session: Session): Datum? {
        val (a, b) = session.constructionInputs().takeIf { it.only(lines = 2) }?.lines ?: return null
        val along = a.direction.normalized()
        if ((along cross b.direction.normalized()).length > NEAR) return null
        val across = b.origin - a.origin
        val apart = across - along * (across dot along)
        if (apart.length <= NEAR) return null
        return lineAt(a.origin + apart / 2.0, along, Direction.BOTH)
    }

    /** The plane a circle or arc edge lies in, through its centre. */
    fun planeOfCircle(session: Session): Datum? {
        val circle =
            (session.view.selection as? Selection.Edges)?.edges?.singleOrNull()?.let(session.view.shown::asDrawn)?.analytic as? Circle
                ?: return null
        return Datum.Fixed(fixedOf(circle.frame), listOf("0 mm", "0 mm", ON_FACE))
    }

    private fun fixedOf(frame: Frame) = FixedPlane(numbers(frame.origin), numbers(frame.x), numbers(frame.z))

    private fun numbers(v: Vec3) = listOf(v.x, v.y, v.z)

    // How near, in millimetres, a point is to a cylinder's axis or an edge to count as on it.
    private const val NEAR = 1e-6
}

/**
 * The handle that sets what [feature] is made around: for construction facing a place turned about a line, the ring that
 * sets that angle; for a plane held out from a face by its link, or fixed where a plane lay, the arrow that sets how far,
 * from the plane it is offset from, along its normal, as long as the offset; none for any other feature.
 */
internal fun Session.offsetHandlesOf(feature: FeatureId): List<Handle> =
    listOfNotNull(PlaneAtAngle.ringOf(this, feature) ?: offsetArrowOf(feature))

/** The arrow that sets how far [feature], a plane, stands out from the place it is offset from; null where it is not one. */
private fun Session.offsetArrowOf(feature: FeatureId): Handle? {
    val frame = (evaluation.datums[feature] as? DatumGeometry.Plane)?.frame ?: return null
    val term = leadingDistanceOf(feature)?.let {
        numberTermOf(Target.Size(SizeField.DISTANCE), it, evaluation.parameters.inScope, 1.0, Dimension.LENGTH)
    } ?: return null
    val normal = frame.z.normalized()
    val from = frame.origin - normal * term.value
    return Handle(HandleName.DISTANCE, from, normal, term.value, Moves.Numbers(listOf(term)), free = true)
}

/** The distance [feature], construction, is made around: written in it, or the offset of the link part holding it out. */
private fun Session.leadingDistanceOf(feature: FeatureId): String? {
    val datum = (part.featureOrNull(feature)?.definition as? ConstructionFeature)?.datum ?: return null
    return datum.leading()?.takeIf { it.first == SizeField.DISTANCE }?.second
        ?: document.leadingLink(active, feature)?.takeIf { it.leadingField == SizeField.DISTANCE }?.offset
}
