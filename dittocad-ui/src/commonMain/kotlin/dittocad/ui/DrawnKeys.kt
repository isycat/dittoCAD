package dittocad.ui

import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.Scene
import dittocad.viewport.VertexKey
import dittocad.viewport.current

/*
 * Picks read where a scene draws their part ([Scene.current]): a key held across a placement's change answers where the
 * part is drawn now. Where the scene draws no such face or body, the key answers as it was keyed.
 */

internal fun Scene.asDrawn(key: FaceKey): FaceKey = current(key) ?: key

internal fun Scene.asDrawn(key: EdgeKey): EdgeKey = current(key) ?: key

internal fun Scene.asDrawn(key: VertexKey): VertexKey = current(key) ?: key

internal fun Scene.asDrawn(pick: Pick): Pick = when (pick) {
    is Pick.OnFace -> Pick.OnFace(asDrawn(pick.key))
    is Pick.OnEdge -> Pick.OnEdge(asDrawn(pick.key))
    is Pick.OnVertex -> Pick.OnVertex(asDrawn(pick.key))
    is Pick.OnDatum -> pick
}
