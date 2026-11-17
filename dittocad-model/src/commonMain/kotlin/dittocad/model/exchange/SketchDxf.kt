package dittocad.model.exchange

import dittocad.exchange.dxf.Dxf
import dittocad.exchange.dxf.DxfCurve
import dittocad.kernel.math.Vec2
import dittocad.model.document.EquationCurve
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.SketchGeometry

/** A sketch with a DXF drawing's curves added, and what the user should know of how the drawing was read. */
class ReadSketch(val sketch: SketchDefinition, val notice: String?)

/**
 * Sketches as DXF drawings, in the sketch's own plane and millimetres: its curves where they are solved, written; and a
 * drawing's lines, arcs and circles added to a sketch as its curves, ends that meet made one point so they bound regions.
 */
object SketchDxf {
    /** [sketch], solved to [geometry], as a DXF drawing named [name]. */
    fun write(sketch: SketchDefinition, geometry: SketchGeometry?, name: String): String {
        val placed = sketch.points.associate { it.id to Vec2(it.x, it.y) }
        fun at(point: SketchPointId) = geometry?.points?.get(point) ?: placed[point] ?: Vec2(0.0, 0.0)
        fun radius(curve: SketchCurve, drawn: Double) = geometry?.radii?.get(curve.id) ?: drawn
        return Dxf.write(
            name,
            sketch.curves.flatMap { curve ->
                when (curve) {
                    is SketchCurve.Line -> listOf(DxfCurve.Line(at(curve.start), at(curve.end), curve.construction))
                    is SketchCurve.Circle -> listOf(DxfCurve.Circle(at(curve.centre), radius(curve, curve.radius), curve.construction))
                    is SketchCurve.Arc ->
                        listOf(
                            DxfCurve.Arc(at(curve.centre), radius(curve, curve.radius), at(curve.start), at(curve.end), curve.construction),
                        )
                    // DXF has no formula: the curve goes as the lines of its trace, each within a thousandth of a millimetre of it.
                    is EquationCurve, is SketchCurve.Spline -> geometry?.traces?.get(curve.id).orEmpty().zipWithNext { a, b ->
                        DxfCurve.Line(a, b, curve.construction)
                    }
                }
            },
        )
    }

    /**
     * [sketch] with the curves of the DXF drawing [text] added; throws IllegalArgumentException when it is not a DXF file
     * this reads. Lines' and polylines' points come first, exact as written, so an arc's end, which DXF gives as an angle,
     * meets them where it ends within [MEET] millimetres.
     */
    fun read(text: String, sketch: SketchDefinition): ReadSketch {
        val drawing = Dxf.read(text)
        require(drawing.curves.isNotEmpty()) {
            listOfNotNull("it has no lines, arcs or circles", drawing.notice?.replaceFirstChar { it.lowercase() }).joinToString("; ")
        }
        var into = sketch
        val added = ArrayList<Pair<SketchPointId, Vec2>>()
        fun point(at: Vec2): SketchPointId = added.firstOrNull { it.second.distanceTo(at) <= MEET }?.first
            ?: into.addingPoint(at.x, at.y).let { (next, id) ->
                into = next
                added += id to at
                id
            }
        fun curve(make: (dittocad.model.document.SketchCurveId) -> SketchCurve) {
            into = into.addingCurve(make).first
        }
        // Lines first: their ends are exact; arcs' ends meet them.
        val ordered = drawing.curves.sortedBy { if (it is DxfCurve.Line) 0 else 1 }
        ordered.forEach { drawn ->
            when (drawn) {
                is DxfCurve.Line -> {
                    val (start, end) = point(drawn.start) to point(drawn.end)
                    if (start != end) curve { SketchCurve.Line(it, start, end, drawn.construction) }
                }
                is DxfCurve.Circle -> {
                    val centre = point(drawn.centre)
                    curve { SketchCurve.Circle(it, centre, drawn.radius, drawn.construction) }
                }
                is DxfCurve.Arc -> {
                    val centre = point(drawn.centre)
                    // An arc all the way round, as some programs draw a circle, is the circle.
                    if (drawn.start.distanceTo(drawn.end) <= MEET) {
                        curve { SketchCurve.Circle(it, centre, drawn.radius, drawn.construction) }
                    } else {
                        val (start, end) = point(drawn.start) to point(drawn.end)
                        curve { SketchCurve.Arc(it, centre, start, end, drawn.radius, drawn.construction) }
                    }
                }
            }
        }
        return ReadSketch(into, drawing.notice)
    }

    /** How near two ends are to be one point, in millimetres: a millionth, as meshes weld. */
    const val MEET = 1e-6
}
