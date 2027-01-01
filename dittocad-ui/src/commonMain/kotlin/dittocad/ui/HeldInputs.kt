package dittocad.ui

import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.model.document.FeatureId
import dittocad.model.document.PatternFeature
import dittocad.model.document.PatternWay
import dittocad.model.document.PlaneReference
import dittocad.model.document.RevolveFeature
import dittocad.model.document.rotationsHeld
import dittocad.model.evaluation.DatumGeometry

internal fun Session.constructionTakes(pick: Pick): Boolean {
    val tool = view.construct ?: return false
    if (pick is Pick.OnDatum && pick.feature == tool.made) return false
    val ways = tool.chosen?.let(::listOf) ?: tool.tool.ways
    return ways.any { way ->
        when (way.id) {
            Commands.PLANE_ON_FACE -> isFlat(pick)
            HoldTools.PLANE_OFFSET -> pick is Pick.OnDatum && evaluation.datums[pick.feature] is DatumGeometry.Plane
            else -> way.takes.any { takes -> fits(pick, takes) }
        }
    }
}

private fun Session.fits(pick: Pick, takes: Takes): Boolean = when (pick) {
    is Pick.OnVertex -> takes.points > 0
    is Pick.OnEdge -> if (pick.key.isAlong(Line::class)) takes.lines > 0 else takes.round > 0
    is Pick.OnFace -> if (pick.key.isOn(Plane::class)) takes.planes > 0 else takes.round > 0
    is Pick.OnDatum -> when (evaluation.datums[pick.feature]) {
        is DatumGeometry.Point -> takes.points > 0
        is DatumGeometry.Line -> takes.lines > 0
        is DatumGeometry.Plane -> takes.planes > 0
        null -> false
    }
}

internal fun Session.waitingTakes(pick: Pick, kinds: Set<PickKind>): Boolean {
    val id = view.waiting?.command?.id
    val datum = (pick as? Pick.OnDatum)?.let { evaluation.datums[it.feature] }
    return when (id) {
        Commands.MIRROR -> datum is DatumGeometry.Plane || givesFor(DatumGeometry.Plane::class, pick)
        Commands.PATTERN -> datum is DatumGeometry.Line || givesFor(DatumGeometry.Line::class, pick)
        Commands.CUT -> cutterOf(pick) != null
        Commands.CUT_WITH_FACE, Commands.MAKE_PARALLEL, Commands.MAKE_COINCIDENT, Commands.LINK_DISTANCE -> isFlat(pick)
        Commands.MAKE_CONCENTRIC -> pick is Pick.OnFace && isRound(pick.key)
        Commands.TURN_FACE -> givesFor(DatumGeometry.Line::class, pick)
        MoveCommands.SCALE -> false
        ImageCommands.SCALE_BY_DIMENSION -> (datum as? DatumGeometry.Plane)?.image != null
        else -> when (pick) {
            is Pick.OnFace -> PickKind.FACE in kinds
            is Pick.OnEdge -> PickKind.EDGE in kinds
            is Pick.OnVertex -> PickKind.VERTEX in kinds
            is Pick.OnDatum -> PickKind.FEATURE in kinds
        }
    }
}

internal val PartView.waitsForField: Boolean
    get() = pickingFace != null || pickingPattern != null || tool?.waitingFor == Waiting.AXIS

internal fun Session.planeField(): ((OriginPlane) -> Unit)? {
    val id = view.pickingFace ?: return null
    if (view.pickingAxisOf != null || view.replacingFace != null || view.replacingLink != null) return null
    val set = definitionOf(id)?.planeSetter() ?: return null
    return { plane ->
        update(id) { it.copy(definition = set(PlaneReference.Principal(plane.sketchPlane))) }
        view.pickingFace = null
    }
}

internal fun Session.fieldTakes(pick: Pick, datums: Map<FeatureId, DatumGeometry>): Boolean {
    val datum = (pick as? Pick.OnDatum)?.let { datums[it.feature] }
    val pattern = view.pickingPattern
    return when {
        pattern != null -> {
            val mirror = pattern.way is PatternWay.Mirror
            datum is DatumGeometry.Plane || (!mirror && datum is DatumGeometry.Line) ||
                givesFor(if (mirror) DatumGeometry.Plane::class else DatumGeometry.Line::class, pick)
        }
        view.pickingAxisOf != null || view.tool?.waitingFor == Waiting.AXIS -> axisTakes(pick, datum)
        else -> faceFieldTakes(checkNotNull(view.pickingFace), pick)
    }
}

private fun Session.axisTakes(pick: Pick, datum: DatumGeometry?): Boolean = when (pick) {
    is Pick.OnDatum -> datum is DatumGeometry.Line
    is Pick.OnEdge -> toolOf(pick.key.body) == null &&
        ((pick.key.isAlong(Line::class) && edgeReferenceOf(pick.key) != null) || roundAxisOf(pick.key) != null)
    is Pick.OnFace -> pick.roundAxis()
    is Pick.OnVertex -> false
}

private fun Pick.OnFace.roundAxis() = toolOf(key.body) == null && (key.isOn(Cylinder::class) || key.isOn(Cone::class))

private fun Session.faceFieldTakes(id: FeatureId, pick: Pick): Boolean {
    val feature = part.featureOrNull(id) ?: return false
    val definition = feature.definition
    return when {
        view.replacingFace != null || view.replacingLink != null -> pick is Pick.OnFace && toolOf(pick.key.body) == null
        definition is PatternFeature || pick is Pick.OnDatum -> placedBy(definition, pick) != null
        definition is RevolveFeature || feature.rotationsHeld.isNotEmpty() -> pick is Pick.OnFace && pick.roundAxis()
        else -> isFlat(pick)
    }
}

internal fun Session.pickField(pick: Pick) {
    val feature = view.pickingFace
    val rotation = view.pickingAxisOf
    val pattern = view.pickingForParts
    when {
        pattern != null -> partRepeatPicked(pattern, pick)
        feature != null -> {
            when {
                rotation != null -> axisPicked(feature, rotation, pick, (pick as? Pick.OnFace)?.key)
                pick is Pick.OnDatum -> datumPicked(feature, pick.feature)
                pick is Pick.OnEdge -> edgePicked(feature, pick.key)
                pick is Pick.OnFace -> facePicked(feature, pick.key)
            }
            view.pickingFace = null
        }
        turnAbout(pick) -> view.tool?.waitingFor = null
    }
}
