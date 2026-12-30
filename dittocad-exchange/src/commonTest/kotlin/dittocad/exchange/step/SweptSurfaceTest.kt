package dittocad.exchange.step

import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.mesh.Tessellator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val RADIUS = 3.0
private const val HEIGHT = 7.0
private const val MAJOR = 4.0
private const val MINOR = 2.5
private const val RING = 9.0

/**
 * Faces on the surfaces a file sweeps from a curve: SURFACE_OF_LINEAR_EXTRUSION and SURFACE_OF_REVOLUTION, written for
 * a side drawn from a sketch's curve. A face on one was not read, and its solid was open. Each is read exactly: as a
 * cylinder or a ball where it is one, and as a rational B-spline otherwise.
 */
class SweptSurfaceTest {
    private fun file(entities: String, faces: String): String = """ISO-10303-21;
HEADER;
FILE_DESCRIPTION(('swept'),'2;1');
FILE_NAME('swept','2026-11-13T00:00:00',(''),(''),'','','');
FILE_SCHEMA(('AP214'));
ENDSEC;
DATA;
#1=CARTESIAN_POINT('',(0.0,0.0,0.0));
#2=DIRECTION('',(0.0,0.0,1.0));
#3=DIRECTION('',(1.0,0.0,0.0));
#4=AXIS2_PLACEMENT_3D('',#1,#2,#3);
$entities
#43=CLOSED_SHELL('',($faces));
#44=MANIFOLD_SOLID_BREP('swept',#43);
#53=(LENGTH_UNIT() NAMED_UNIT(*) SI_UNIT(.MILLI.,.METRE.));
#54=(NAMED_UNIT(*) PLANE_ANGLE_UNIT() SI_UNIT(${'$'},.RADIAN.));
#55=(NAMED_UNIT(*) SI_UNIT(${'$'},.STERADIAN.) SOLID_ANGLE_UNIT());
#56=UNCERTAINTY_MEASURE_WITH_UNIT(LENGTH_MEASURE(1.0E-7),#53,'distance_accuracy_value','confusion accuracy');
#57=(GEOMETRIC_REPRESENTATION_CONTEXT(3) GLOBAL_UNCERTAINTY_ASSIGNED_CONTEXT((#56)) GLOBAL_UNIT_ASSIGNED_CONTEXT((#53,#54,#55)) REPRESENTATION_CONTEXT('Context #1','3D Context with UNIT and UNCERTAINTY'));
#58=ADVANCED_BREP_SHAPE_REPRESENTATION('swept',(#44,#4),#57);
#59=APPLICATION_CONTEXT('managed model based 3d engineering');
#61=PRODUCT_CONTEXT('',#59,'mechanical');
#62=PRODUCT_DEFINITION_CONTEXT('part definition',#59,'design');
#63=PRODUCT('swept','swept','',(#61));
#65=PRODUCT_DEFINITION_FORMATION('','',#63);
#66=PRODUCT_DEFINITION('design','',#65,#62);
#67=PRODUCT_DEFINITION_SHAPE('','',#66);
#68=SHAPE_DEFINITION_REPRESENTATION(#67,#58);
ENDSEC;
END-ISO-10303-21;
"""

    private fun real(value: Double) = StepWriter.real(value)

    /**
     * A prism: a closed profile curve at z = 0 and again at [HEIGHT] ([bottom] and [top], each a curve on placement #4
     * and #6 whose point at its parameter 0 is ([start], 0)), its side the profile swept along [vector] (+z or -z, the
     * side's face [sense] chosen so it faces out either way), and flat ends.
     */
    private fun prism(bottom: String, top: String, start: Double, vector: String, sense: String): String {
        val (s, h) = real(start) to real(HEIGHT)
        return file(
            """#5=CARTESIAN_POINT('',(0.0,0.0,$h));
#6=AXIS2_PLACEMENT_3D('',#5,#2,#3);
#7=DIRECTION('',(0.0,0.0,-1.0));
#10=$bottom;
#11=$top;
#12=CARTESIAN_POINT('',($s,0.0,0.0));
#13=VERTEX_POINT('',#12);
#14=CARTESIAN_POINT('',($s,0.0,$h));
#15=VERTEX_POINT('',#14);
#16=EDGE_CURVE('',#13,#13,#10,.T.);
#17=EDGE_CURVE('',#15,#15,#11,.T.);
#18=VECTOR('',#2,1.0);
#19=LINE('',#12,#18);
#20=EDGE_CURVE('',#13,#15,#19,.T.);
#21=VECTOR('',$vector,1.0);
#22=SURFACE_OF_LINEAR_EXTRUSION('',#10,#21);
#23=ORIENTED_EDGE('',*,*,#16,.T.);
#24=ORIENTED_EDGE('',*,*,#20,.T.);
#25=ORIENTED_EDGE('',*,*,#17,.F.);
#26=ORIENTED_EDGE('',*,*,#20,.F.);
#27=EDGE_LOOP('',(#23,#24,#25,#26));
#28=FACE_OUTER_BOUND('',#27,.T.);
#29=ADVANCED_FACE('side',(#28),#22,$sense);
#30=PLANE('',#6);
#31=ORIENTED_EDGE('',*,*,#17,.T.);
#32=EDGE_LOOP('',(#31));
#33=FACE_OUTER_BOUND('',#32,.T.);
#34=ADVANCED_FACE('top',(#33),#30,.T.);
#35=PLANE('',#4);
#36=ORIENTED_EDGE('',*,*,#16,.F.);
#37=EDGE_LOOP('',(#36));
#38=FACE_OUTER_BOUND('',#37,.T.);
#39=ADVANCED_FACE('bottom',(#38),#35,.F.);""",
            "#29,#34,#39",
        )
    }

    private fun circles() = "CIRCLE('',#4,${real(RADIUS)})" to "CIRCLE('',#6,${real(RADIUS)})"

    private fun ellipses() = "ELLIPSE('',#4,${real(MAJOR)},${real(MINOR)})" to "ELLIPSE('',#6,${real(MAJOR)},${real(MINOR)})"

    private fun assertSolid(text: String, volume: Double, what: String): ImportedSolid {
        val read = StepImport.read(text).single()
        assertEquals(emptyList(), read.findings, what)
        val properties = MassProperties.of(read.body)
        assertTrue(abs(properties.volume - volume) <= volume * 1e-9, "$what: ${properties.volume} mm³, $volume")
        val mesh = Tessellator(0.01).mesh(read.body).orThrow()
        assertTrue(mesh.faces.all { it.triangles.isNotEmpty() }, "$what: every face meshed")
        return read
    }

    @Test
    fun aCircleCarriedUpIsReadAsACylinder() {
        val (bottom, top) = circles()
        val read = assertSolid(prism(bottom, top, RADIUS, "#2", ".T."), PI * RADIUS * RADIUS * HEIGHT, "a circle carried up")
        assertTrue(read.body.faces.any { it.surface is Cylinder }, "the side is a cylinder")
    }

    @Test
    fun aCircleCarriedDownIsReadAsACylinderFacingOut() {
        val (bottom, top) = circles()
        assertSolid(prism(bottom, top, RADIUS, "#7", ".F."), PI * RADIUS * RADIUS * HEIGHT, "a circle carried down")
    }

    @Test
    fun anEllipseCarriedUpIsReadAsItsSpline() {
        val (bottom, top) = ellipses()
        val read = assertSolid(prism(bottom, top, MAJOR, "#2", ".T."), PI * MAJOR * MINOR * HEIGHT, "an ellipse carried up")
        assertTrue(read.body.faces.any { it.surface is BSplineSurface }, "the side is a B-spline")
    }

    @Test
    fun anEllipseCarriedDownIsReadFacingOut() {
        val (bottom, top) = ellipses()
        assertSolid(prism(bottom, top, MAJOR, "#7", ".F."), PI * MAJOR * MINOR * HEIGHT, "an ellipse carried down")
    }

    /** A ball: a circle about the z axis, centred on it, turned about it; bound by its seam from pole to pole. */
    @Test
    fun aCircleTurnedAboutItsDiameterIsReadAsABall() {
        val r = real(RADIUS)
        val read = assertSolid(
            file(
                """#8=DIRECTION('',(0.0,-1.0,0.0));
#9=AXIS2_PLACEMENT_3D('',#1,#8,#3);
#10=CIRCLE('',#9,$r);
#11=AXIS1_PLACEMENT('',#1,#2);
#12=SURFACE_OF_REVOLUTION('',#10,#11);
#13=CARTESIAN_POINT('',(0.0,0.0,-$r));
#14=VERTEX_POINT('',#13);
#15=CARTESIAN_POINT('',(0.0,0.0,$r));
#16=VERTEX_POINT('',#15);
#17=DIRECTION('',(0.0,1.0,0.0));
#18=AXIS2_PLACEMENT_3D('',#1,#17,#3);
#19=CIRCLE('',#18,$r);
#20=EDGE_CURVE('',#14,#16,#19,.T.);
#21=ORIENTED_EDGE('',*,*,#20,.T.);
#22=ORIENTED_EDGE('',*,*,#20,.F.);
#23=EDGE_LOOP('',(#21,#22));
#24=FACE_BOUND('',#23,.T.);
#25=ADVANCED_FACE('ball',(#24),#12,.T.);""",
                "#25",
            ),
            4 * PI * RADIUS * RADIUS * RADIUS / 3,
            "a circle turned about its diameter",
        )
        assertTrue(read.body.faces.all { it.surface is Sphere }, "the ball is a sphere")
    }

    /**
     * A vase: a quadratic B-spline from (RING, 0, 0) out to (RING + MAJOR, 0, HEIGHT / 2) and back in to (RING, 0,
     * HEIGHT) turned about the z axis, closed by flat ends; bound below and above by circles and along the profile, its
     * seam, once each way.
     */
    @Test
    fun aSplineTurnedAboutAnAxisIsReadAsItsSpline() {
        val (ring, bulge, h, half) = listOf(RING, RING + 2 * MAJOR, HEIGHT, HEIGHT / 2).map(::real)
        val read = assertSolid(
            file(
                """#5=CARTESIAN_POINT('',(0.0,0.0,$h));
#6=AXIS2_PLACEMENT_3D('',#5,#2,#3);
#7=CARTESIAN_POINT('',($ring,0.0,0.0));
#8=CARTESIAN_POINT('',($bulge,0.0,$half));
#9=CARTESIAN_POINT('',($ring,0.0,$h));
#10=B_SPLINE_CURVE_WITH_KNOTS('',2,(#7,#8,#9),.UNSPECIFIED.,.F.,.F.,(3,3),(0.0,1.0),.UNSPECIFIED.);
#11=AXIS1_PLACEMENT('',#1,#2);
#12=SURFACE_OF_REVOLUTION('',#10,#11);
#13=VERTEX_POINT('',#7);
#14=VERTEX_POINT('',#9);
#15=EDGE_CURVE('',#13,#14,#10,.T.);
#16=CIRCLE('',#4,$ring);
#17=EDGE_CURVE('',#13,#13,#16,.T.);
#18=CIRCLE('',#6,$ring);
#19=EDGE_CURVE('',#14,#14,#18,.T.);
#20=ORIENTED_EDGE('',*,*,#17,.T.);
#21=ORIENTED_EDGE('',*,*,#15,.T.);
#22=ORIENTED_EDGE('',*,*,#19,.F.);
#23=ORIENTED_EDGE('',*,*,#15,.F.);
#24=EDGE_LOOP('',(#20,#21,#22,#23));
#25=FACE_OUTER_BOUND('',#24,.T.);
#26=ADVANCED_FACE('side',(#25),#12,.T.);
#30=PLANE('',#6);
#31=ORIENTED_EDGE('',*,*,#19,.T.);
#32=EDGE_LOOP('',(#31));
#33=FACE_OUTER_BOUND('',#32,.T.);
#34=ADVANCED_FACE('top',(#33),#30,.T.);
#35=PLANE('',#4);
#36=ORIENTED_EDGE('',*,*,#17,.F.);
#37=EDGE_LOOP('',(#36));
#38=FACE_OUTER_BOUND('',#37,.T.);
#39=ADVANCED_FACE('bottom',(#38),#35,.F.);""",
                "#26,#34,#39",
            ),
            vaseVolume(),
            "a spline turned about an axis",
        )
        assertTrue(read.body.faces.any { it.surface is BSplineSurface }, "the side is a B-spline")
    }

    /** The vase's volume, π times x squared summed up z along its profile, by Simpson's rule over its parameter. */
    private fun vaseVolume(): Double {
        val steps = 2000
        val (x0, x1, z1) = Triple(RING, RING + 2 * MAJOR, HEIGHT / 2)
        val at = { t: Double ->
            val (a, b, c) = Triple((1 - t) * (1 - t), 2 * t * (1 - t), t * t)
            val x = a * x0 + b * x1 + c * x0
            val dz = 2 * (1 - t) * z1 + 2 * t * (HEIGHT - z1)
            PI * x * x * dz
        }
        val h = 1.0 / steps
        return (0..steps).sumOf { i ->
            at(i * h) * (
                if (i == 0 || i == steps) {
                    1.0
                } else if (i % 2 == 1) {
                    4.0
                } else {
                    2.0
                }
                )
        } * h / 3
    }

    /**
     * A ring of elliptic section: an ellipse off the axis turned a whole turn, a B-spline closed both ways round, bound
     * by its two seams alone, each used once each way. It measured no volume at all.
     */
    @Test
    fun anEllipseTurnedAboutAnAxisIsAWholeRing() {
        val (ring, a, b, outer) = listOf(RING, MAJOR, MINOR, RING + MAJOR).map(::real)
        val read = assertSolid(
            file(
                """#5=CARTESIAN_POINT('',($ring,0.0,0.0));
#8=DIRECTION('',(0.0,-1.0,0.0));
#9=AXIS2_PLACEMENT_3D('',#5,#8,#3);
#10=ELLIPSE('',#9,$a,$b);
#11=AXIS1_PLACEMENT('',#1,#2);
#12=SURFACE_OF_REVOLUTION('',#10,#11);
#13=CARTESIAN_POINT('',($outer,0.0,0.0));
#14=VERTEX_POINT('',#13);
#15=EDGE_CURVE('',#14,#14,#10,.T.);
#16=CIRCLE('',#4,$outer);
#17=EDGE_CURVE('',#14,#14,#16,.T.);
#18=ORIENTED_EDGE('',*,*,#17,.T.);
#19=ORIENTED_EDGE('',*,*,#15,.T.);
#20=ORIENTED_EDGE('',*,*,#17,.F.);
#21=ORIENTED_EDGE('',*,*,#15,.F.);
#22=EDGE_LOOP('',(#18,#19,#20,#21));
#23=FACE_BOUND('',#22,.T.);
#25=ADVANCED_FACE('ring',(#23),#12,.T.);""",
                "#25",
            ),
            2 * PI * RING * PI * MAJOR * MINOR,
            "an ellipse turned about an axis",
        )
        assertTrue(read.body.faces.all { it.surface is BSplineSurface }, "the ring is a B-spline")
    }
}
