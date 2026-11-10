package dittocad.model.exchange

import dittocad.code.Frontend
import dittocad.exchange.step.StepException
import dittocad.model.document.DocumentFormat
import dittocad.model.evaluation.Evaluator
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** STEP work asked of whatever does it away from the window: a browser's worker. Each request carries the [id] its answer will. */
@Serializable
sealed interface StepRequest {
    val id: Int

    /** [document], as DocumentFormat writes it, as a STEP file titled [title], stamped [timestamp], embedded when [embed]. */
    @Serializable
    @SerialName("write")
    data class Write(override val id: Int, val document: String, val title: String, val timestamp: String, val embed: Boolean) :
        StepRequest

    /** The STEP file [text], read as [file]. */
    @Serializable
    @SerialName("read")
    data class Read(override val id: Int, val text: String, val file: String) : StepRequest
}

/** Why STEP work failed: the STEP itself, or a dittoCAD document in it that cannot be read. */
enum class StepFailure { STEP, DOCUMENT }

/**
 * The answer to request [id]: a written file's [text]; or a read file's [document] (as DocumentFormat writes it), what
 * the user should know of how it was read, [notice], and whether it was the embedded document; or why it [failed].
 */
@Serializable
data class StepAnswer(
    val id: Int,
    val text: String? = null,
    val document: String? = null,
    val notice: String? = null,
    val embedded: Boolean = false,
    val failed: StepFailure? = null,
    val reason: String? = null,
)

/**
 * STEP work as text in and text out, so it crosses to a browser's worker and back as strings: what the worker runs on
 * each message, with [scripts] to evaluate the documents' code features.
 */
object StepWork {
    private val json = Json { encodeDefaults = false }

    fun request(request: StepRequest): String = json.encodeToString(StepRequest.serializer(), request)

    fun answer(text: String): StepAnswer = json.decodeFromString(StepAnswer.serializer(), text)

    /** The answer to the request [text], as text. */
    fun handle(text: String, scripts: Frontend?): String {
        val request = json.decodeFromString(StepRequest.serializer(), text)
        val answer = try {
            when (request) {
                is StepRequest.Write -> StepAnswer(
                    request.id,
                    text = StepDocuments.write(
                        DocumentFormat.decode(request.document),
                        request.title,
                        Evaluator(scripts = scripts),
                        request.timestamp,
                        request.embed,
                    ),
                )
                is StepRequest.Read -> StepDocuments.read(request.text, request.file).let { opened ->
                    StepAnswer(
                        request.id,
                        document = DocumentFormat.encode(opened.document),
                        notice = opened.notice,
                        embedded = opened.embedded,
                    )
                }
            }
        } catch (failure: StepException) {
            StepAnswer(request.id, failed = StepFailure.STEP, reason = failure.message)
        } catch (failure: IllegalArgumentException) {
            StepAnswer(request.id, failed = StepFailure.DOCUMENT, reason = failure.message)
        }
        return json.encodeToString(StepAnswer.serializer(), answer)
    }
}
