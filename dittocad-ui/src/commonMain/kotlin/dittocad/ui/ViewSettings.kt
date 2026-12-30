package dittocad.ui

import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.DittoWords
import com.isycat.compose.ditto.gridOpacitySetting
import com.isycat.compose.ditto.settingWidth
import dittocad.viewport.BLACK_LEVEL_MOST
import dittocad.viewport.Smoothing
import dittocad.viewport.TangentEdges
import kotlin.math.roundToInt

/**
 * Settings, View: every choice of how the parts' views show the model, the view menu's among them, each kept between
 * runs and given at once to every part open. The view menu stays the quick way to the common ones; here is where every
 * one of them is found.
 */
internal fun SettingRows.viewSettings(workspace: Workspace) {
    val viewing = workspace.viewing
    val parts = workspace.documents
    val first = FIRST_VIEWING
    select(Language.spoken.projection(), PROJECTIONS, Chosen(viewing.projection, first.projection), PROJECTION_SETTING) {
        viewing.choose(it, parts)
    }
    switch(Language.spoken.orthoWhenOrbitedFaceOn(), viewing.orthoWhenFaceOn, first.orthoWhenFaceOn, ORTHO_LOCK) {
        viewing.orthoWhenFaceOn(it, parts)
    }
    // Found with the switch it belongs to, by that switch's words as by its own.
    value(
        Language.spoken.within(),
        viewing.orthoWithin,
        first.orthoWithin,
        ::orthoWithinCheck,
        { viewing.orthoWithin(it, parts) },
        others = listOf(Language.spoken.orthoWhenOrbitedFaceOnWithin()),
    )
    choice(ORBIT_TITLE, ORBITS, Chosen(viewing.orbitAbout, first.orbitAbout), "$VIEW_SETTING:ORBIT") { viewing.choose(it, parts) }
    choice(HANDLES_TITLE, HANDLE_SHOWS, Chosen(viewing.handleShow, first.handleShow), "$VIEW_SETTING:HANDLES") { viewing.choose(it, parts) }
    val significant = { of: Viewing -> of.faceSizes == FaceSizes.OVERALL }
    switch(Language.spoken.showOnlySignificantSizes(), significant(viewing), significant(first), "$VIEW_SETTING:SIGNIFICANT") {
        viewing.choose(if (it) FaceSizes.OVERALL else FaceSizes.EVERY_EDGE, parts)
    }
    switch(Language.spoken.selectionThroughObjects(), viewing.selectionThrough, first.selectionThrough, "$VIEW_SETTING:SELECTION_THROUGH") {
        viewing.showSelectionThrough(it, parts)
    }
    switch(Language.spoken.grid(), viewing.grid, first.grid, "$VIEW_SETTING:GRID") { viewing.showGrid(it, parts) }
    switch(
        Language.spoken.dynamicGrid(),
        viewing.dynamicGrid,
        first.dynamicGrid,
        "$VIEW_SETTING:DYNAMIC_GRID",
        Language.spoken.theGridShowsOnlyRound(),
    ) {
        viewing.dynamicGrid = it
    }
    add(gridOpacitySetting(viewing.gridOpacity, { viewing.gridOpacity = it }, GRID_WORDS))
    switch(Language.spoken.gridOnlyInOrtho(), viewing.gridOnlyInOrtho, first.gridOnlyInOrtho, "$VIEW_SETTING:$ORTHO_GRID_CHOICE") {
        viewing.gridOnlyInOrtho = it
    }
    switch(BLOOM_TITLE, viewing.bloom, first.bloom, "$VIEW_SETTING:BLOOM") { viewing.showBloom(it, parts) }
    switch(FPS_TITLE, viewing.fps, first.fps, "$VIEW_SETTING:FPS") { viewing.fps = it }
    drawingSettings(viewing, first, parts)
}

/** How dark the view goes and how its edges are drawn. */
private fun SettingRows.drawingSettings(viewing: Viewing, first: Viewing, parts: List<Session>) {
    // Set live as it is dragged or typed, every part's view with it.
    row(
        BLACK_LEVEL_TITLE,
        first = "${(first.blackLevel * PERCENT).roundToInt()}%".takeIf { viewing.blackLevel != first.blackLevel },
        back = { viewing.showBlackLevel(first.blackLevel, parts) },
    ) {
        Level(
            BLACK_LEVEL_TITLE,
            viewing.blackLevel.toDouble(),
            Modifier.width(settingWidth),
            most = BLACK_LEVEL_MOST.toDouble(),
        ) { viewing.showBlackLevel(it.toFloat(), parts) }
    }
    // The edges between faces that meet smoothly, as a fillet's with the faces it rounds between.
    choice(
        TANGENT_EDGES_TITLE,
        TangentEdges.entries.map { it to it.title },
        Chosen(viewing.tangentEdges, first.tangentEdges),
        TANGENT_EDGES_TAG,
    ) {
        viewing.tangentEdges = it
        parts.forEach(viewing::applyTo)
    }
    // How the model's edges are smoothed: off, or one of the ways the renderer has, the cheapest first.
    choice(SMOOTHING_TITLE, Smoothing.entries.map { it to it.title }, Chosen(viewing.smoothing, first.smoothing), SMOOTHING_TAG) {
        viewing.smoothing = it
        parts.forEach(viewing::applyTo)
    }
}

/** How views show the model until anything is chosen, which a changed setting goes back to. */
internal val FIRST_VIEWING = Viewing(RunPreferences())

private const val PERCENT = 100

/** Marks the view settings' controls: this, a colon and the choice's name. */
const val VIEW_SETTING = "settings:view"

/** Marks the projection's choice in the settings. */
const val PROJECTION_SETTING = "settings:projection"

/** The settings' row of how edges between smoothly meeting faces are drawn: its title, and the tag its choices are found by. */
internal val TANGENT_EDGES_TITLE: String get() = Language.spoken.tangentEdges2()
const val TANGENT_EDGES_TAG = "settings:tangent-edges"

/** The settings' smoothing (anti-aliasing) row's title, and the tag its choices are found by. */
internal val SMOOTHING_TITLE: String get() = Language.spoken.smoothEdges2()
const val SMOOTHING_TAG = "settings:smoothing"

private val GRID_WORDS = object : DittoWords() {
    override val gridOpacity: String get() = Language.spoken.gridOpacity()
}
