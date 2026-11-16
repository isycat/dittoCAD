package dittocad.exchange.step

import dittocad.kernel.check.area
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.cosh
import kotlin.math.sinh
import kotlin.test.Test
import kotlin.test.assertTrue

private const val A = 2.0
private const val B = 1.0
private const val FOCAL = 0.75
private const val FROM = -1.0
private const val TO = 1.5

/** Above the origin, so the plate is no void. */
private const val LIFTED = 3.0
private const val STEPS = 40
private const val EXACT = 1e-9

/**
 * A flat plate bounded by the arc of a hyperbola or of a parabola and the chord across it, as a chamfer's flat meets a
 * cone or a nut's flank meets its chamfer: 25 files of a public parts library, nuts, servo horns and motor screws among
 * them, had faces left out for an edge on a hyperbola. The arc is read exactly, through every point of the conic, and the
 * plate has the area the conic and its chord bound.
 */
class ConicEdgeTest {
    /** A file of one face on the plane at [LIFTED], bounded by [conic] from [start] to [end] and the line back. */
    private fun file(conic: String, start: Vec3, end: Vec3): String {
        val (s, e) = listOf(start, end).map { p -> listOf(p.x, p.y, p.z).joinToString(",", transform = StepWriter::real) }
        val back = (start - end).normalized().let { d -> listOf(d.x, d.y, d.z).joinToString(",", transform = StepWriter::real) }
        return """ISO-10303-21;
HEADER;
FILE_DESCRIPTION(('conic'),'2;1');
FILE_NAME('conic','2026-11-16T00:00:00',(''),(''),'','','');
FILE_SCHEMA(('AP214'));
ENDSEC;
DATA;
#1=CARTESIAN_POINT('',(0.0,0.0,$LIFTED));
#2=DIRECTION('',(0.0,0.0,1.0));
#3=DIRECTION('',(1.0,0.0,0.0));
#4=AXIS2_PLACEMENT_3D('',#1,#2,#3);
#5=PLANE('',#4);
#6=$conic;
#10=CARTESIAN_POINT('',($s));
#11=VERTEX_POINT('',#10);
#12=CARTESIAN_POINT('',($e));
#13=VERTEX_POINT('',#12);
#14=EDGE_CURVE('',#11,#13,#6,.T.);
#15=DIRECTION('',($back));
#16=VECTOR('',#15,1.0);
#17=LINE('',#12,#16);
#18=EDGE_CURVE('',#13,#11,#17,.T.);
#20=ORIENTED_EDGE('',*,*,#14,.T.);
#21=ORIENTED_EDGE('',*,*,#18,.T.);
#40=EDGE_LOOP('',(#20,#21));
#41=FACE_BOUND('',#40,.T.);
#42=ADVANCED_FACE('plate',(#41),#5,.T.);
#43=CLOSED_SHELL('',(#42));
#44=MANIFOLD_SOLID_BREP('plate',#43);
#53=(LENGTH_UNIT() NAMED_UNIT(*) SI_UNIT(.MILLI.,.METRE.));
#54=(NAMED_UNIT(*) PLANE_ANGLE_UNIT() SI_UNIT(${'$'},.RADIAN.));
#56=UNCERTAINTY_MEASURE_WITH_UNIT(LENGTH_MEASURE(1.0E-7),#53,'distance_accuracy_value','');
#57=(GEOMETRIC_REPRESENTATION_CONTEXT(3) GLOBAL_UNCERTAINTY_ASSIGNED_CONTEXT((#56)) GLOBAL_UNIT_ASSIGNED_CONTEXT((#53,#54)) REPRESENTATION_CONTEXT('',''));
#58=ADVANCED_BREP_SHAPE_REPRESENTATION('plate',(#44,#4),#57);
ENDSEC;
END-ISO-10303-21;
"""
    }

    /** The plate read from [text]: every point of its conic edge on the conic [on] says, and its area [area]. */
    private fun assertRead(text: String, area: Double, on: (Vec3) -> Double, what: String) {
        val face = StepImport.read(text).single().body.faces.single()
        val arc = face.edges.first { it.curve is BSplineCurve }
        (0..STEPS).map { arc.curve.point(arc.start + (arc.end - arc.start) * it / STEPS) }.forEach { p ->
            assertTrue(abs(on(p)) <= EXACT && abs(p.z - LIFTED) <= EXACT, "$what: $p of the edge is off the conic by ${on(p)}")
        }
        assertTrue(abs(abs(face.area()) - area) <= area * EXACT, "$what: the plate measures ${face.area()}, the conic bounds $area")
    }

    /** Half of the cross of the chord's ends: what Green's theorem adds for the straight way back. */
    private fun chordTerm(start: Vec3, end: Vec3) = (end.x * start.y - end.y * start.x) / 2

    @Test
    fun aHyperbolasArcIsReadExactly() {
        val at = { t: Double -> Vec3(A * cosh(t), B * sinh(t), LIFTED) }
        val (start, end) = at(FROM) to at(TO)
        // x dy - y dx along the arc is a b dt.
        val area = abs(A * B * (TO - FROM) / 2 + chordTerm(start, end))
        val on = { p: Vec3 -> (p.x / A) * (p.x / A) - (p.y / B) * (p.y / B) - 1.0 }
        assertRead(file("HYPERBOLA('',#4,$A,$B)", start, end), area, on, "a hyperbola")
        assertRead(file("HYPERBOLA('',#4,$A,$B)", end, start), area, on, "a hyperbola run the other way")
    }

    @Test
    fun aParabolasArcIsReadExactly() {
        val at = { t: Double -> Vec3(FOCAL * t * t, 2 * FOCAL * t, LIFTED) }
        val (start, end) = at(FROM) to at(TO)
        // x dy - y dx along the arc is -2 f² t² dt.
        val area = abs(-FOCAL * FOCAL * (TO * TO * TO - FROM * FROM * FROM) / 3 + chordTerm(start, end))
        val on = { p: Vec3 -> p.y * p.y - 4 * FOCAL * p.x }
        assertRead(file("PARABOLA('',#4,$FOCAL)", start, end), area, on, "a parabola")
    }
}
