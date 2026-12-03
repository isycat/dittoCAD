package dittocad.render

import dittocad.viewport.Scene

/**
 * Tells once of each scene asked for that a frame of it is presented: only where the frame drawn shows that scene, not
 * one standing in for it while its meshes are packed or joined aside. A file opened said it was on the screen, and the
 * opening bar went, while the empty scene stood in for its model's join (2026-12-03, the Wabeco opened in the window).
 */
internal class FirstShown {
    /** The scene told of last. */
    private var told: Scene? = null

    /** A frame showing [drawn] was presented for one asking for [asked]: [tell] is called where it is [asked]'s first. */
    fun presented(drawn: Scene, asked: Scene, tell: () -> Unit) {
        if (drawn !== asked || asked === told) return
        told = asked
        tell()
    }
}
