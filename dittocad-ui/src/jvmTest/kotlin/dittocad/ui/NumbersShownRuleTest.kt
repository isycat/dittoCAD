package dittocad.ui

import java.io.File
import java.lang.classfile.ClassFile
import java.lang.classfile.ClassModel
import java.lang.classfile.CodeModel
import java.lang.classfile.instruction.InvokeDynamicInstruction
import java.lang.classfile.instruction.InvokeInstruction
import java.lang.classfile.instruction.LineNumber
import java.lang.constant.ClassDesc
import java.util.zip.ZipFile
import kotlin.jvm.optionals.getOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * No code turns a double into text by itself: `"$length mm"` writes 0.30000000000000004 and 1.0E-7. A number a user
 * reads is written by the one formatter ([dittocad.numbers.Notation]), and one kept in the document by
 * [dittocad.model.evaluation.lengthWritten] or [Units.written]. Read from the compiled classes, where the kind of every
 * value put into a text is known, so a new place fails here the day it is written.
 */
class NumbersShownRuleTest {
    @Test
    fun everyNumberIsWrittenByTheFormatter() {
        val classes = System.getProperty("java.class.path").split(File.pathSeparator).map(::File)
            .filter { it.exists() && MODULE.containsMatchIn(it.invariantSeparatorsPath) && "test" !in it.name.lowercase() }
            .flatMap(::classesIn)
        val places = classes.flatMap(::textOfDoubles)
        // Read with no classes the rule would pass whatever the code did.
        assertTrue(MACHINE_WRITTEN.all { it in places.map(Place::method) }, "a listed place writes no double now: take it off the list")
        assertEquals(emptyList(), places.filter { it.method !in MACHINE_WRITTEN }, "doubles made text past the formatter")
    }

    private data class Place(val method: String, val line: Int)

    private fun classesIn(at: File): List<ClassModel> = if (at.isDirectory) {
        at.walkTopDown().filter { it.extension == CLASS }.map { ClassFile.of().parse(it.readBytes()) }.toList()
    } else {
        ZipFile(at).use { jar ->
            jar.entries().asSequence().filter { it.name.startsWith("dittocad/") && it.name.endsWith(".$CLASS") }
                .map { ClassFile.of().parse(jar.getInputStream(it).readBytes()) }.toList()
        }
    }

    private fun textOfDoubles(read: ClassModel): List<Place> = read.methods().filter { it.methodName().stringValue() != "toString" }
        .flatMap { method ->
            val name = "${read.thisClass().asInternalName().substringAfterLast('/')}.${method.methodName().stringValue()}"
            method.code().getOrNull()?.let(::linesOf).orEmpty().map { Place(name, it) }
        }

    private fun linesOf(code: CodeModel): List<Int> = code.elementList().fold(0 to emptyList<Int>()) { (line, found), element ->
        when {
            element is LineNumber -> element.line() to found
            element is InvokeDynamicInstruction && element.writesDouble() -> line to found + line
            element is InvokeInstruction && element.writesDouble() -> line to found + line
            else -> line to found
        }
    }.second

    private fun InvokeDynamicInstruction.writesDouble() =
        name().stringValue().startsWith("makeConcat") && typeSymbol().parameterList().any { it.descriptorString() in FLOATING }

    private fun InvokeInstruction.writesDouble() = when (name().stringValue()) {
        "append", "valueOf" -> owner().asInternalName() in TEXTS && typeSymbol().parameterList().map(ClassDesc::descriptorString).let {
            it == listOf("D") || it == listOf("F")
        }
        "toString" -> owner().asInternalName() in setOf("java/lang/Double", "java/lang/Float")
        else -> false
    }

    private companion object {
        const val CLASS = "class"
        val MODULE = Regex("""/dittocad-[a-z-]+/build/""")
        val FLOATING = setOf("D", "F", "Ljava/lang/Double;", "Ljava/lang/Float;")
        val TEXTS = setOf("java/lang/String", "java/lang/StringBuilder", "java/lang/StringBuffer")

        /** What a program reads back, never a person: written to the last bit, so the value read is the value written. */
        val MACHINE_WRITTEN = setOf(
            // Exported geometry.
            "StepWriter\$Companion.real",
            "ObjExport.write",
            "ThreeMfExport.model",
            // An expression read straight back.
            "PartEvaluator\$Companion.exactly",
            // Saved settings, and the names tests find controls by.
            "MotionSettings.change",
            "Viewing.setBlackLevel\$dittoCAD_dittocad_ui",
            "ThreeDMouseSettingsKt.ThreeDMouseSettings\$lambda\$2\$0\$0",
            "ThreeDMouseSettingsKt.ThreeDMouseSettings\$lambda\$3\$0\$0",
        )
    }
}
