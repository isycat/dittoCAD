package dittocad.ui

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.PartId
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody

/**
 * How [session]'s document is looked at and what in it is picked: whether a part is being edited, and the element of it
 * edited in place, the camera, the selection, the bodies hidden, what the pointer is on in a panel and a view to turn
 * to. None of it is part of the document, so none of it is undone.
 */
class PartView(internal val session: Session) {
    /** Whether a part is being edited, the session's [Session.part]; false while the document is looked at as a whole. */
    var inPart: Boolean by mutableStateOf(true)
        private set

    /** The element being edited in place, or null for the part itself. */
    var editing: ElementId? by mutableStateOf(null)
        private set

    /** The operation being edited in its own context, inside [editing]; null where none is. */
    var operation: FeatureId? by mutableStateOf(null)
        private set

    var camera: Camera by mutableStateOf(framing(session.scene))

    var selection: Selection by mutableStateOf(Selection.Empty)
        private set

    /** Bodies the user has hidden; kept through edits, dropped when their body is gone. */
    var hidden: Set<BodyId> by mutableStateOf(emptySet())
        private set

    /**
     * The operation whose tool volume is drawn: the one being edited in its context, else a cut, join or intersection
     * selected, or the one whose tool volume something picked is on.
     */
    private val toolShown: FeatureId? by derivedStateOf {
        when {
            !inPart -> null
            operation != null -> operation
            else -> when (val picked = selection) {
                is Selection.Feature -> picked.id.takeIf { session.part.isOperation(it) }
                is Selection.Faces, is Selection.Edges, is Selection.Vertices, is Selection.Mixed -> picked.picks.let { picks ->
                    val bodies = picks.faces.map { it.body } + picks.edges.map { it.body } + picks.vertices.map { it.body }
                    bodies.firstNotNullOfOrNull(::toolOf)
                }
                else -> null
            }
        }
    }

    /**
     * Every part's bodies as the viewport draws them: the part being edited with the element being edited in its place,
     * the other parts' bodies around it, each under an id of its own, and the tool volume of an operation shown.
     */
    val drawing: Drawing by derivedStateOf {
        val (tools, own) = session.sceneFor(editing.takeIf { inPart }, operation.takeIf { inPart }, toolShown).bodies.partition {
            toolOf(it.id) != null
        }
        val theirs = session.document.parts.filter { it.id != session.active }.flatMap { part ->
            session.resultOf(part.id).scene.bodies.map {
                SceneBody("${part.id.value}$PART_MARK${it.id}", it.body, it.mesh, it.color) to
                    part.id
            }
        }
        val all = own + theirs.map { it.first }
        Drawing(
            Scene((if (hidden.isEmpty()) all else all.filter { BodyId(it.id) !in hidden }) + tools),
            all,
            theirs.associate { (body, part) -> body.id to part },
            session.active,
            tools,
        )
    }

    /** The scene as the viewport draws it: every part, the element being edited in its place, and every body not hidden. */
    val shown: Scene get() = drawing.scene

    /**
     * Whether [face] can be picked: any face of any part while the document is looked at whole, else one of the tool
     * volume drawn or one made in what is being edited: in an operation's context, what the operation changed.
     */
    fun reaches(face: FaceKey): Boolean {
        val inOperation = operation?.let { BodyId(face.body) in session.evaluation.featureBodies[it].orEmpty() }
        return when {
            !inPart -> true
            drawing.ofAnother(face.body) -> false
            toolOf(face.body) != null -> true
            else -> inOperation ?: session.part.reaches(face, editing)
        }
    }

    /** What the pointer is on in a panel, lit in the viewport as a face under the pointer is. */
    var pointing: Selection? by mutableStateOf(null)

    /** A view to turn to, which the viewport eases towards and then lets go of. */
    var turning: Vec3? by mutableStateOf(null)

    /**
     * Quarter turns about the vertical asked for, as [dittocad.viewport.Camera.spun] takes them, which the viewport eases
     * through in turn; those asked for while it turns are added on, and it lets go of them all once it is there.
     */
    var spinning: Int by mutableStateOf(0)

    /** A handle clicked: the next click on the model brings its size to what it picks; null while nothing waits. */
    var reaching: Reaching? by mutableStateOf(null)

    /**
     * A feature waiting for a flat face: the next click on one runs an extrusion up to that face's plane, or has a mirror
     * reflect in it.
     */
    var pickingFace: FeatureId? by mutableStateOf(null)

    /** The handle being held, and the size it sets now, while it is: shown heads-up and drawn as a dimension. */
    var dragging: LiveDrag? by mutableStateOf(null)

    /** The handle the pointer is on, by its name, lit whole and taking a press before the model; null while none is. */
    var overHandle: String? by mutableStateOf(null)

    /** The size open for typing on the model, by its label; null while none is. */
    var editingSize: String? by mutableStateOf(null)

    // The parts whose list to start with was dismissed.
    private var dismissedIn: Set<PartId> by mutableStateOf(emptySet())

    /** Whether the list the part being edited offers to start with, while it is empty, was dismissed. */
    var startDismissed: Boolean
        get() = session.active in dismissedIn
        set(dismissed) {
            dismissedIn = if (dismissed) dismissedIn + session.active else dismissedIn - session.active
        }

    /** The faces under a press held still, listed for picking one through the others; null while none is. */
    var through: Through? by mutableStateOf(null)

    /** Where the pointer is over the viewport, in its pixels; null while it is elsewhere. */
    var pointer: Offset? by mutableStateOf(null)

    /** When the handles of a selected volume or element show: always, near the pointer, or never. */
    var handleShow: HandleShow by mutableStateOf(HandleShow.NEAR)

    /** Whether what is selected shows through what is in front of it. */
    var selectionThrough: Boolean by mutableStateOf(true)

    /** Whether the grid on the XY plane shows. */
    var grid: Boolean by mutableStateOf(true)

    /** What the view turns about. */
    var orbitAbout: OrbitAbout by mutableStateOf(OrbitAbout.SELECTION)

    /** Which sizes a picked face shows where no definition drives them. */
    var faceSizes: FaceSizes by mutableStateOf(FaceSizes.OVERALL)

    /** The parameter asked for, by a name in a value: its row in the inspector takes the keyboard, then lets go of this. */
    var goingTo: String? by mutableStateOf(null)

    /** The sketch being edited in place, and what is happening in it. */
    val sketch = SketchMode()

    /**
     * Picks [key], or with [adding] adds it to what is picked, faces, edges and vertices together, or takes it out; null
     * picks nothing. While the document is looked at as a whole, it picks the part [key] is of.
     */
    fun select(key: FaceKey?, adding: Boolean = false) {
        val now = selection.picks
        selection = when {
            key == null -> if (adding) selection else Selection.Empty
            !inPart -> Selection.Part(drawing.partOf(key.body))
            adding -> picked(if (key in now.faces) now.faces - key else now.faces + key, now.edges, now.vertices)
            else -> Selection.Faces(listOf(key))
        }
    }

    fun select(picked: Selection) {
        selection = picked
    }

    /**
     * Opens [element] for editing in place, or with null goes back to the part; nothing stays picked. A sketch open is
     * the innermost edit context, so going to any other closes it.
     */
    fun enter(element: ElementId?, operation: FeatureId? = null) {
        sketch.open(null)
        editing = element
        this.operation = operation
        selection = Selection.Empty
        pointing = null
    }

    /** Opens [part] for editing, or with null goes to the document as a whole; nothing stays picked, and no sketch open. */
    fun enterPart(part: PartId?) {
        part?.takeIf { id -> session.document.parts.any { it.id == id } }?.let { session.active = it }
        inPart = part != null
        sketch.open(null)
        reaching = null
        enter(null)
    }

    fun setHidden(body: BodyId, hide: Boolean) {
        hidden = if (hide) hidden + body else hidden - body
        if (hide) selection = selection.without(body)
    }

    /** Shows only [bodies], hiding every other. */
    fun isolate(bodies: Set<BodyId>) {
        hidden = drawing.every.map { BodyId(it.id) }.filterNot { it in bodies }.toSet()
        selection = hidden.fold(selection) { picked, body -> picked.without(body) }
    }

    fun showAll() {
        hidden = emptySet()
    }

    /** The bodies [picked] touches: those of the picked faces, the picked body, or those a picked feature made or changed. */
    fun bodiesOf(picked: Selection): Set<BodyId> = highlightedFaces(session, picked).map { BodyId(it.body) }.toSet()

    /** Lets go of what an edit took away: hidden bodies and picked faces, bodies and features that are gone. */
    internal fun follow() {
        if (editing?.let { open -> session.part.elements.none { it.id == open } } == true) editing = null
        if (operation?.let { open -> session.part.features.none { it.id == open } } == true) operation = null
        if (sketch.feature?.let { open -> session.part.features.none { it.id == open } } == true) sketch.open(null)
        val scene = shown
        val bodies = drawing.every.map { BodyId(it.id) }.toSet()
        hidden = hidden.filter { it in bodies }.toSet()
        selection = when (val picked = selection) {
            is Selection.Faces, is Selection.Edges, is Selection.Vertices, is Selection.Mixed ->
                foundAgain(picked, scene) { Pickables(scene) }
            is Selection.Body -> if (picked.id in bodies) picked else Selection.Empty
            is Selection.Feature -> if (session.part.features.any { it.id == picked.id }) picked else Selection.Empty
            is Selection.Element -> if (session.part.elements.any { it.id == picked.id }) picked else Selection.Empty
            is Selection.Part -> if (session.document.parts.any { it.id == picked.id }) picked else Selection.Empty
            Selection.Empty -> picked
        }
        pointing = null
    }

    private fun Selection.without(body: BodyId): Selection = when (this) {
        is Selection.Faces, is Selection.Edges, is Selection.Vertices, is Selection.Mixed -> picks.let { now ->
            fun kept(key: String) = key != body.value
            picked(now.faces.filter { kept(it.body) }, now.edges.filter { kept(it.body) }, now.vertices.filter { kept(it.body) })
        }
        is Selection.Body -> if (id == body) Selection.Empty else this
        else -> this
    }
}

/**
 * What the viewport draws: the [scene] painted, [every] body before the hidden are left out, and the part each body of a
 * part other than [active], the one being edited, is of, by its id in the scene.
 */
class Drawing(
    val scene: Scene,
    val every: List<SceneBody>,
    private val others: Map<String, PartId>,
    private val active: PartId,
    /** The tool volume of an operation shown: painted see-through, and picked like any body. */
    val tools: List<SceneBody> = emptyList(),
) {
    /** Whether the body [body] of the scene is painted see-through: a tool volume. */
    fun seeThrough(body: String): Boolean = tools.any { it.id == body }

    /** The part the body [body] of the scene is of. */
    fun partOf(body: String): PartId = others[body] ?: active

    /** Whether the body [body] of the scene is of a part other than the one being edited. */
    fun ofAnother(body: String): Boolean = body in others

    /** The bodies of [part], hidden or not. */
    fun bodiesOf(part: PartId): Set<BodyId> = every.filter { partOf(it.id) == part }.map { BodyId(it.id) }.toSet()
}

/** The operation whose tool volume the body [body] of the scene is, or null for any other body. */
fun toolOf(body: String): FeatureId? = body.takeIf { it.startsWith(Session.TOOL) }?.let { FeatureId(it.removePrefix(Session.TOOL)) }

// Between a part's id and its body's in the ids of the bodies of parts not being edited.
private const val PART_MARK = ":"
