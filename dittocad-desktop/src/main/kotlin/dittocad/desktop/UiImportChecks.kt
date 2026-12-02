// It checks solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.ui.FileRequest
import dittocad.viewport.InPart
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.abs

internal const val SPLIT_CIRCLE = "split-circle"

/** The radius and height of the screw head [splitCircle] opens, as the RC buggy file's M3 button heads. */
private const val RADIUS = 2.85
private const val HEIGHT = 1.0

/** How near the top's plane must lie to the head's height to be its top. */
private const val ON_TOP = 1e-6

/** How long the file may take to open and show its faces. */
private const val SPLIT_OPEN_SECONDS = 120L

/** How long to wait between frames while the run's model is drawn again. */
private const val REDRAW_MILLIS = 16L

/**
 * `split-circle`: a file whose screw head's top rim is written as two half circles, each on a circle of its own, as
 * the RC buggy file writes its M3 heads, opened through the app's own open command: the rim the window draws is one
 * closed circle, not two arcs (report 500). The file is closed again, and the model the run opened is in front.
 */
internal fun UiRun.splitCircle(): String {
    val file = File.createTempFile("split-circle", ".step", checkFolder("split-circle").toFile()).apply {
        writeText(SPLIT_CIRCLE_FILE)
        deleteOnExit()
    }
    // The model the run opened is put back in front once the head is looked at: the frame after the edits is its.
    val before = workspace.shown
    step("opening a file whose rim is written in two halves", SPLIT_OPEN_SECONDS) {
        val parts = checkNotNull(workspace.files) { "The desktop opens files" }
        runBlocking { parts.perform(FileRequest.OpenAt(file.absolutePath)) }
        parts.failure?.let { fail("$name: the split rim's file did not open: $it") }
    }
    val tops = {
        workspace.front?.view?.drawing?.scene?.faces.orEmpty().filter { key ->
            (key.face.surface as? Plane)?.let { abs(it.frame.origin.z - HEIGHT) <= ON_TOP && abs(it.frame.z.z) == 1.0 } == true
        }
    }
    if (!settles("the head's top drawn", SPLIT_OPEN_SECONDS) { tops().isNotEmpty() }) fail("$name: the head's top is not drawn")
    val rim = step("the top's rim") { tops().single().face.edges }
    step("closing the head's file") {
        workspace.shown.takeIf { it != before }?.let(workspace::close)
        workspace.show(before)
    }
    // The run's model is drawn again before the edit is done: the frame after the edits is its. Each frame is a step of
    // its own, never made within another step, which would wait on the one worker that runs it.
    val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(SPLIT_OPEN_SECONDS)
    while (!drawn(pictured("the run's model drawn in front again"))) {
        if (System.nanoTime() > until) fail("$name: the run's model is not drawn again once the head's file is closed")
        Thread.sleep(REDRAW_MILLIS)
    }
    val circle = rim.singleOrNull()?.takeIf { it.isClosed }?.curve as? Circle
    if (circle == null || abs(circle.radius - RADIUS) > ON_TOP) {
        fail("$name: the top's rim reads as ${rim.size} edges (${rim.map { it.curve::class.simpleName }}), not one closed circle")
    }
    return "a rim written as two half circles reads as one closed circle of radius ${circle.radius}"
}

private val SPLIT_CIRCLE_FILE = """ISO-10303-21;
HEADER;
FILE_DESCRIPTION(('split circle'),'2;1');
FILE_NAME('split circle','2026-11-16T00:00:00',(''),(''),'','','');
FILE_SCHEMA(('AP214'));
ENDSEC;
DATA;
#1=CARTESIAN_POINT('',(0.0,0.0,0.0));
#2=DIRECTION('',(0.0,0.0,1.0));
#3=DIRECTION('',(1.0,0.0,0.0));
#4=AXIS2_PLACEMENT_3D('',#1,#2,#3);
#5=DIRECTION('',(0.0,0.0,-1.0));
#6=AXIS2_PLACEMENT_3D('',#1,#5,#3);
#7=CARTESIAN_POINT('',(0.0,0.0,$HEIGHT));
#8=AXIS2_PLACEMENT_3D('',#7,#2,#3);
#9=AXIS2_PLACEMENT_3D('',#7,#5,#3);
#10=PLANE('',#6);
#11=PLANE('',#8);
#12=CYLINDRICAL_SURFACE('',#4,$RADIUS);
#13=CIRCLE('',#4,$RADIUS);
#14=CIRCLE('',#8,$RADIUS);
#15=CIRCLE('',#9,$RADIUS);
#16=VECTOR('',#2,1.0);
#20=CARTESIAN_POINT('',($RADIUS,0.0,0.0));
#21=CARTESIAN_POINT('',($RADIUS,0.0,$HEIGHT));
#22=CARTESIAN_POINT('',(-$RADIUS,0.0,$HEIGHT));
#23=VERTEX_POINT('',#20);
#24=VERTEX_POINT('',#21);
#25=VERTEX_POINT('',#22);
#26=LINE('',#20,#16);
#30=EDGE_CURVE('',#23,#23,#13,.T.);
#31=EDGE_CURVE('',#24,#25,#14,.T.);
#32=EDGE_CURVE('',#24,#25,#15,.T.);
#33=EDGE_CURVE('',#23,#24,#26,.T.);
#34=ORIENTED_EDGE('',*,*,#30,.F.);
#35=ORIENTED_EDGE('',*,*,#31,.T.);
#36=ORIENTED_EDGE('',*,*,#32,.F.);
#37=ORIENTED_EDGE('',*,*,#30,.T.);
#38=ORIENTED_EDGE('',*,*,#33,.T.);
#39=ORIENTED_EDGE('',*,*,#32,.T.);
#40=ORIENTED_EDGE('',*,*,#31,.F.);
#41=ORIENTED_EDGE('',*,*,#33,.F.);
#42=EDGE_LOOP('',(#34));
#43=EDGE_LOOP('',(#35,#36));
#44=EDGE_LOOP('',(#37,#38,#39,#40,#41));
#45=FACE_OUTER_BOUND('',#42,.T.);
#46=FACE_OUTER_BOUND('',#43,.T.);
#47=FACE_OUTER_BOUND('',#44,.T.);
#50=ADVANCED_FACE('bottom',(#45),#10,.T.);
#51=ADVANCED_FACE('top',(#46),#11,.T.);
#52=ADVANCED_FACE('side',(#47),#12,.T.);
#53=CLOSED_SHELL('',(#50,#51,#52));
#54=MANIFOLD_SOLID_BREP('head',#53);
#60=(LENGTH_UNIT() NAMED_UNIT(*) SI_UNIT(.MILLI.,.METRE.));
#61=(NAMED_UNIT(*) PLANE_ANGLE_UNIT() SI_UNIT(${'$'},.RADIAN.));
#62=UNCERTAINTY_MEASURE_WITH_UNIT(LENGTH_MEASURE(1.0E-7),#60,'distance_accuracy_value','');
#63=(GEOMETRIC_REPRESENTATION_CONTEXT(3) GLOBAL_UNCERTAINTY_ASSIGNED_CONTEXT((#62)) GLOBAL_UNIT_ASSIGNED_CONTEXT((#60,#61)) REPRESENTATION_CONTEXT('',''));
#64=ADVANCED_BREP_SHAPE_REPRESENTATION('head',(#54,#4),#63);
ENDSEC;
END-ISO-10303-21;
"""
