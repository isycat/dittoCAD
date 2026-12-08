package dittocad.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.FaceReference
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.VertexKey

/**
 * What one picked edge is, past its sizes: where it runs, from its start to its end, or round its centre and axis, where
 * it is drawn; and the faces it lies between, each a link that picks it.
 */
@Composable
fun EdgeDetails(session: Session, edge: EdgeKey) {
    val units = Units.shown
    val drawn = session.view.shown.asDrawn(edge)
    val curve = drawn.analytic
    if (curve is Line) ReadOnlyRow(DIRECTION, axisAnglesText(drawn.endPosition - drawn.startPosition, units))
    if (curve is Circle) {
        ReadOnlyRow(CENTRE, pointText(curve.frame.origin, units))
        ReadOnlyRow(AXIS, axisAnglesText(curve.frame.z, units))
    }
    if (!edge.isClosed) {
        ReadOnlyRow(START, pointText(drawn.startPosition, units))
        ReadOnlyRow(END, pointText(drawn.endPosition, units))
    }
    FaceLinks(session, edge.body, edge.faces)
}

/** What one picked vertex is, past where it is: the faces that meet there, each a link that picks it. */
@Composable
fun VertexDetails(session: Session, vertex: VertexKey) = FaceLinks(session, vertex.body, vertex.faces)

/** The faces named [names] of [body], as the scene has them now, each by what it is, a link that picks it. */
@Composable
private fun FaceLinks(session: Session, body: String, names: Set<FaceName>) {
    val faces = session.scene.facesOf(body).filter { it.name in names }
    if (faces.isEmpty()) return
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        FieldLabel(FACES)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            faces.forEach { face -> FaceLink(session, face) }
        }
    }
}

@Composable
private fun FaceLink(session: Session, face: FaceKey) = PickLink(session, Selection.Faces(listOf(face)), faceWords(face), FACE_LINK)

/** Marks each link to a face an edge or a vertex lies on. */
const val FACE_LINK = "face-link"

private val DIRECTION: String get() = Language.spoken.direction()
private val CENTRE: String get() = Language.spoken.centre()
private val AXIS: String get() = Language.spoken.axis()
private val START: String get() = Language.spoken.start()
private val END: String get() = Language.spoken.end()
private val FACES: String get() = Language.spoken.faces()

/**
 * The face [face] names on the model now, of [body] where one is named, else of whichever volume has it: as it was
 * made, or a piece of it a later feature left. Null where no volume shown has it.
 */
internal fun Session.faceKeyOf(face: FaceReference, body: BodyId?): FaceKey? {
    val name = FaceName(face.value)
    val bodies = body?.let { listOf(it.value) } ?: evaluation.bodies.keys.map { it.value }
    return bodies.firstNotNullOfOrNull { id -> scene.facesOf(id).firstOrNull { name in it.origins } }
}
