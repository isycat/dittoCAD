// It names and bounds picks where their solids stand, drawn where their keys are ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.AssemblyId
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.DraftFeature
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ImageFeature
import dittocad.model.document.ImportedFeature
import dittocad.model.document.LoftFeature
import dittocad.model.document.MirrorFeature
import dittocad.model.document.PartId
import dittocad.model.document.PatternFeature
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.RevolveFeature
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import dittocad.model.document.SweepFeature
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.baseOf
import dittocad.model.evaluation.blendSidesOf
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.partsWithin
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import dittocad.viewport.VertexKey
import dittocad.viewport.drawnAt
import dittocad.viewport.drawnBox

/**
 * What the user has picked: faces, edges or vertices in the viewport, a part as a whole, or a body, a feature or an
 * element in the elements panel.
 */
sealed interface Selection {
    data object Empty : Selection

    data class Faces(val faces: List<FaceKey>) : Selection

    data class Edges(val edges: List<EdgeKey>) : Selection

    data class Vertices(val vertices: List<VertexKey>) : Selection

    /**
     * Faces, edges and vertices picked together, as a selection of more than one of those kinds holds them, and the
     * construction geometry picked with them, by the feature that makes it (docs/ux-standards.md §1).
     */
    data class Mixed(
        val faces: List<FaceKey>,
        val edges: List<EdgeKey>,
        val vertices: List<VertexKey>,
        val datums: List<FeatureId> = emptyList(),
    ) : Selection

    data class Body(val id: BodyId) : Selection

    /** Several volumes as one, as the pieces one side of a split came apart into. */
    data class Bodies(val ids: List<BodyId>) : Selection

    data class Feature(val id: FeatureId) : Selection

    data class Element(val id: ElementId) : Selection

    /** A part as a whole: on the model while the document is looked at whole, or in the elements panel. */
    data class Part(val id: PartId) : Selection

    /** An assembly as a whole, with every part in it however deep: in the elements panel. */
    data class Assembly(val id: AssemblyId) : Selection

    /**
     * Several rows of the elements panel picked together (regression case 323): elements and volumes, each as its own row
     * stands for it, in the order they were picked; never fewer than two.
     */
    data class Rows(val rows: List<Selection>) : Selection

    /**
     * Regions of sketch [sketch] picked on the model, out of the sketch, as the profiles a sweep takes; never none, and
     * the sketch stays drawn while they are picked.
     */
    data class Regions(val sketch: FeatureId, val regions: List<String>) : Selection

    /**
     * Points of sketch [sketch] picked on the model, out of the sketch, as construction ways take points; never none,
     * and the sketch stays drawn while they are picked.
     */
    data class SketchedPoints(val sketch: FeatureId, val points: List<SketchPointId>) : Selection
}

/**
 * The faces [selection] shows highlighted in what [session]'s view draws: those picked, a body's, those a feature made,
 * those the features of an element and the elements in it made, or a part's. Asked several times a frame, as the
 * marks, the sizes and the layers are drawn: worked out once for the scene, the part and the selection as they are.
 */
fun highlightedFaces(session: Session, selection: Selection): List<FaceKey> =
    session.view.highlighted.of(session.view.shown, session.part, selection) { highlightedFacesOf(session, selection) }

private fun highlightedFacesOf(session: Session, selection: Selection): List<FaceKey> {
    // Every face drawn is listed only for a feature that changes faces in place: a scene's faces listed for any other
    // selection, nothing picked included, named every face of a large file's 642 parts as each new result was drawn.
    val shown = session.view.shown
    return when (selection) {
        Selection.Empty, is Selection.Edges, is Selection.Vertices, is Selection.Regions, is Selection.SketchedPoints -> emptyList()
        is Selection.Faces -> selection.faces
        is Selection.Mixed -> selection.faces
        // Whole bodies' faces taken body by body, never found among every face drawn (the RC buggy's alváz picked whole
        // went through every face of its 642 parts each time the drawing changed).
        is Selection.Body -> shown.facesOf(selection.id.value)
        is Selection.Bodies -> selection.ids.map { it.value }.distinct().flatMap(shown::facesOf)
        is Selection.Feature -> session.part.featureOrNull(selection.id)?.definition?.changesInPlace().orEmpty().let { changed ->
            // What it made found by its index, read once a mesh; only a feature that changes faces in place asks them all.
            if (changed.isEmpty()) {
                MadeFaces.of(session.view.shown).standing(setOf(selection.id)).map { it.key } + heldBy(session, setOf(selection.id))
            } else {
                // Another part's faces share this one's names and makers' ids: none of them is this feature's.
                session.view.changedKept.of(shown, selection.id to changed) { body -> changedStanding(body, selection.id, changed) }
            }
        }
        is Selection.Element -> session.part.within(selection.id).let { inside ->
            // The features made within it, found once: each face asks of its own maker, never of every feature.
            val makers = session.part.features.filter { it.element in inside }.mapTo(HashSet()) { it.id }
            MadeFaces.of(session.view.shown).standing(makers).map { it.key } + heldBy(session, makers)
        }
        is Selection.Part -> facesOfParts(shown, session.view.drawing, setOf(selection.id))
        is Selection.Assembly -> facesOfParts(
            shown,
            session.view.drawing,
            session.document.partsWithin(selection.id).mapTo(HashSet()) {
                it.id
            },
        )
        is Selection.Rows -> selection.rows.flatMap { highlightedFaces(session, it) }.distinct()
    }
}

/**
 * The places in its mesh of the faces of [body] that [feature], changing the faces named [changed] in place, has as they stand: those it made or
 * changed, and the blends' faces after it that stand in for them ([standingIn]).
 */
private fun changedStanding(body: SceneBody, feature: FeatureId, changed: Set<String>): IntArray {
    fun theirs(name: FaceName) = makerOf(name) == feature || name.value in changed || baseOf(name).value in changed
    val faces = body.mesh.faces.map { it.face }
    val own = faces.filter { face -> makerOf(face.name) == feature || face.origins.any { it.value in changed } }
    val blends = faces.filter { it !in own && blendSidesOf(it.name) != null }
    val standing = standingIn(blends.map { it.name }, namesIn(faces), ::theirs).map(blends::get)
    val kept = (own + standing).toHashSet()
    return body.mesh.faces.facesThat { it in kept }
}

/** The faces [shown] draws of the bodies [drawing] holds of [parts], in the order they are drawn. */
private fun facesOfParts(shown: Scene, drawing: Drawing, parts: Set<PartId>): List<FaceKey> {
    val ownTools = if (drawing.active in parts) drawing.tools.map { it.id } else emptyList()
    val ids = (parts.flatMap { part -> drawing.bodiesOf(part).map { it.value } } + ownTools).distinct()
    return ids.mapNotNull { id -> shown.indexOf(id)?.let { it to id } }
        .sortedBy { it.first }
        .flatMap { (_, id) -> shown.facesOf(id) }
}

/**
 * The box about what [selection] picks as [session]'s view shows it: its faces' meshes, its edges, its vertices; null
 * where it picks nothing drawn. Asked each frame the view turns about the selection: worked out once for the scene, the
 * part and the selection as they are, each face's mesh found by its index and read in one pass, never every point
 * boxed alone (a Wabeco body picked was a million of them each frame).
 */
fun pickedBounds(session: Session, selection: Selection): Aabb? {
    val key = Triple(session.view.shown, session.part, selection)
    session.view.boundsLast?.takeIf { it.first == key }?.let { return it.second }
    return pickedBoundsOf(session, selection).also { session.view.boundsLast = key to it }
}

private fun pickedBoundsOf(session: Session, selection: Selection): Aabb? {
    val picks = selection.picks
    val scene = session.view.shown
    val faces = highlightedFaces(session, selection).mapNotNull { key ->
        val mesh = scene.body(key.body)?.mesh ?: return@mapNotNull null
        mesh.faceIndex[key.face]?.let { mesh.faces[it].positions }?.takeIf { it.isNotEmpty() }
            ?.let { boundsOf(it, scene.asDrawn(key)) }
    }
    // Each where it is drawn: a part placed among others draws its solid's own volume and mesh moved.
    val vertices = picks.vertices.map { scene.asDrawn(it).position.let { at -> Aabb(at, at) } }
    return (picks.edges.map { scene.asDrawn(it).bounds } + vertices + faces).reduceOrNull(Aabb::union)
}

/** The box about [points] of [key]'s face, each where [key] is drawn, in one pass over them. */
private fun boundsOf(points: List<Vec3>, key: FaceKey): Aabb {
    var (lowX, lowY, lowZ) = Triple(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY)
    var (highX, highY, highZ) = Triple(Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY)
    for (own in points) {
        val point = key.drawnAt(own)
        lowX = minOf(lowX, point.x)
        lowY = minOf(lowY, point.y)
        lowZ = minOf(lowZ, point.z)
        highX = maxOf(highX, point.x)
        highY = maxOf(highY, point.y)
        highZ = maxOf(highZ, point.z)
    }
    return Aabb(Vec3(lowX, lowY, lowZ), Vec3(highX, highY, highZ))
}

/** The feature the inspector shows for [selection]: the one picked, the one that made a picked face, or a body's maker. */
fun featureOf(selection: Selection): FeatureId? = when (selection) {
    Selection.Empty, is Selection.Element, is Selection.Edges, is Selection.Vertices, is Selection.Mixed, is Selection.Part,
    is Selection.Assembly, is Selection.Rows,
    -> null
    is Selection.Faces -> selection.faces.map { makerOf(it) }.distinct().singleOrNull()
    is Selection.Body -> selection.id.creator
    is Selection.Bodies -> selection.ids.map { it.creator }.distinct().singleOrNull()
    is Selection.Feature -> selection.id
    is Selection.Regions -> selection.sketch
    is Selection.SketchedPoints -> selection.sketch
}

/** [selection] in words, for the status line: "Top face of plate", "3 faces", "Volume block", "Element through hole". */
fun describe(session: Session, selection: Selection): String? = when (selection) {
    Selection.Empty -> null
    // Named as a person says them (the reference audit): "Top face of block", "Edge between top and front faces of block".
    is Selection.Faces -> selection.faces.singleOrNull()?.let { faceInWords(session, it) } ?: "${selection.faces.size} faces"
    is Selection.Edges -> selection.edges.singleOrNull()?.let { edgeInWords(session, it) } ?: "${selection.edges.size} edges"
    is Selection.Vertices -> selection.vertices.singleOrNull()?.let { vertexInWords(session, it) } ?: "${selection.vertices.size} vertices"
    is Selection.Mixed -> listOf(
        selection.faces.size to ("face" to "faces"),
        selection.edges.size to ("edge" to "edges"),
        selection.vertices.size to ("vertex" to "vertices"),
        selection.datums.size to ("construction" to "constructions"),
    ).filter { it.first > 0 }.joinToString(", ") { (count, words) -> "$count ${if (count == 1) words.first else words.second}" }
    is Selection.Body -> "Volume ${bodyName(session, selection.id.value)}"
    is Selection.Bodies -> "Volumes ${namesOf(session, selection)}"
    is Selection.Feature -> session.part.featureOrNull(selection.id)?.let { "Element ${it.name}" }
    is Selection.Element -> session.part.elementsById[selection.id]?.let { "Element ${it.name}" }
    is Selection.Part -> session.document.partsById[selection.id]?.name
    is Selection.Assembly -> session.document.assembliesById[selection.id]?.let { "Assembly ${it.name}" }
    is Selection.Rows -> rowsInWords(selection)
    is Selection.Regions -> regionsInWords(session, selection)
    is Selection.SketchedPoints -> sketchedPointsInWords(session, selection)
}

/** Regions picked in words: "Region of sketch 1", "2 regions of sketch 1". */
fun regionsInWords(session: Session, selection: Selection.Regions): String {
    val sketch = session.part.featureOrNull(selection.sketch)?.name.orEmpty()
    return if (selection.regions.size == 1) Language.spoken.regionOf(sketch) else Language.spoken.regionsOf(selection.regions.size, sketch)
}

/** [face] in words: "Top face of plate", "Cylindrical face of boss", "Face of plate". */
private fun faceInWords(session: Session, face: FaceKey): String = "${faceWords(face)} of ${bodyName(session, face.body)}"

/** [edge] in words: "Edge between top and front faces of plate". */
private fun edgeInWords(session: Session, edge: EdgeKey): String = "${edgeWords(session, edge)} of ${bodyName(session, edge.body)}"

/** [vertex] in words: "Vertex at top, front and left of plate". */
private fun vertexInWords(session: Session, vertex: VertexKey): String =
    "${vertexWords(session, vertex)} of ${bodyName(session, vertex.body)}"

/** What an edge is, in words: a straight edge, a circle, an arc, or an edge along some other curve. */
fun edgeKind(edge: EdgeKey): String = when (edge.edge.curve) {
    is Line -> "edge"
    is Circle -> if (edge.isClosed) "circle" else "arc"
    else -> Language.spoken.curvedEdge()
}

/** The kind of surface a face lies on, as a word. */
fun surfaceKind(face: FaceKey): String = when (face.face.surface) {
    is Plane -> "planar"
    is Cylinder -> "cylindrical"
    is Cone -> "conical"
    is Sphere -> "spherical"
    is Torus -> "toroidal"
    is Pipe -> "tubular"
    is Ruled -> "ruled"
    is BSplineSurface -> "freeform"
    is OffsetSurface -> "offset"
}

/** The names of the bodies [selection] holds, together. */
fun namesOf(session: Session, selection: Selection.Bodies): String = selection.ids.joinToString(", ") { bodyName(session, it.value) }

/**
 * A body's name as the user knows it: the name of the feature whose tool volume it is, or as the model names volumes,
 * by the name its program declared, the feature that made it, or for a piece of a split, what it came from and its side.
 */
fun bodyName(session: Session, body: String): String = toolOf(body)?.let { Names.of(session.part, it) }
    ?: Names.ofBody(session.part, BodyId(body), session.evaluation.derived, session.evaluation)

/**
 * The faces this definition changes in place, by name, which keep the names the features that made them gave them: a
 * draft's tilted faces, the face a press-pull moves. What a feature makes is named after it, and found by that.
 */
internal fun FeatureDefinition.changesInPlace(): Set<String> = when (this) {
    is DraftFeature -> faces.map { it.value }.toSet()
    is FaceMoveFeature -> faces.map { it.value }.toSet()
    is FaceConstraintFeature -> setOf(moved.value)
    is FaceDeleteFeature -> faces.map { it.value }.toSet()
    is ExtrudeFeature, is CodeFeature, is PatternFeature, is MirrorFeature,
    is RevolveFeature, is BlendFeature, is ShellFeature, is PlaneCutFeature,
    is ImportedFeature, is ConstructionFeature, is SketchFeature, is SweepFeature, is LoftFeature,
    is ImageFeature,
    -> emptySet()
}
