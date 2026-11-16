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
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.VertexKey

/**
 * What one picked edge is, past its sizes: where it runs, from its start to its end, or round its centre and axis; and
 * the faces it lies between, each a link that picks it.
 */
@Composable
fun EdgeDetails(session: Session, edge: EdgeKey) {
    val units = Units.shown
    val curve = edge.edge.curve
    if (curve is Line) ReadOnlyRow(DIRECTION, axisAnglesText(edge.edge.endVertex.position - edge.edge.startVertex.position, units))
    if (curve is Circle) {
        ReadOnlyRow(CENTRE, pointText(curve.frame.origin, units))
        ReadOnlyRow(AXIS, axisAnglesText(curve.frame.z, units))
    }
    if (!edge.edge.isClosed) {
        ReadOnlyRow(START, pointText(edge.edge.startVertex.position, units))
        ReadOnlyRow(END, pointText(edge.edge.endVertex.position, units))
    }
    FaceLinks(session, edge.body, edge.faces)
}

/** What one picked vertex is, past where it is: the faces that meet there, each a link that picks it. */
@Composable
fun VertexDetails(session: Session, vertex: VertexKey) = FaceLinks(session, vertex.body, vertex.faces)

/** The faces named [names] of [body], as the scene has them now, each by what it is, a link that picks it. */
@Composable
private fun FaceLinks(session: Session, body: String, names: Set<FaceName>) {
    val faces = session.scene.facesOf(body).filter { it.face.name in names }
    if (faces.isEmpty()) return
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(FACES, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(LABEL_WIDTH))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            faces.forEach { face -> FaceLink(session, face) }
        }
    }
}

@Composable
private fun FaceLink(session: Session, face: FaceKey) = Text(
    faceWords(face),
    style = MaterialTheme.typography.bodyMedium.copy(textDecoration = TextDecoration.Underline),
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.testTag(FACE_LINK).pointerHoverIcon(PointerIcon.Hand).pointerTarget().clickable {
        session.view.select(Selection.Faces(listOf(face)))
    },
)

/** Marks each link to a face an edge or a vertex lies on. */
const val FACE_LINK = "face-link"

private const val DIRECTION = "Direction"
private const val CENTRE = "Centre"
private const val AXIS = "Axis"
private const val START = "Start"
private const val END = "End"
private const val FACES = "Faces"
