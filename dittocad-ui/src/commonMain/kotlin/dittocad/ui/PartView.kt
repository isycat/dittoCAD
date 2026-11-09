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
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import dittocad.viewport.Scene

/**
 * How [session]'s part is looked at and what in it is picked: the element being edited in place, the camera, the
 * selection, the bodies hidden, what the pointer is on in a panel and a view to turn to. None of it is part of the
 * document, so none of it is undone.
 */
class PartView(private val session: Session) {
    /** The element being edited in place, or null for the part itself. */
    var editing: ElementId? by mutableStateOf(null)
        private set

    var camera: Camera by mutableStateOf(framing(session.scene))

    var selection: Selection by mutableStateOf(Selection.Empty)
        private set

    /** Bodies the user has hidden; kept through edits, dropped when their body is gone. */
    var hidden: Set<BodyId> by mutableStateOf(emptySet())
        private set

    /** The scene as the viewport draws it: the element being edited in its place, and every body not hidden. */
    val shown: Scene by derivedStateOf {
        val scene = session.sceneFor(editing)
        if (hidden.isEmpty()) scene else Scene(scene.bodies.filter { BodyId(it.id) !in hidden })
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

    /** The handle being held, and the size it sets now, while it is: shown heads-up and drawn as a dimension. */
    var dragging: LiveDrag? by mutableStateOf(null)

    /** The size open for typing on the model, by its label; null while none is. */
    var editingSize: String? by mutableStateOf(null)

    /** Whether the list an empty part starts with was dismissed. */
    var startDismissed: Boolean by mutableStateOf(false)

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

    /** Picks [key], or with [adding] adds it to the picked faces or takes it out; null picks nothing. */
    fun select(key: FaceKey?, adding: Boolean = false) {
        val faces = (selection as? Selection.Faces)?.faces.orEmpty()
        selection = when {
            key == null -> if (adding) selection else Selection.Empty
            adding -> facesOrEmpty(if (key in faces) faces - key else faces + key)
            else -> Selection.Faces(listOf(key))
        }
    }

    fun select(picked: Selection) {
        selection = picked
    }

    /** Opens [element] for editing in place, or with null goes back to the part; nothing stays picked. */
    fun enter(element: ElementId?) {
        editing = element
        selection = Selection.Empty
        pointing = null
    }

    fun setHidden(body: BodyId, hide: Boolean) {
        hidden = if (hide) hidden + body else hidden - body
        if (hide) selection = selection.without(body)
    }

    /** Shows only [bodies], hiding every other. */
    fun isolate(bodies: Set<BodyId>) {
        hidden = session.scene.bodies.map { BodyId(it.id) }.filterNot { it in bodies }.toSet()
        selection = hidden.fold(selection) { picked, body -> picked.without(body) }
    }

    fun showAll() {
        hidden = emptySet()
    }

    fun frameAll() {
        camera = framing(shown).copy(projection = camera.projection)
    }

    /** Frames the selection's faces, keeping the direction the view looks from. */
    fun frameSelection() {
        val faces = highlightedFaces(session, selection).ifEmpty { return }
        val bounds = faces.flatMap { key -> shown.bodies.first { it.id == key.body }.mesh.faces.first { it.face == key.face }.positions }
            .map { Aabb(it, it) }
            .reduce(Aabb::union)
        camera = Camera.framing(bounds, camera.yaw, camera.pitch, camera.projection)
    }

    /** The bodies [picked] touches: those of the picked faces, the picked body, or those a picked feature made or changed. */
    fun bodiesOf(picked: Selection): Set<BodyId> = highlightedFaces(session, picked).map { BodyId(it.body) }.toSet()

    /** Lets go of what an edit took away: hidden bodies and picked faces, bodies and features that are gone. */
    internal fun follow() {
        if (editing?.let { open -> session.document.elements.none { it.id == open } } == true) editing = null
        if (sketch.feature?.let { open -> session.document.features.none { it.id == open } } == true) sketch.open(null)
        val scene = shown
        val bodies = session.scene.bodies.map { BodyId(it.id) }.toSet()
        hidden = hidden.filter { it in bodies }.toSet()
        selection = when (val picked = selection) {
            is Selection.Faces -> facesOrEmpty(
                picked.faces.mapNotNull { key -> scene.faces.firstOrNull { it.body == key.body && it.face.name == key.face.name } },
            )
            is Selection.Body -> if (picked.id in bodies) picked else Selection.Empty
            is Selection.Feature -> if (session.document.features.any { it.id == picked.id }) picked else Selection.Empty
            is Selection.Element -> if (session.document.elements.any { it.id == picked.id }) picked else Selection.Empty
            Selection.Empty -> picked
        }
        pointing = null
    }

    private fun Selection.without(body: BodyId): Selection = when (this) {
        is Selection.Faces -> facesOrEmpty(faces.filterNot { it.body == body.value })
        is Selection.Body -> if (id == body) Selection.Empty else this
        else -> this
    }

    private fun facesOrEmpty(faces: List<FaceKey>): Selection = if (faces.isEmpty()) Selection.Empty else Selection.Faces(faces)

    private companion object {
        // What an empty part frames: a 100 mm cube about the origin.
        const val EMPTY_HALF = 50.0
        val EMPTY = Aabb(Vec3(-EMPTY_HALF, -EMPTY_HALF, -EMPTY_HALF), Vec3(EMPTY_HALF, EMPTY_HALF, EMPTY_HALF))

        fun framing(scene: Scene) = Camera.framing(scene.bodies.map { it.body.bounds }.reduceOrNull(Aabb::union) ?: EMPTY)
    }
}
