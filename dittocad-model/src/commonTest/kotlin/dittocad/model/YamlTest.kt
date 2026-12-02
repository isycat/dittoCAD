package dittocad.model

import dittocad.model.document.Yaml
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** dittoCAD's files are YAML, written the same way every time, and every value reads back as what it was. */
class YamlTest {
    private fun roundTrip(tree: JsonElement) {
        val text = Yaml.write(tree)
        assertEquals(spelledOnce(tree), spelledOnce(Yaml.read(text)), text)
    }

    /** [tree] with every decimal spelled the one written way, since platforms spell a double differently in memory. */
    @OptIn(ExperimentalSerializationApi::class)
    private fun spelledOnce(tree: JsonElement): JsonElement = when (tree) {
        is JsonObject -> JsonObject(tree.mapValues { spelledOnce(it.value) })
        is JsonArray -> JsonArray(tree.map(::spelledOnce))
        is JsonPrimitive -> if (tree.isString || tree is JsonNull) tree else JsonUnquotedLiteral(Yaml.number(tree.content))
    }

    @Test
    fun aDocumentLikeTreeIsBlockYaml() {
        val tree = JsonObject(
            mapOf(
                "format" to JsonPrimitive("dittocad"),
                "version" to JsonPrimitive(147),
                "parts" to JsonArray(
                    listOf(
                        JsonObject(
                            mapOf(
                                "id" to JsonPrimitive("P1"),
                                "name" to JsonPrimitive("Part 1"),
                                "size" to JsonPrimitive("12.5 mm"),
                                "points" to JsonArray(listOf(JsonPrimitive(1.5), JsonPrimitive(-2), JsonPrimitive(1.0E-7))),
                                "empty" to JsonObject(emptyMap()),
                                "none" to JsonArray(emptyList()),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val text = Yaml.write(tree)
        assertEquals(
            """
            format: dittocad
            version: 147
            parts:
              - id: P1
                name: Part 1
                size: 12.5 mm
                points: [1.5, -2, 1.0E-7]
                empty: {}
                none: []

            """.trimIndent(),
            text,
        )
        roundTrip(tree)
    }

    @Test
    fun aNumberIsWrittenTheSameOnEveryPlatform() {
        // Each pair is how the JVM and the browser spell one double; both must give the one written form.
        mapOf(
            "1.0E-7" to "1.0E-7", "1e-7" to "1.0E-7", "1.234E-5" to "1.234E-5", "1.234e-05" to "1.234E-5",
            "0.001" to "0.001", "1.0E-3" to "0.001", "1e-3" to "0.001", "0.0001" to "1.0E-4",
            "1.5" to "1.5", "-2.5" to "-2.5", "1.0" to "1.0", "1" to "1", "-2" to "-2", "0.0" to "0.0", "-0.0" to "-0.0",
            "1234567.0" to "1234567.0", "1.234567E6" to "1234567.0", "1.0E7" to "1.0E7", "1e7" to "1.0E7",
            "1.2345678E7" to "1.2345678E7", "12345678.0" to "1.2345678E7", "1.7976931348623157E308" to "1.7976931348623157E308",
            "1.7976931348623157e+308" to "1.7976931348623157E308", "4.9E-324" to "4.9E-324", "5e-324" to "5.0E-324",
            "123.456" to "123.456", "0.30000000000000004" to "0.30000000000000004",
        ).forEach { (spelled, written) -> assertEquals(written, Yaml.number(spelled), spelled) }
        listOf(0.1 + 0.2, 1.0E-7, -2.5E-9, 12345678.9, 1.0 / 3, Double.MAX_VALUE, Double.MIN_VALUE, 100.0, 0.5).forEach { d ->
            val written = Yaml.number(JsonPrimitive(d).content)
            assertEquals(d, written.toDouble(), written)
            val tree = JsonObject(mapOf("v" to JsonPrimitive(d)))
            assertEquals(d, Yaml.read(Yaml.write(tree)).jsonObject.getValue("v").jsonPrimitive.double)
        }
    }

    @Test
    fun textThatLooksLikeANumberATruthOrNothingStaysText() {
        listOf("1", "-2.5", "1e3", "true", "no", "Off", "null", "~", "", " lead", "trail ", "a: b", "# note", "- x", "[a]", "{b}", "x, y")
            .forEach { roundTrip(JsonObject(mapOf("v" to JsonPrimitive(it), it to JsonPrimitive(true), "n" to JsonNull))) }
    }

    @Test
    fun codeOfSeveralLinesIsALiteralBlockAndReadsBackExactly() {
        val code = "fun main() {\n    val x = \"q\" // c\n\tprintln(x)\n}\n"
        val text = Yaml.write(JsonObject(mapOf("code" to JsonPrimitive(code))))
        assertTrue(text.startsWith("code: |\n  fun main() {\n"), text)
        listOf(code, code.trimEnd(), "$code\n\n", "\n\nafter blank lines", " indented first\nline", "a\r\nb", "x\n  \ny")
            .forEach { roundTrip(JsonArray(listOf(JsonPrimitive(it), JsonObject(mapOf("k" to JsonPrimitive(it)))))) }
    }

    @Test
    fun anyTextAtAllReadsBackAsItWas() {
        val random = Random(515)
        val alphabet = "aZ09 _-.:#'\"\\/\n\t\r{}[],&*!|>%@`?øé\u0000\u0007\u007f\u0085 "
        repeat(500) {
            val text = CharArray(random.nextInt(0, 12)) { alphabet[random.nextInt(alphabet.length)] }.concatToString()
            roundTrip(
                JsonObject(
                    mapOf(
                        text.ifEmpty {
                            "k"
                        } to JsonArray(listOf(JsonPrimitive(text), JsonObject(mapOf("t" to JsonPrimitive(text))))),
                    ),
                ),
            )
        }
    }

    @Test
    fun aJsonFileIsYamlAndReadsAsItWas() {
        val json = """{"format": "dittocad", "version": 140, "parts": [{"id": "P1", "size": "12", "n": 3.25, "ok": false, "x": null}]}"""
        val read = Yaml.read(json) as JsonObject
        assertEquals(JsonPrimitive("12"), ((read["parts"] as JsonArray)[0] as JsonObject)["size"])
        assertEquals(json.filterNot { it == ' ' }, read.toString())
    }
}
