// What a pick names to a part's features is its face, edge or corner where its solid stands ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.PartId
import dittocad.model.evaluation.centreAt
import dittocad.model.evaluation.cornerAt
import dittocad.model.evaluation.edgePointOn
import dittocad.model.evaluation.facePointAt
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.VertexKey
import dittocad.viewport.inPart

/*
 * A pick as a part's features name it: [at], a point where the pick is drawn, brought back into its part's frame
 * through the key, the one way back ([inPart]).
 */

/** The point of [this] face at [at], where it is drawn, as the features of [part] name it; null where none can. */
internal fun FaceKey.anchorAt(part: PartId, at: Vec3, bodies: Map<BodyId, Body>): Anchor.OnFace? =
    facePointAt(part, BodyId(body), face, inPart(at), bodies)

/** The point of [this] edge at [at], where it is drawn, as the features of [part] name it; null where none can. */
internal fun EdgeKey.anchorAt(part: PartId, at: Vec3, bodies: Map<BodyId, Body>): Anchor.OnEdge? =
    edgePointOn(part, BodyId(body), edge, inPart(at), bodies)

/** [this] corner as the features of [part] name it; null where none can. */
internal fun VertexKey.anchor(part: PartId, bodies: Map<BodyId, Body>): Anchor.Corner? = cornerAt(part, BodyId(body), inPart(), bodies)

/** The point of [this] face at [own], a point where its solid stands, as the features of [part] name it; null where none can. */
internal fun FaceKey.anchorInPart(part: PartId, own: Vec3, bodies: Map<BodyId, Body>): Anchor.OnFace? =
    facePointAt(part, BodyId(body), face, own, bodies)

/** The origin of [this] flat face's plane, as the features of [part] name it; null where it is not flat or none can. */
internal fun FaceKey.originAnchor(part: PartId, bodies: Map<BodyId, Body>): Anchor.OnFace? =
    (face.surface as? Plane)?.let { facePointAt(part, BodyId(body), face, it.frame.origin, bodies) }

/** Where [this] edge starts, as the features of [part] name it; null where none can. */
internal fun EdgeKey.startAnchor(part: PartId, bodies: Map<BodyId, Body>): Anchor.OnEdge? =
    edgePointOn(part, BodyId(body), edge, edge.startVertex.position, bodies)

/** The centre of [this] circle or arc edge, as the features of [part] name it; null where it is no circle or none can. */
internal fun EdgeKey.centreAnchor(part: PartId, bodies: Map<BodyId, Body>): Anchor.Centre? =
    (edge.curve as? Circle)?.let { centreAt(part, BodyId(body), it.frame.origin, bodies) }
