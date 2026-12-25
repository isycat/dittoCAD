// It makes the bodies drawn of solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.kernel.mesh.BodyMesh
import dittocad.model.document.BodyId
import dittocad.viewport.InPart
import dittocad.viewport.MeshPlacing
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import dittocad.viewport.withOwn

/**
 * What of the last good result of the part being edited, the last in which nothing failed, a failure changed or took
 * away: drawn faded beside the model as it now stands, there to see and never to pick. Empty while nothing fails, and
 * while an element, an operation or a sketch is open, each drawn as it is edited.
 */
internal fun Session.lastGoodBodies(): List<SceneBody> {
    val view = view
    val open = listOfNotNull(view.editing, view.operation, view.sketch.feature)
    if (!view.inPart || open.isNotEmpty()) return emptyList()
    val good = lastGoodScene ?: return emptyList()
    return good.bodies.mapNotNull { held -> changedOf(held, scene.body(held.id))?.takeUnless { BodyId(held.id) in view.hidden } }
}

/** Whether the body [body] of what the viewport paints is of the last good result, drawn faded beside a failure. */
internal fun lastGood(body: String): Boolean = body.startsWith(LAST_GOOD)

/**
 * [scene] with what of the last good result a failure changed or took away beside it, faded: drawn after the scene's own
 * bodies and before those drawn after them, which stay as found for the scene, so a failed step of one part's edit
 * paints the other parts' faces as it did (558 parts, every body marked anew at each failed step, 2026-11-24).
 */
internal fun Session.withLastGood(scene: Scene): Scene =
    lastGoodBodies().takeIf { it.isNotEmpty() }?.let { scene.withOwn(scene.found.then(it)) } ?: scene

// The faces of [held] that [now] does not draw as it did, under an id of their own; null where none changed.
@OptIn(MeshPlacing::class)
private fun changedOf(held: SceneBody, now: SceneBody?): SceneBody? {
    if (now != null && now.mesh === held.mesh) return null
    val drawnNow = now?.mesh?.faces.orEmpty().associateBy { it.face.name }
    val changed = held.mesh.faces.filter { face -> drawnNow[face.face.name]?.positions != face.positions }
    if (changed.isEmpty()) return null
    return SceneBody(
        "$LAST_GOOD${held.id}",
        held.body,
        BodyMesh(changed, emptyList()),
        FADED_COLOUR,
        placement = held.placement,
        own = held.own,
        givesWay = true,
    )
}

// What starts the id of a body of the last good result as the viewport paints it.
private const val LAST_GOOD = "good:"

// A grey, as what no longer stands is: its mark fades it further into the background.
private val FADED_COLOUR = Rgb(150, 150, 150)
