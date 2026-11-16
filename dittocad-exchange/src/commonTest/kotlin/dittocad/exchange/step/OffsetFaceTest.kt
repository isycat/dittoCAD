package dittocad.exchange.step

import dittocad.kernel.check.area
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

private const val RADIUS = 2.0
private const val TALL = 5.0
private const val STEPS = 16
private const val EXACT = 1e-9

/** Millimetres and radians for the wall the file holds, and the end of the file. */
private val CONTEXT = """#53=(LENGTH_UNIT() NAMED_UNIT(*) SI_UNIT(.MILLI.,.METRE.));
#54=(NAMED_UNIT(*) PLANE_ANGLE_UNIT() SI_UNIT(${'$'},.RADIAN.));
#56=UNCERTAINTY_MEASURE_WITH_UNIT(LENGTH_MEASURE(1.0E-7),#53,'distance_accuracy_value','');
#57=(GEOMETRIC_REPRESENTATION_CONTEXT(3) GLOBAL_UNCERTAINTY_ASSIGNED_CONTEXT((#56)) GLOBAL_UNIT_ASSIGNED_CONTEXT((#53,#54)) REPRESENTATION_CONTEXT('',''));
#58=ADVANCED_BREP_SHAPE_REPRESENTATION('wall',(#44,#4),#57);
ENDSEC;
END-ISO-10303-21;
"""

/**
 * A face on an offset of a quarter cylinder written as a rational B-spline, bounded by its two arcs and the two lines
 * between: six files of a public parts library, bottles, a cup and ducts, left such faces out. It is read on the offset
 * itself, every point of its edges on it, with the area of the cylinder the distance makes, written back as an offset
 * and read again the same: outwards, and inwards past the axis, where the face runs round the far side of it. On an
 * offset of a cylinder it is read on the cylinder the distance makes.
 */
class OffsetFaceTest {
    private fun real(value: Double) = StepWriter.real(value)

    private fun point(x: Double, y: Double, z: Double) = "CARTESIAN_POINT('',(${real(x)},${real(y)},${real(z)}))"

    /** The quarter of radius [RADIUS] as a rational B-spline on the points #5 to #10. */
    private val quarter = real(sqrt(2.0) / 2).let { w ->
        """(BOUNDED_SURFACE() B_SPLINE_SURFACE(2,1,((#5,#6),(#7,#8),(#9,#10)),.UNSPECIFIED.,.F.,.F.,.F.)
B_SPLINE_SURFACE_WITH_KNOTS((3,3),(2,2),(0.0,1.0),(0.0,${real(TALL)}),.UNSPECIFIED.) GEOMETRIC_REPRESENTATION_ITEM()
RATIONAL_B_SPLINE_SURFACE(((1.0,1.0),($w,$w),(1.0,1.0))) REPRESENTATION_ITEM('') SURFACE())"""
    }

    /** The file of the face [distance] off the quarter of radius [RADIUS], a B-spline or, not [spline], a cylinder. */
    private fun file(distance: Double, spline: Boolean = true): String {
        val r = RADIUS + distance
        return """ISO-10303-21;
HEADER;
FILE_DESCRIPTION(('offset'),'2;1');
FILE_NAME('offset','2026-11-16T00:00:00',(''),(''),'','','');
FILE_SCHEMA(('AP214'));
ENDSEC;
DATA;
#1=CARTESIAN_POINT('',(0.0,0.0,0.0));
#2=DIRECTION('',(0.0,0.0,1.0));
#3=DIRECTION('',(1.0,0.0,0.0));
#4=AXIS2_PLACEMENT_3D('',#1,#2,#3);
#5=${point(RADIUS, 0.0, 0.0)};
#6=${point(RADIUS, 0.0, TALL)};
#7=${point(RADIUS, RADIUS, 0.0)};
#8=${point(RADIUS, RADIUS, TALL)};
#9=${point(0.0, RADIUS, 0.0)};
#10=${point(0.0, RADIUS, TALL)};
#11=${if (spline) quarter else "CYLINDRICAL_SURFACE('',#4,${real(RADIUS)})"};
#12=OFFSET_SURFACE('',#11,${real(distance)},.F.);
#13=CIRCLE('',#4,${real(abs(r))});
#14=CARTESIAN_POINT('',(0.0,0.0,${real(TALL)}));
#15=AXIS2_PLACEMENT_3D('',#14,#2,#3);
#16=CIRCLE('',#15,${real(abs(r))});
#20=${point(r, 0.0, 0.0)};
#21=VERTEX_POINT('',#20);
#22=${point(0.0, r, 0.0)};
#23=VERTEX_POINT('',#22);
#24=${point(0.0, r, TALL)};
#25=VERTEX_POINT('',#24);
#26=${point(r, 0.0, TALL)};
#27=VERTEX_POINT('',#26);
#28=VECTOR('',#2,1.0);
#29=LINE('',#22,#28);
#30=LINE('',#20,#28);
#31=EDGE_CURVE('',#21,#23,#13,.T.);
#32=EDGE_CURVE('',#23,#25,#29,.T.);
#33=EDGE_CURVE('',#27,#25,#16,.T.);
#34=EDGE_CURVE('',#21,#27,#30,.T.);
#35=ORIENTED_EDGE('',*,*,#31,.T.);
#36=ORIENTED_EDGE('',*,*,#32,.T.);
#37=ORIENTED_EDGE('',*,*,#33,.F.);
#38=ORIENTED_EDGE('',*,*,#34,.F.);
#40=EDGE_LOOP('',(#35,#36,#37,#38));
#41=FACE_BOUND('',#40,.T.);
#42=ADVANCED_FACE('wall',(#41),#12,.T.);
#43=CLOSED_SHELL('',(#42));
#44=MANIFOLD_SOLID_BREP('wall',#43);
$CONTEXT"""
    }

    /**
     * The face read from [text] lies on an offset of a B-spline, or not [spline] a cylinder, its edges on it, and measures
     * the quarter cylinder [distance] makes.
     */
    private fun assertRead(text: String, distance: Double, what: String, spline: Boolean = true): Face {
        val face = StepImport.read(text).single().body.faces.single()
        val surface = face.surface
        val kind = if (spline) surface is OffsetSurface else surface is Cylinder && abs(surface.radius - abs(RADIUS + distance)) <= EXACT
        assertTrue(kind, "$what: the face lies on $surface")
        face.edges.forEach { edge ->
            (0..STEPS).map { edge.curve.point(edge.start + (edge.end - edge.start) * it / STEPS) }.forEach { p ->
                assertTrue(abs(surface.signedDistance(p)) <= EXACT, "$what: $p of an edge lies ${surface.signedDistance(p)} off the face")
            }
        }
        val area = abs(RADIUS + distance) * PI / 2 * TALL
        assertTrue(abs(abs(face.area()) - area) <= area * EXACT, "$what: the face measures ${face.area()}, the quarter $area")
        return face
    }

    private fun assertRoundTrip(distance: Double) {
        val face = assertRead(file(distance), distance, "offset $distance")
        val written = StepExport.write(
            "wall",
            listOf(StepSolid("wall", StepImport.read(file(distance)).single().body)),
            "2026-11-16T00:00:00",
        )
        assertTrue("OFFSET_SURFACE" in written, "offset $distance: the face is not written on an offset")
        val again = assertRead(written, distance, "offset $distance written and read again")
        assertTrue(again.forward == face.forward, "offset $distance: written and read again, the face looks the other way")
    }

    @Test
    fun aFaceOnAnOffsetOutwardsIsRead() = assertRoundTrip(1.0)

    @Test
    fun aFaceOnAnOffsetPastTheAxisIsRead() = assertRoundTrip(-RADIUS - 1.0)

    /** An offset of a cylinder is the cylinder the distance makes, its face the same way round as on the B-spline's. */
    @Test
    fun aFaceOnAnOffsetOfACylinderIsReadOnACylinder() {
        listOf(1.0, -RADIUS - 1.0).forEach { distance ->
            val onSpline = assertRead(file(distance), distance, "offset $distance")
            val onCylinder = assertRead(file(distance, spline = false), distance, "offset $distance of a cylinder", spline = false)
            assertTrue(onCylinder.forward == onSpline.forward, "offset $distance: the face on the cylinder looks the other way")
        }
    }
}
