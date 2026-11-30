package dittocad.model.document

/*
 * A sketch's points and lines held to the model are held by ordinary links (Model: links, one link mechanism; owner,
 * decision 4, 2026-11-30): a point to a corner, a spot along an edge, an edge's middle, a round edge's centre or a spot on
 * a face; a line along an axis or a straight edge. Each is a [SnapLink] whose handle is the sketch's point or line, so it
 * shows, unlinks and says why it is not holding as every link does.
 */

/** The handle of point [point] of sketch [sketch] in part [part], as a link holds it at its place. */
fun sketchPointHandle(part: PartId, sketch: FeatureId, point: SketchPointId) =
    SnappedHandle(part, HandleOwner.Feature(sketch), listOf(POINT + point.value))

/** The handle of the way line [line] of sketch [sketch] in part [part] runs, as a link holds it along its place's way. */
fun sketchWayHandle(part: PartId, sketch: FeatureId, line: SketchCurveId) =
    SnappedHandle(part, HandleOwner.Feature(sketch), listOf(WAY + line.value))

/** The sketch point this handle is, where it is one. */
val SnappedHandle.sketchPoint: SketchPointId?
    get() = names.singleOrNull()?.takeIf { it.startsWith(POINT) }?.let { SketchPointId(it.removePrefix(POINT)) }

/** The sketch line whose way this handle is, where it is one. */
val SnappedHandle.sketchWay: SketchCurveId?
    get() = names.singleOrNull()?.takeIf { it.startsWith(WAY) }?.let { SketchCurveId(it.removePrefix(WAY)) }

/** Whether this handle is a sketch's point or line's way, which the sketch's solve holds rather than a feature's numbers. */
val SnappedHandle.ofSketch: Boolean get() = sketchPoint != null || sketchWay != null

/** The links holding the points and lines of sketch [sketch] of part [part]. */
fun Document.sketchLinksOf(part: PartId, sketch: FeatureId): List<SnapLink> =
    snapLinksOf(part, HandleOwner.Feature(sketch)).filter { it.handle.ofSketch }

private const val POINT = "point "
private const val WAY = "way "
