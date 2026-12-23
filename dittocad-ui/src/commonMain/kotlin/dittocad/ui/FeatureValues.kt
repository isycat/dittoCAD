package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.construct.ExtrusionRoles
import dittocad.model.document.Across
import dittocad.model.document.Axis
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.CodeFeature
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Cutting
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.DraftFeature
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Keep
import dittocad.model.document.Link
import dittocad.model.document.LoftFeature
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.PathReference
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveAxis
import dittocad.model.document.RevolveFeature
import dittocad.model.document.RotationAxis
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDirection
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SweepFeature
import dittocad.model.document.TargetScope
import dittocad.model.document.sphere
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.baseOf
import dittocad.model.evaluation.cuts
import dittocad.model.evaluation.length
import dittocad.model.evaluation.moving
import dittocad.viewport.FaceKey

/**
 * The values a feature of its kind is set by, each as [this] has it now, declared once: the inspector draws its fields
 * from them, and the tool that makes it takes them, starting where the definition it makes starts them. What it reads
 * from the part, as the planes it can be cut by, comes from [session]; shown for [feature], what it has made bears on
 * which apply; for one of its faces, [face], only those that move that face. Null for a kind whose inspector still
 * draws its own fields.
 */
fun FeatureDefinition.values(session: Session? = null, feature: FeatureId? = null, face: FaceKey? = null): List<ToolInput>? = when (this) {
    is BlendFeature -> listOf(
        choice(Language.spoken.shape(), BlendShape.entries, shape, ::shapeWord) { copy(shape = it) },
        ToolInput.Size(if (shape == BlendShape.FILLET) SizeField.RADIUS else SizeField.DISTANCE, size, shared = true),
    )
    is ShellFeature -> listOf(ToolInput.Size(SizeField.THICKNESS, thickness, shared = true))
    is DraftFeature -> listOf(ToolInput.Size(SizeField.ANGLE, angle, shared = true)) +
        planeValues(session, plane, NEUTRAL_PLANE) { copy(plane = it) } +
        choice(Language.spoken.pull(), listOf(false, true), flipped, { if (it) AGAINST_NORMAL else ALONG_NORMAL }) { copy(flipped = it) }
    is ExtrudeFeature -> extrusionValues(session, feature, face)
    is RevolveFeature -> listOfNotNull(
        operationValue(),
        revolveAxis(),
        ToolInput.Size(SizeField.ANGLE, angle),
        targetsValue(),
    )
    is SweepFeature -> listOfNotNull(
        operationValue(),
        pathValue(session),
        // How far along its path it runs: 1 the whole way, 0.5 half.
        ToolInput.Size(SizeField.PORTION, portion, shared = true),
        targetsValue(),
    )
    // The profiles it runs through are a list of their own, under these.
    is LoftFeature -> listOfNotNull(operationValue(), targetsValue())
    is PatternFeature -> patternValues(session)
    is MirrorFeature -> listOfNotNull(operationValue()) + planeValues(session, plane) { copy(plane = it) } +
        listOfNotNull(targetsValue())
    is PlaneCutFeature -> planeValues(session, plane) { copy(plane = it) } +
        choice(Language.spoken.keeps(), listOf(false, true), flipped, { if (it) IN_FRONT else BEHIND }) { copy(flipped = it) } +
        listOfNotNull(targetsValue())
    is ConstructionFeature -> constructionValues(session, feature)
    is ImportedFeature -> importedValues()
    is CodeFeature -> codeValues(session, feature)
    is SketchFeature -> sketchValues(session, feature)
    // Every face it moves goes out or in together, by a length never negative (regression case 283).
    is FaceMoveFeature -> listOf(
        choice(Language.spoken.type(), listOf(false, true), cuts, { if (it) CUT_WORD else EXTEND_WORD }) { moving(it, length) },
        ToolInput.Number("distance", Language.spoken.distance(), Dimension.LENGTH, length, positive = true) { moving(cuts, it) },
    )
    else -> null
}

/**
 * A solid's values: one made as a sphere, what it does, its radius, its centre and the volumes it acts on; one placed
 * from a file, how far it is moved from where the file puts it; a whole file's solids, none, standing as it puts them.
 */
private fun ImportedFeature.importedValues(): List<ToolInput> = when {
    sphere != null -> listOfNotNull(
        // An older file's sphere says no operation: it makes a new volume.
        ToolInput.Operation(operation ?: Operation.NewBody, ::withOperation),
        ToolInput.Size(SizeField.RADIUS, checkNotNull(sphere).radius),
        ToolInput.Point("centre", Language.spoken.centre(), origin) { copy(origin = it) },
        targetsValue(),
    )
    placing != null -> listOf(ToolInput.Point("moved_by", Language.spoken.movedBy(), origin) { copy(origin = it) })
    else -> emptyList()
}

/** One value of [this] kind, with when it applies: null where it always does, else the choices that bring it, said. */
class Declared(val input: ToolInput, val applies: String?)

/**
 * Every value a feature of [this] kind can be set by, read in [session], each with when it applies: those it has now,
 * then those each other option of its choices brings, and theirs, so a client sees all it can set from the one list.
 */
fun FeatureDefinition.allValues(session: Session?): List<Declared>? = values(session)?.let {
    // A breadth-first walk over the definitions its choices make, bounded: the state is the search.
    val found = LinkedHashMap<String, Declared>()
    val seen = HashSet<FeatureDefinition>()
    val waiting = ArrayDeque(listOf(this to null as String?))
    while (waiting.isNotEmpty() && seen.size < MOST_VARIANTS) {
        val (definition, applies) = waiting.removeFirst()
        if (!seen.add(definition)) continue
        val declared = definition.values(session).orEmpty()
        declared.filterNot { it is ToolInput.Reading }.forEach { found.getOrPut(it.name) { Declared(it, applies) } }
        waiting.addAll(variantsOf(declared, applies))
    }
    found.values.toList()
}

/** What each other option of the choices in [declared] makes, with when that applies: [applies] and that choice. */
private fun variantsOf(declared: List<ToolInput>, applies: String?): List<Pair<FeatureDefinition, String>> =
    declared.filterIsInstance<ToolInput.Choice>().flatMap { choice ->
        choice.options.filter { it != choice.chosen }.mapNotNull { option ->
            choice.choose(option)?.let { it to listOfNotNull(applies, "${choice.about} is $option").joinToString(" and ") }
        }
    }

/**
 * A choice, [about], among [options], each read as [word] gives it, [chosen] now; [choose] makes the definition for one.
 * A client names it as [about] reads, in lower case with underscores for its spaces.
 */
internal fun <T> choice(about: String, options: List<T>, chosen: T, word: (T) -> String, choose: (T) -> FeatureDefinition?) =
    ToolInput.Choice(about.lowercase().replace(' ', '_'), about, options.map(word), word(chosen)) { written ->
        options.firstOrNull { word(it) == written }?.let(choose)
    }

/** The Profile row of a sweep of a sketch's regions: the sketch's name, a link that opens it. */
private fun sketchRow(profile: ProfileDefinition.Sketched) = ToolInput.Reading(PROFILE, opens = profile.sketch)

private fun FeatureDefinition.operationValue(): ToolInput.Operation? = operation?.let { ToolInput.Operation(it, ::withOperation) }

private fun FeatureDefinition.targetsValue(): ToolInput.Targets? = targets?.let(ToolInput::Targets)

/** What adds has an end: one that adds or makes a new volume. */
private fun adds(operation: Operation) = operation == Operation.NewBody || operation is Operation.Add

/**
 * An extrusion's values: what it does, its profile where it draws its own, how far it runs, the plane it is drawn on
 * and, for one that makes no volume of its own to be placed by its Location, where; then the volumes it acts on.
 */
private fun ExtrudeFeature.extrusionValues(session: Session?, feature: FeatureId?, face: FaceKey?): List<ToolInput> {
    // What adds has an end: an infinite extrusion made to add runs a distance instead.
    val type = ToolInput.Operation(operation) { next ->
        copy(
            operation = next,
            extent = if (adds(next) &&
                extent is Extent.ThroughAll
            ) {
                Extent.Distance
            } else {
                extent
            },
        )
    }
    val profileValues = when (val drawn = profile) {
        is ProfileDefinition.Rectangle -> listOf(
            choice(PROFILE, Outline.entries, Outline.RECTANGLE, Outline::label) { copy(profile = it.from(drawn, "(${drawn.width}) / 2")) },
            ToolInput.Size(SizeField.WIDTH, drawn.width),
            ToolInput.Size(SizeField.HEIGHT, drawn.height),
        )
        is ProfileDefinition.Circle -> listOf(
            choice(PROFILE, Outline.entries, Outline.CIRCLE, Outline::label) { copy(profile = it.from(drawn, drawn.radius)) },
            ToolInput.Size(SizeField.RADIUS, drawn.radius),
        )
        is ProfileDefinition.Polygon -> listOf(
            choice(PROFILE, Outline.entries, Outline.POLYGON, Outline::label) { copy(profile = it.from(drawn, drawn.radius)) },
            ToolInput.Size(SizeField.RADIUS, drawn.radius),
            ToolInput.Size(SizeField.SIDES, drawn.sides),
            ToolInput.Size(SizeField.ANGLE, drawn.angle),
            regularity(drawn, session?.evaluation?.parameters?.inScope.orEmpty()),
        )
        is ProfileDefinition.Sketched -> listOf(sketchRow(drawn))
        // A linked face's outline is its link, listed with the links.
        is ProfileDefinition.Face -> emptyList()
        is ProfileDefinition.Frozen -> listOf(ToolInput.Reading(Language.spoken.sweepsTheOutlineItKeptWhen()))
    }
    // How far it runs bears on its far end alone; where it is placed, on none of its faces.
    val extentValues = if (face == null || isFarEnd(face)) extentValues(session) else emptyList()
    // Only a rectangle or a circle is placed by a plane and an origin: a sketch's regions and a face's outline lie where
    // they are drawn. One that makes a volume stands by its Location, as everything does; one that makes none, as a cut,
    // by where its profile is drawn, which is its location.
    val placed = profile is ProfileDefinition.Drawn
    val makesVolume = feature != null && session?.evaluation?.bodies?.keys?.any { it.creator == feature } == true
    val placing = if (face == null && placed) {
        listOfNotNull(
            choice(Language.spoken.plane(), SketchPlane.entries, plane, SketchPlane::name) { copy(plane = it) },
            ToolInput.Point("location", LOCATION_ROW, origin) { copy(origin = it) }.takeUnless { makesVolume },
        )
    } else {
        emptyList()
    }
    return listOf(type) + profileValues + extentValues + placing + listOfNotNull(targetsValue())
}

/**
 * Whether [polygon] is held regular, a constraint its inspector lists (owner, 2026-11-30): removed, each wall stands
 * where it is and moves alone; held again, the walls are regular once more.
 */
private fun ExtrudeFeature.regularity(polygon: ProfileDefinition.Polygon, parameters: Map<String, Quantity>) = ToolInput.OnOff(
    "regular",
    Language.spoken.regular(),
    polygon.regular,
    Language.spoken.holdsEveryWallTheSameDistance(),
    constraint = true,
) { held ->
    val sides = cornersOf(polygon, parameters)?.sides ?: 0
    copy(profile = polygon.copy(walls = if (held) emptyList() else List(sides) { "0 mm" }))
}

/** How far an extrusion runs: as far as its distance, without end, or up to a plane or a face picked on the model. */
internal fun ExtrudeFeature.extentValues(session: Session?): List<ToolInput> {
    val planes = session?.constructionPlanes().orEmpty()
    val runs = when (extent) {
        Extent.Distance -> Runs.DISTANCE
        is Extent.ThroughAll -> Runs.THROUGH_ALL
        is Extent.UpTo, is Extent.UpToFace, is Extent.UpToFixed -> Runs.UP_TO
    }
    val chosen = ToolInput.Choice("extent", Language.spoken.extent(), Runs.entries.map { it.label }, runs.label, OnModel.FACE) { word ->
        when (Runs.entries.first { it.label == word }) {
            Runs.DISTANCE -> copy(extent = Extent.Distance)
            // A volume without end can only take away: one that would add becomes a cut.
            Runs.THROUGH_ALL -> copy(
                extent = Extent.ThroughAll(),
                operation = if (adds(operation)) {
                    Operation.Cut(operation.targets ?: TargetScope())
                } else {
                    operation
                },
            )
            // Up to the first construction plane where the part has one, else the face picked next on the model.
            Runs.UP_TO -> planes.firstOrNull()?.let { copy(extent = Extent.UpTo(it.id)) }
        }
    }
    val upTo = { current: String ->
        ToolInput.Reference(
            "up_to",
            "Up to",
            planes.map {
                it.id.value
            },
            current,
            planeNamed(session, planes.map { it.id }),
            OnModel.FACE,
        ) {
            copy(extent = Extent.UpTo(FeatureId(it)))
        }
    }
    return listOf(chosen) + when (val runsTo = extent) {
        Extent.Distance -> listOf(ToolInput.Size(SizeField.DISTANCE, distance))
        is Extent.ThroughAll -> listOf(
            choice(Language.spoken.direction(), Direction.entries, runsTo.direction, ::runsWord) {
                copy(extent = Extent.ThroughAll(it))
            },
        )
        is Extent.UpTo -> listOf(upTo(runsTo.plane.value))
        is Extent.UpToFace -> listOf(upTo(ToolInput.ON_MODEL))
        is Extent.UpToFixed -> listOf(upTo(FIXED), ToolInput.Reading(Language.spoken.upToAPlaneFixedWhere()))
    }
}

/** Whether [face] is the far end of the extrusion that made it: the face its distance moves. */
internal fun isFarEnd(face: FaceKey): Boolean = baseOf(face.name).value.endsWith(".${ExtrusionRoles.TOP}")

/** What a revolve turns about: the sketch's x or y, a line of the sketch, or a round face's axis picked on the model. */
private fun RevolveFeature.revolveAxis(): ToolInput.Reference {
    val chosen = when (val about = axis) {
        is RevolveAxis.OfSketch -> about.direction.name
        is RevolveAxis.Line -> LINE
        is RevolveAxis.Fixed -> FIXED
        is RevolveAxis.About -> ToolInput.ON_MODEL
    }
    val named = { option: String ->
        when (option) {
            LINE -> Language.spoken.line()
            FIXED -> Language.spoken.fixed()
            else -> option
        }
    }
    // Any axis input takes a round face's axis (docs/ux-standards.md §1).
    return ToolInput.Reference("axis", Language.spoken.axis(), SketchDirection.entries.map { it.name }, chosen, named, OnModel.ROUND_FACE) {
        copy(axis = RevolveAxis.OfSketch(SketchDirection.valueOf(it)))
    }
}

/** The sketch whose curves a sweep runs along: any other with curves, or the curves picked on the model. */
private fun SweepFeature.pathValue(session: Session?): ToolInput.Reference {
    val drawn = (profile as? ProfileDefinition.Sketched)?.sketch
    val paths = session?.let { found -> found.part.features.filter { it.id != drawn }.mapNotNull { found.pathIn(it.id) } }.orEmpty()
    return ToolInput.Reference(
        "path",
        Language.spoken.path(),
        paths.map {
            it.sketch.value
        },
        // A path along the part's edges is no sketch's: none is chosen in the list, and the edges are picked on the model.
        (path as? PathReference.Curves)?.sketch?.value.orEmpty(),
        featureNamed(session),
        OnModel.PATH,
    ) { chosen ->
        paths.firstOrNull { it.sketch.value == chosen }?.let { copy(path = it) } ?: this
    }
}

/** A pattern's values: what its copies do, how many there are, how each is placed on from the last, its rows. */
private fun PatternFeature.patternValues(session: Session?): List<ToolInput> {
    val sketches = session?.part?.features?.filter { it.definition is SketchFeature }.orEmpty().map { it.id }
    val spreads = listOf(Spread.ALONG, Spread.AROUND) + if (sketches.isEmpty()) emptyList() else listOf(Spread.PATH)
    val placed = choice(Language.spoken.placed(), spreads, spreadOf(placement), Spread::label) { chosen ->
        when (chosen) {
            Spread.ALONG -> copy(placement = Placement.Along())
            Spread.AROUND -> copy(placement = Placement.Around())
            Spread.PATH -> session?.let { copy(placement = pathAlong(it, sketches.first())) }
        }
    }
    val set = { next: Placement -> copy(placement = next) }
    val placing = when (val spread = placement) {
        is Placement.Along -> listOfNotNull(
            // Along a line on the model, said so; an axis chosen lets the line go.
            spread.along?.let { line -> session?.let { ToolInput.Reading(Language.spoken.alongFollowingIt(turnAxisName(it, line))) } },
            choice(Language.spoken.along(), Axis.entries, spread.axis, Axis::name) { set(spread.copy(axis = it, along = null)) },
            ToolInput.Size(SizeField.SPACING, spread.spacing),
        )
        is Placement.Around -> listOfNotNull(
            aroundValue(session, spread, set),
            ToolInput.Point("through", Language.spoken.through(), spread.origin) { set(spread.copy(origin = it)) }.takeIf {
                spread.about ==
                    null
            },
            ToolInput.Size(SizeField.ANGLE, spread.angle),
        )
        is Placement.Path -> pathValues(session, spread, sketches, set)
    }
    return listOfNotNull(operationValue(), ToolInput.Size(SizeField.COUNT, count), placed) + placing + rowValues(session) +
        listOfNotNull(targetsValue())
}

/** A pattern along a path: the sketch whose curves it follows, over how much of it, from which end, and whether it turns. */
private fun PatternFeature.pathValues(
    session: Session?,
    spread: Placement.Path,
    sketches: List<FeatureId>,
    set: (Placement) -> FeatureDefinition,
): List<ToolInput> = listOfNotNull(
    ToolInput.Reference(
        "sketch",
        Language.spoken.sketch(),
        sketches.map {
            it.value
        },
        spread.sketch.value,
        featureNamed(session),
        OnModel.PATH,
    ) { chosen ->
        val path = session?.let { pathAlong(it, FeatureId(chosen)) }
        path?.let { set(it.copy(distance = spread.distance, reversed = spread.reversed, follows = spread.follows)) } ?: this
    },
    choice(Language.spoken.over(), listOf(false, true), spread.distance != null, {
        if (it) Language.spoken.distance() else Language.spoken.wholePath()
    }) {
        set(spread.copy(distance = if (it) spread.distance ?: PATH_DISTANCE else null))
    },
    spread.distance?.let { ToolInput.Size(SizeField.DISTANCE, it) },
    choice(Language.spoken.from(), listOf(false, true), spread.reversed, {
        if (it) Language.spoken.end() else Language.spoken.start()
    }) { set(spread.copy(reversed = it)) },
    ToolInput.OnOff("turns", TURN_WITH_PATH, spread.follows, TURN_WITH_PATH_TIP) { set(spread.copy(follows = it)) },
)

/** A pattern's second direction, which makes its row a grid: a rectangular pattern, or rows of any other. */
private fun PatternFeature.rowValues(session: Session?): List<ToolInput> = listOf(
    choice(Language.spoken.rows(), listOf(false, true), across != null, {
        if (it) Language.spoken.severalGrid() else Language.spoken.one()
    }) { chosen ->
        copy(across = if (chosen) across ?: session?.rowsAcross(this) ?: Across() else null)
    },
) + across?.let { grid ->
    listOf(
        choice(Language.spoken.rowsAlong(), Axis.entries, grid.axis, Axis::name) { copy(across = grid.copy(axis = it)) },
        ToolInput.Number("row_count", Language.spoken.rowCount(), Dimension.NONE, grid.count) { copy(across = grid.copy(count = it)) },
        ToolInput.Number("row_spacing", Language.spoken.rowSpacing(), Dimension.LENGTH, grid.spacing) {
            copy(across = grid.copy(spacing = it))
        },
    )
}.orEmpty()

/**
 * What a circular pattern repeats round: X, Y or Z through a point, a construction line, or the axis of a round face
 * picked on the model, which it follows (docs/ux-standards.md §1).
 */
private fun aroundValue(session: Session?, placement: Placement.Around, set: (Placement) -> FeatureDefinition): ToolInput.Reference {
    val lines = session?.let { found ->
        found.part.features.filter { found.evaluation.datums[it.id] is DatumGeometry.Line }.map { it.id.value }
    }.orEmpty()
    val chosen = when (val about = placement.about) {
        null -> placement.axis.name
        is RotationAxis.Construction -> about.feature.value
        else -> ToolInput.ON_MODEL
    }
    val named = { option: String -> if (option in lines) session?.nameOf(FeatureId(option)) ?: option else option }
    return ToolInput.Reference(
        "around",
        Language.spoken.around(),
        Axis.entries.map {
            it.name
        } + lines,
        chosen,
        named,
        OnModel.ROUND_FACE,
    ) { option ->
        Axis.entries.firstOrNull { it.name == option }?.let { set(placement.copy(axis = it, about = null)) }
            ?: set(placement.copy(about = RotationAxis.Construction(FeatureId(option))))
    }
}

/**
 * The plane a mirror, a cut by a plane or a draft reads, [current], each choice made by [set]: a plane parallel to the
 * model's through a point, a construction plane, or a flat face picked on the model. Its field is [asked] for.
 */
private fun planeValues(
    session: Session?,
    current: PlaneReference,
    asked: PlaneAsked = IN_PLANE,
    set: (PlaneReference) -> FeatureDefinition,
): List<ToolInput> {
    val planes = session?.constructionPlanes().orEmpty().map { it.id }
    val chosen = when (current) {
        is PlaneReference.Principal -> PRINCIPAL
        is PlaneReference.Construction -> current.feature.value
        is PlaneReference.Face -> ToolInput.ON_MODEL
        // A plane fixed when its link was cut shows what it was read from.
        is PlaneReference.Fixed -> when (val from = current.plane.from) {
            is Link.Plane -> from.plane.value
            is Link.Face -> ToolInput.ON_MODEL
            is Link.Sketch, null -> PRINCIPAL
        }
    }
    val named = { option: String -> if (option == PRINCIPAL) Language.spoken.plane() else planeNamed(session, planes)(option) }
    val options = listOf(PRINCIPAL) + planes.map { it.value }
    val reference = ToolInput.Reference(asked.name, asked.about(), options, chosen, named, OnModel.FACE) { option ->
        when {
            option == PRINCIPAL -> if (current is PlaneReference.Principal) set(current) else set(asked.principal)
            else -> set(PlaneReference.Construction(FeatureId(option)))
        }
    }
    return listOf(reference) + when (current) {
        is PlaneReference.Principal -> listOf(
            choice(Language.spoken.parallelTo(), SketchPlane.entries, current.plane, SketchPlane::name) { set(current.copy(plane = it)) },
            ToolInput.Point("through", Language.spoken.through(), current.origin) { set(current.copy(origin = it)) },
        )
        is PlaneReference.Construction, is PlaneReference.Face -> emptyList()
        is PlaneReference.Fixed -> listOf(ToolInput.Reading(Language.spoken.inAPlaneFixedWhereIt()))
    }
}

/**
 * How a plane's field is asked for: its [name] among a tool's inputs, what it says ([about]), and the [principal] plane
 * it starts from where one parallel to the model's is chosen.
 */
private class PlaneAsked(val name: String, val about: () -> String, val principal: PlaneReference.Principal)

private val IN_PLANE = PlaneAsked("plane", { "In" }, PlaneReference.Principal())

// A draft pulls along Z until told otherwise, as one made from picked faces does where they allow it.
private val NEUTRAL_PLANE = PlaneAsked("neutral_plane", { Language.spoken.neutralPlane() }, PlaneReference.Principal(SketchPlane.XY))

/**
 * A construction plane, line or point: which way it lies, a point it passes through or where it is, and whether it cuts.
 * One standing at a location of its own, or held by a link, shows that instead of the point ([StandingFields],
 * [heldPlaceOf]): one place, where it is.
 */
private fun ConstructionFeature.constructionValues(session: Session?, feature: FeatureId?): List<ToolInput> {
    val set = { changed: Datum -> copy(datum = changed) }
    // The number it is made around: an angle about a line, an offset out from a face or a plane, a portion along an edge.
    val leading = datum.leading()?.let { (field, value) -> ToolInput.Size(field, value) }
    // A plane through three points is placed by its points, a line on an axis by the axis, a plane on a face or fixed
    // where one lay by its offset; the others by a point they pass through.
    val through = when (val made = datum) {
        is Datum.Plane -> ToolInput.Point("through", Language.spoken.through(), made.origin) { set(made.copy(origin = it)) }
        is Datum.Line -> ToolInput.Point("through", Language.spoken.through(), made.origin) { set(made.copy(origin = it)) }
        is Datum.Point -> ToolInput.Point("through", Language.spoken.through(), made.origin) { set(made.copy(origin = it)) }
        else -> null
    }
    val placed = session != null && feature != null && (!session.constructionAsMade(feature) || session.constructionLinked(feature))
    val places = listOfNotNull(leading, through.takeUnless { placed })
    return datumValues(session) + places + if (datum.isPlane) cuttingValues() else emptyList()
}

/** What a construction plane, line or point is, said, and the way it lies where that is set here. */
private fun ConstructionFeature.datumValues(session: Session?): List<ToolInput> {
    val set = { changed: Datum -> copy(datum = changed) }
    val onLink = { link: FaceLink -> session?.let { Names.onLink(it.part, link) } ?: link.made }
    val runs = { runs: Direction -> choice(Language.spoken.runs(), Direction.entries, runs, ::runsWord) { set(datum.withRuns(it)) } }
    val heading = { text: String -> ToolInput.Reading(text, heading = true) }
    return when (val made = datum) {
        is Datum.Plane -> listOf(
            heading(PLANE),
            choice(Language.spoken.parallelTo(), SketchPlane.entries, made.plane, SketchPlane::name) { set(made.copy(plane = it)) },
        )
        is Datum.Line -> listOf(
            heading(LINE_HEADING),
            ToolInput.Reading(
                if (made.runs ==
                    Direction.BOTH
                ) {
                    Language.spoken.withoutEndBothWays()
                } else {
                    Language.spoken.fromItsPointWithoutEndOne()
                },
            ),
            choice(Language.spoken.along(), Axis.entries, made.axis, Axis::name) { set(made.copy(axis = it)) },
            runs(made.runs),
        )
        is Datum.Point -> listOf(heading(POINT))
        is Datum.ThroughPoints -> listOf(heading(PLANE), ToolInput.Reading(Language.spoken.aPlaneWithoutBoundsThroughThree())) +
            made.points.mapIndexed { index, point ->
                ToolInput.Point("point_${index + 1}", "Point ${index + 1}", point) { moved ->
                    set(made.copy(points = made.points.mapIndexed { at, old -> if (at == index) moved else old }))
                }
            }
        is Datum.Through -> listOfNotNull(
            heading(throughHeading(made)),
            ToolInput.Reading(placedBy(made, onLink)),
            runs(made.runs).takeUnless {
                made.planar
            },
        )
        is Datum.OnAxis -> listOf(
            heading(
                if (made.runs ==
                    Direction.BOTH
                ) {
                    LINE_HEADING
                } else {
                    RAY
                },
            ),
            ToolInput.Reading(placedBy(made, onLink)),
            runs(made.runs),
        )
        is Datum.Between, is Datum.Centroid, is Datum.FixedLine, is Datum.OnFace, is Datum.Fixed, is Datum.AtAngle -> listOf(
            heading(headingOf(made)),
            ToolInput.Reading(placedBy(made, onLink)),
        )
    }
}

/** What construction geometry placed by the model is called. */
private fun headingOf(datum: Datum): String = when (datum) {
    is Datum.Between, is Datum.Centroid, is Datum.Point -> POINT
    is Datum.FixedLine -> if (datum.runs == Direction.BOTH) LINE_HEADING else RAY
    is Datum.AtAngle -> if (datum.line) LINE_HEADING else PLANE
    else -> PLANE
}

/** Where construction geometry placed by the model lies, said, each face it follows named by [onLink]. */
private fun placedBy(datum: Datum, onLink: (FaceLink) -> String): String = when (datum) {
    is Datum.Between -> datum.ends.map { onLink(it.faces.first()) }.let { ends ->
        when {
            ends.size == 1 && datum.along != null -> Language.spoken.partWayAlongTheEdgeOf(ends.single())
            ends.size == 1 -> Language.spoken.atTheMiddleOfTheEdge(ends.single())
            else -> "Midway between corners of ${ends.joinToString(" and ")}, following them"
        }
    }
    is Datum.Centroid -> "At the centroid of faces of ${datum.faces.map(onLink).distinct().joinToString(" and ")}, following them"
    is Datum.Through -> "Through ${if (datum.planar) "three" else "two"} places on " +
        "${datum.places.map { onLink(it.faces.first()) }.distinct().joinToString(" and ")}, following them"
    is Datum.OnAxis -> Language.spoken.alongTheAxisOfFollowingIt(onLink(datum.link))
    is Datum.FixedLine -> if (datum.from !=
        null
    ) {
        Language.spoken.fixedWhereTheAxisItWas()
    } else {
        Language.spoken.fixedAlongItsDirectionWhereIt()
    }
    is Datum.OnFace -> Language.spoken.onTheFaceOutFromIt(onLink(datum.link))
    is Datum.Fixed -> Language.spoken.fixedWhereAFaceOrPlane()
    is Datum.AtAngle -> if (datum.line) {
        Language.spoken.squareToALineFixedWhere(datum.reference)
    } else {
        Language.spoken.atAnAngleAboutALine(datum.reference)
    }
    is Datum.Plane, is Datum.Line, is Datum.Point, is Datum.ThroughPoints -> error("${datum::class.simpleName} is placed by its own values")
}

/**
 * Whether a plane cuts: a plain plane, or a cutting plane that splits the volumes it crosses, with which pieces it keeps,
 * whether pieces that come apart are volumes of their own, and the volumes it splits.
 */
private fun ConstructionFeature.cuttingValues(): List<ToolInput> {
    val kind =
        choice(Language.spoken.kind(), listOf(false, true), cutting != null, {
            if (it) Language.spoken.cutting() else Language.spoken.plain()
        }) { cuts ->
            copy(cutting = cutting.takeIf { cuts } ?: Cutting().takeIf { cuts })
        }
    val cuts = cutting ?: return listOf(kind)
    return listOf(
        kind,
        choice(Language.spoken.keep(), Keep.entries, cuts.keep, ::keepLabel) { copy(cutting = cuts.copy(keep = it)) },
        ToolInput.OnOff("separate_volumes", SEPARATE_VOLUMES, cuts.separate, SEPARATE_TIP) { copy(cutting = cuts.copy(separate = it)) },
        ToolInput.Targets(cuts.targets),
    )
}

/** [this] line or ray running as [runs] says, where it is one that runs. */
private fun Datum.withRuns(runs: Direction): Datum = when (this) {
    is Datum.Line -> copy(runs = runs)
    is Datum.Through -> copy(runs = runs)
    is Datum.OnAxis -> copy(runs = runs)
    else -> this
}

/** The part's construction planes of every kind. */
internal fun Session.constructionPlanes() = part.features.filter { feature ->
    (feature.definition as? ConstructionFeature)?.datum?.isPlane ==
        true
}

/** What a plane of [planes], by id, is called in [session]. */
private fun planeNamed(session: Session?, planes: List<FeatureId>): (String) -> String = { option ->
    when {
        option == ToolInput.ON_MODEL -> OnModel.FACE.word
        option == FIXED -> Language.spoken.fixed()
        FeatureId(option) in planes -> session?.nameOf(FeatureId(option)) ?: option
        else -> Language.spoken.aPlaneNoLongerThere()
    }
}

/** What a feature, by id, is called in [session]. */
private fun featureNamed(session: Session?): (String) -> String = { option -> session?.nameOf(FeatureId(option)) ?: option }

/** Along the path sketch [sketch] draws: its lines and arcs meeting end to end, or its circle where it draws only circles. */
internal fun pathAlong(session: Session, sketch: FeatureId): Placement.Path {
    val curves = (session.part.feature(sketch).definition as SketchFeature).sketch.curves
    return Placement.Path(sketch, curves.filterNot { it is SketchCurve.Circle }.ifEmpty { curves.take(1) }.map { it.id })
}

/** What a line or plane through places on the model is called. */
private fun throughHeading(datum: Datum.Through): String = when {
    datum.planar -> PLANE
    datum.runs == Direction.BOTH -> LINE_HEADING
    else -> RAY
}

/** What a cutting plane keeping [keep] keeps, as its choice says it. */
internal fun keepLabel(keep: Keep): String = when (keep) {
    Keep.BEHIND -> BEHIND
    Keep.BOTH -> Language.spoken.both()
    Keep.IN_FRONT -> IN_FRONT
}

/** Which way a line runs from its point, or an extrusion without end: both ways, or along or against its axis. */
private fun runsWord(direction: Direction): String = when (direction) {
    Direction.ALONG -> Language.spoken.along()
    Direction.AGAINST -> Language.spoken.against()
    Direction.BOTH -> Language.spoken.bothWays()
}

private fun shapeWord(shape: BlendShape) = shape.word.replaceFirstChar(Char::uppercase)

/** The profile an extrusion draws itself. */
private enum class Outline(private val labelSaid: () -> String) {
    RECTANGLE({ Language.spoken.rectangle() }),
    CIRCLE({ Language.spoken.circle() }),
    POLYGON({ Language.spoken.polygon() }),
    ;

    /** The words, in the language spoken now. */
    val label: String get() = labelSaid()

    /** [drawn] drawn as this outline instead, round [radius]: a rectangle as wide as the circle round it, the same one kept. */
    fun from(drawn: ProfileDefinition, radius: String): ProfileDefinition = when (this) {
        RECTANGLE -> drawn as? ProfileDefinition.Rectangle ?: "2 * ($radius)".let { ProfileDefinition.Rectangle(it, it) }
        CIRCLE -> drawn as? ProfileDefinition.Circle ?: ProfileDefinition.Circle(radius)
        POLYGON -> drawn as? ProfileDefinition.Polygon ?: ProfileDefinition.Polygon(radius, FIRST_SIDES.toString())
    }
}

/** How far an extrusion runs: as far as its distance, without end, or up to a plane. */
private enum class Runs(private val labelSaid: () -> String) {
    DISTANCE({ Language.spoken.distance() }),
    THROUGH_ALL({ Language.spoken.infinite() }),
    UP_TO({ "Up to" }),
    ;

    /** The words, in the language spoken now. */
    val label: String get() = labelSaid()
}

/** How a pattern places its copies. */
private enum class Spread(private val labelSaid: () -> String) {
    ALONG({ Language.spoken.along() }),
    AROUND({ Language.spoken.around() }),
    PATH({ Language.spoken.path() }),
    ;

    /** The words, in the language spoken now. */
    val label: String get() = labelSaid()
}

private fun spreadOf(placement: Placement): Spread = when (placement) {
    is Placement.Along -> Spread.ALONG
    is Placement.Around -> Spread.AROUND
    is Placement.Path -> Spread.PATH
}

/** How far along its path a pattern set to spread over less than the whole of it starts at. */
private const val PATH_DISTANCE = "10 mm"

// How many definitions a kind's choices are followed to: more than any kind's choices make.
private const val MOST_VARIANTS = 512

private val PROFILE: String get() = Language.spoken.profile()

/**
 * A code element's values: what it does, where its script's zero stands while it makes no volume (one that makes one
 * stands at its Location, as everything does), the volumes it acts on, and its code.
 */
private fun CodeFeature.codeValues(session: Session?, feature: FeatureId?): List<ToolInput> {
    val makes = session != null && feature != null && session.evaluation.bodies.keys.any { it.creator == feature }
    return listOfNotNull(
        operationValue(),
        ToolInput.Point("location", LOCATION_ROW, origin) { copy(origin = it) }.takeIf { !makes },
        targetsValue(),
        ToolInput.Code(source) { copy(source = it) },
    )
}

/**
 * A sketch's values, each set from where it is solved now: the plane it is drawn on, where it is in no sketch and on no
 * face, and where it stands, its Location, or its Offset from what it is drawn in or on.
 */
private fun SketchFeature.sketchValues(session: Session?, feature: FeatureId?): List<ToolInput> {
    val base = if (session != null && feature != null) session.settledSketch(feature, sketch) else sketch
    val onSomething = base.parent != null || base.face != null || base.faceLink != null
    return listOfNotNull(
        choice(Language.spoken.plane(), SketchPlane.entries, base.plane, SketchPlane::name) {
            SketchFeature(base.copy(plane = it))
        }.takeIf { !onSomething },
        ToolInput.Point("location", if (onSomething || base.on != null) OFFSET else LOCATION_ROW, base.origin) {
            SketchFeature(base.copy(origin = it))
        },
    )
}

private val OFFSET: String get() = Language.spoken.offset()

// What a face move's Type says it does.
private val EXTEND_WORD: String get() = Language.spoken.extend()
private val CUT_WORD: String get() = Language.spoken.cut()

/** What the switch that keeps a feature's pieces that do not touch as volumes of their own is called, and what it does. */
internal val SEPARATE_VOLUMES: String get() = Language.spoken.separateVolumes()
internal val SEPARATE_TIP: String get() = Language.spoken.piecesThatDoNotTouchBecome()
private val TURN_WITH_PATH: String get() = Language.spoken.turnWithPath()
private val TURN_WITH_PATH_TIP: String get() = Language.spoken.eachCopyTurnsAsThePath()
private val ALONG_NORMAL: String get() = Language.spoken.alongTheNormal()
private val AGAINST_NORMAL: String get() = Language.spoken.againstTheNormal()
private val BEHIND: String get() = Language.spoken.behind()
private val IN_FRONT: String get() = Language.spoken.inFront()
private const val PRINCIPAL = "principal"
private const val FIXED = "fixed"
private const val LINE = "line"
private val PLANE: String get() = Language.spoken.constructionPlane()
private val LINE_HEADING: String get() = Language.spoken.constructionLine()
private val RAY: String get() = Language.spoken.constructionRay()
private val POINT: String get() = Language.spoken.constructionPoint()
