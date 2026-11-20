package dittocad.exchange.step

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val R = 20.0

/**
 * A dome: a hemisphere on a flat base, its curved face bounded by its rim alone, which runs once round the sphere and
 * leaves the pole inside the face . The face was taken to lie on the far
 * side of its rim from the pole: the ball's face was called inside out, and the NURBS dome's said to bound no area.
 * Each is read here on a sphere and on a NURBS patch closing to its pole, standing up and hanging down, so the face
 * runs both ways round and faces both ways.
 */
class DomeTest {
    @Test
    fun aDomeOnASphereHoldsItsPole() {
        assertHemisphere(sphereDome(up = true), "a dome on a sphere")
        assertHemisphere(sphereDome(up = false), "a bowl on a sphere")
    }

    @Test
    fun aNurbsDomeHoldsItsPole() {
        assertHemisphere(nurbsDome(up = true), "a NURBS dome")
        assertHemisphere(nurbsDome(up = false), "a NURBS bowl")
    }

    /**
     * A pocket cut in a dome, from above and from the side, on a sphere and on a NURBS patch, standing up and hanging
     * down. On the patch, which closes to its pole, the dome's rim was left "an unpaired ring": the band above it ends
     * at no ring, at the point the patch closes to (149 of 220 pockets tried over such a dome were refused). Each pocket
     * takes what its mirror image takes.
     */
    @Test
    fun aPocketInADomeIsCut() {
        val pockets = listOf(
            Vec3(-20.0, -12.4, 8.0) to Vec3(6.0, 4.8, 16.0),
            Vec3(8.0, -12.4, 8.0) to Vec3(6.0, 4.8, 16.0),
            Vec3(8.0, 4.0, 6.76) to Vec3(16.0, 6.0, 4.2),
        )
        listOf(true to ::sphereDome, false to ::sphereDome, true to ::nurbsDome, false to ::nurbsDome).forEach { (up, written) ->
            assertCutLikeItsMirror(StepImport.read(written(up)).single().body, up, pockets)
        }
    }

    /**
     * A pocket whose side passes straight through a sphere dome's pole. The dome held its pole, the one point of it with
     * no parameters, and the curve such a cut left on it passed through that point: "a cut beside it was not found".
     * The dome is read now as the kernel's own turned balls are held, a cap round its pole framed with its poles off
     * it, and the rest.
     */
    @Test
    fun aPocketThroughADomesPoleIsCut() {
        val pockets = listOf(Vec3(-4.0, 0.0, 16.0) to Vec3(6.0, 4.8, 8.0), Vec3(0.0, -2.0, 4.0) to Vec3(6.0, 4.8, 20.0))
        listOf(true, false).forEach { up ->
            val dome = StepImport.read(sphereDome(up)).single().body
            assertEquals(2, dome.faces.size, "the base and the dome, one face holding its pole")
            assertCutLikeItsMirror(dome, up, pockets)
        }
    }

    /**
     * A pocket whose side passes through the point a NURBS dome closes to takes what it takes of the same dome on a
     * sphere. The hole it leaves in the dome's face comes to that point and leaves it half a turn on, which read as a
     * turn round the patch undoing the rim's: the face was summed from its rim, with nothing for the side at the point,
     * and the solid measured half the dome less (8,655 mm³ taken for 278), or no number at all where the hole's edge
     * ran out along the patch's seam.
     */
    @Test
    fun aPocketThroughANurbsDomesPoleTakesWhatItTakesOfASphere() {
        val standing = listOf(Vec3(0.0, -2.0, 10.0), Vec3(0.0, 0.0, 10.0), Vec3(-3.0, 0.0, 10.0)).map { true to it }
        assertCutLikeASphere(standing + (false to Vec3(0.0, -2.0, -30.0)))
    }

    /**
     * A pocket whose side passes a tenth of a millimetre or so from that point. The dome's patch is four pieces round,
     * each traced on past its creases along its own slope, and every crease ends at the point: there a piece's curve,
     * out past the piece, came by the next crease's crossing and was asked for its own point there, which is none (the
     * curve "was lost: Newton's method did not settle", 0.1 mm past a border). A crease's point is a curve's own only
     * on the curve's pieces.
     */
    @Test
    fun aPocketBesideANurbsDomesPoleTakesWhatItTakesOfASphere() {
        assertCutLikeASphere(
            listOf(0.2, 0.15, 0.1, 0.07).flatMap { by ->
                listOf(true to Vec3(by, -2.0, 10.0), true to Vec3(-3.0 + by * 0.3, by, 10.0), false to Vec3(by, -by, -30.0))
            },
        )
    }

    /**
     * A pocket with a side or a corner at that point, on every side of it, in a dome standing up and one hanging down.
     * The hole it leaves comes to the point and leaves it by another way: over its parameters the loop runs along the
     * side the patch closes at, between the two, the way that keeps the face on its left, as through a cone's apex,
     * and may so wind once round the patch and bound a band with the rim. It was drawn straight across instead, a half
     * turn rounded either way, and where it did wind, along that side alone, it was taken to lie at the rim's height:
     * "a split face has an unpaired ring" (5 of 18 such pockets).
     */
    @Test
    fun aPocketWithACornerAtANurbsDomesPoleTakesWhatItTakesOfASphere() {
        val across = listOf(-6.0, -3.0, 0.0).flatMap { x -> listOf(-4.8, -1.0, 0.0).map { y -> Vec3(x, y, 0.0) } }
        val corners = across.filter { it.x * it.y == 0.0 } + Vec3(-6.0, -4.8, 0.0)
        assertCutLikeASphere(listOf(true to 10.0, false to -30.0).flatMap { (up, z) -> corners.map { up to Vec3(it.x, it.y, z) } })
    }

    /** Each pocket, at a corner of a dome standing up or not, leaves of the NURBS dome what it leaves of the same on a sphere. */
    private fun assertCutLikeASphere(pockets: List<Pair<Boolean, Vec3>>) {
        val size = Vec3(6.0, 4.8, 20.0)
        pockets.forEach { (up, at) ->
            val (onSphere, onPatch) = listOf(sphereDome(up), nurbsDome(up)).map { written ->
                val dome = StepImport.read(written).single().body
                val left = Booleans.subtract(dome, Solids.box(size, "pocket", Frame.WORLD.copy(origin = at)).orThrow()).orThrow()
                left.properties
            }
            val apart = abs(onSphere.volume - onPatch.volume)
            assertTrue(apart <= 1e-6, "left of the dome cut at $at: ${onPatch.volume}, ${onSphere.volume}")
            assertTrue(abs(onSphere.area - onPatch.area) <= 1e-6, "its area: ${onPatch.area}, ${onSphere.area}")
        }
    }

    /** Each of [pockets], given for a dome standing [up], takes of [dome] what its mirror image through y takes. */
    private fun assertCutLikeItsMirror(dome: Body, up: Boolean, pockets: List<Pair<Vec3, Vec3>>) {
        val whole = dome.properties.volume
        pockets.forEach { (above, size) ->
            val corner = if (up) above else Vec3(above.x, above.y, -above.z - size.z)
            val (taken, mirror) = listOf(corner, Vec3(corner.x, -corner.y - size.y, corner.z)).map { at ->
                val left = Booleans.subtract(dome, Solids.box(size, "pocket", Frame.WORLD.copy(origin = at)).orThrow()).orThrow()
                whole - left.properties.volume
            }
            assertTrue(taken > 1.0 && taken < whole, "a pocket of $size at $corner takes $taken mm³ of $whole")
            assertTrue(abs(taken - mirror) <= 1e-6, "a pocket at $corner takes $taken mm³, its mirror image $mirror")
        }
    }

    private fun assertHemisphere(text: String, what: String) {
        val read = StepImport.read(text).single()
        assertEquals(emptyList(), read.findings.map { it.said.texts }, what)
        val properties = read.body.properties
        assertTrue(abs(properties.volume - 2.0 / 3.0 * PI * R * R * R) <= 1e-6, "$what: volume ${properties.volume}")
        assertTrue(abs(properties.area - 3.0 * PI * R * R) <= 1e-6, "$what: area ${properties.area}")
    }

    /** A rim on z = 0, the base facing away from the dome, the dome's face bounded by the rim run [domeEdge]. */
    private fun dome(surface: String, net: String, domeSense: Boolean, domeEdge: Boolean, up: Boolean): String {
        val (base, rim) = (if (up) ".F." else ".T.") to (if (domeEdge) ".T." else ".F.")
        return file(
            """#10=CIRCLE('',#4,$R);
#11=CARTESIAN_POINT('',($R,0.0,0.0));
#12=VERTEX_POINT('',#11);
#13=EDGE_CURVE('',#12,#12,#10,.T.);
#14=PLANE('',#4);
#15=ORIENTED_EDGE('',*,*,#13,$base);
#16=EDGE_LOOP('',(#15));
#17=FACE_OUTER_BOUND('',#16,.T.);
#18=ADVANCED_FACE('base',(#17),#14,$base);
$net
#20=$surface;
#21=ORIENTED_EDGE('',*,*,#13,$rim);
#22=EDGE_LOOP('',(#21));
#23=FACE_OUTER_BOUND('',#22,.T.);
#24=ADVANCED_FACE('dome',(#23),#20,${if (domeSense) ".T." else ".F."});""",
        )
    }

    private fun sphereDome(up: Boolean): String = dome("SPHERICAL_SURFACE('',#4,$R)", "", domeSense = true, domeEdge = up, up = up)

    /**
     * The rational quadratic patch a writer gives a hemisphere: round the axis in u, up from the rim to the pole in v,
     * its last row all the pole. Hanging down its natural normal points in, so the face faces against it.
     */
    private fun nurbsDome(up: Boolean): String {
        val z = if (up) R else -R
        val w = sqrt(0.5)
        val around =
            listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0, -1.0 to -1.0, 0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0)
        val points = around.flatMap { (x, y) -> listOf("${x * R},${y * R},0.0", "${x * R},${y * R},$z", "0.0,0.0,$z") }
        val net = points.mapIndexed { i, p -> "#${100 + i}=CARTESIAN_POINT('',($p));" }.joinToString("\n")
        val rows = around.indices.joinToString(",") { i -> "(" + (0..2).joinToString(",") { j -> "#${100 + 3 * i + j}" } + ")" }
        val weights = around.indices.joinToString(",") { i ->
            val wu = if (i % 2 == 0) 1.0 else w
            "($wu,${wu * w},$wu)"
        }
        val surface = "(BOUNDED_SURFACE() B_SPLINE_SURFACE(2,2,($rows),.UNSPECIFIED.,.T.,.F.,.F.) " +
            "B_SPLINE_SURFACE_WITH_KNOTS((3,2,2,2,3),(3,3),(0.0,0.25,0.5,0.75,1.0),(0.0,1.0),.UNSPECIFIED.) " +
            "GEOMETRIC_REPRESENTATION_ITEM() RATIONAL_B_SPLINE_SURFACE(($weights)) REPRESENTATION_ITEM('') SURFACE())"
        return dome(surface, net, domeSense = up, domeEdge = up, up = up)
    }

    private fun file(entities: String): String = """ISO-10303-21;
HEADER;
FILE_DESCRIPTION(('dome'),'2;1');
FILE_NAME('dome','2026-11-16T00:00:00',(''),(''),'','','');
FILE_SCHEMA(('AP214'));
ENDSEC;
DATA;
#1=CARTESIAN_POINT('',(0.0,0.0,0.0));
#2=DIRECTION('',(0.0,0.0,1.0));
#3=DIRECTION('',(1.0,0.0,0.0));
#4=AXIS2_PLACEMENT_3D('',#1,#2,#3);
$entities
#43=CLOSED_SHELL('',(#18,#24));
#44=MANIFOLD_SOLID_BREP('dome',#43);
#53=(LENGTH_UNIT() NAMED_UNIT(*) SI_UNIT(.MILLI.,.METRE.));
#54=(NAMED_UNIT(*) PLANE_ANGLE_UNIT() SI_UNIT(${'$'},.RADIAN.));
#55=(NAMED_UNIT(*) SI_UNIT(${'$'},.STERADIAN.) SOLID_ANGLE_UNIT());
#56=UNCERTAINTY_MEASURE_WITH_UNIT(LENGTH_MEASURE(1.0E-7),#53,'distance_accuracy_value','confusion accuracy');
#57=(GEOMETRIC_REPRESENTATION_CONTEXT(3) GLOBAL_UNCERTAINTY_ASSIGNED_CONTEXT((#56)) GLOBAL_UNIT_ASSIGNED_CONTEXT((#53,#54,#55)) REPRESENTATION_CONTEXT('Context #1','3D Context with UNIT and UNCERTAINTY'));
#58=ADVANCED_BREP_SHAPE_REPRESENTATION('dome',(#44,#4),#57);
#59=APPLICATION_CONTEXT('managed model based 3d engineering');
#61=PRODUCT_CONTEXT('',#59,'mechanical');
#62=PRODUCT_DEFINITION_CONTEXT('part definition',#59,'design');
#63=PRODUCT('dome','dome','',(#61));
#65=PRODUCT_DEFINITION_FORMATION('','',#63);
#66=PRODUCT_DEFINITION('design','',#65,#62);
#67=PRODUCT_DEFINITION_SHAPE('','',#66);
#68=SHAPE_DEFINITION_REPRESENTATION(#67,#58);
ENDSEC;
END-ISO-10303-21;
"""
}
