package dittocad.model.exchange

import dittocad.code.Frontend
import dittocad.exchange.archive.ArchiveException
import dittocad.exchange.step.StepException
import dittocad.model.document.DocumentFormat
import dittocad.model.document.PartId
import dittocad.model.evaluation.Evaluator
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64

/** Exchange work, STEP and meshes, asked of whatever does it away from the window: a browser's worker. Each request carries the [id] its answer will. */
@Serializable
sealed interface ExchangeRequest {
    val id: Int

    /** [document], as DocumentFormat writes it, as a STEP file titled [title], stamped [timestamp], embedded when [embed]. */
    @Serializable
    @SerialName("write")
    data class Write(override val id: Int, val document: String, val title: String, val timestamp: String, val embed: Boolean) :
        ExchangeRequest

    /** The STEP file [text], read as [file]. */
    @Serializable
    @SerialName("read")
    data class Read(override val id: Int, val text: String, val file: String, val asDocument: Boolean = true) : ExchangeRequest

    /** The F3D archive whose bytes are [archive] in base64, read as [file]. */
    @Serializable
    @SerialName("readF3d")
    data class ReadF3d(override val id: Int, val archive: String, val file: String) : ExchangeRequest

    /**
     * [document]'s volumes meshed for printing in [form] as [settings] say, those of [parts] or of every part where null,
     * titled [title], stamped [timestamp]: answered as [ExchangeAnswer.files].
     */
    @Serializable
    @SerialName("mesh")
    data class Mesh(
        override val id: Int,
        val document: String,
        val title: String,
        val timestamp: String,
        val form: MeshForm,
        val settings: MeshSettings = MeshSettings(),
        val parts: Set<PartId>? = null,
    ) : ExchangeRequest
}

/** Why exchange work failed: the STEP itself, a dittoCAD document in it that cannot be read, or an archive that cannot be. */
enum class ExchangeFailure { STEP, DOCUMENT, ARCHIVE }

/** A mesh file written for an answer: its [name] without the extension, and its bytes in [base64]. */
@Serializable
data class ExchangeFile(val name: String, val base64: String)

/**
 * The answer to request [id]: a written STEP file's [text], or mesh [files]; or a read file's [document] (as DocumentFormat writes it), what
 * the user should know of how it was read, [notice], and whether it was the embedded document; or why it [failed].
 */
@Serializable
data class ExchangeAnswer(
    val id: Int,
    val text: String? = null,
    val files: List<ExchangeFile> = emptyList(),
    val document: String? = null,
    val notice: String? = null,
    val losses: List<String> = emptyList(),
    val embedded: Boolean = false,
    val failed: ExchangeFailure? = null,
    val reason: String? = null,
)

/**
 * STEP work as text in and text out, so it crosses to a browser's worker and back as strings: what the worker runs on
 * each message, with [scripts] to evaluate the documents' code features.
 */
object ExchangeWork {
    private val json = Json { encodeDefaults = false }

    fun request(request: ExchangeRequest): String = json.encodeToString(ExchangeRequest.serializer(), request)

    fun answer(text: String): ExchangeAnswer = json.decodeFromString(ExchangeAnswer.serializer(), text)

    /** The answer to the request [text], as text. */
    fun handle(text: String, scripts: Frontend?): String {
        val request = json.decodeFromString(ExchangeRequest.serializer(), text)
        val answer = try {
            when (request) {
                is ExchangeRequest.Write -> StepDocuments.written(
                    DocumentFormat.decode(request.document),
                    request.title,
                    Evaluator(scripts = scripts),
                    request.timestamp,
                    request.embed,
                ).let { ExchangeAnswer(request.id, text = it.text, losses = it.losses) }
                is ExchangeRequest.Mesh -> ExchangeAnswer(
                    request.id,
                    files = MeshDocuments.write(
                        DocumentFormat.decode(request.document),
                        request.title,
                        Evaluator(scripts = scripts),
                        request.form,
                        request.timestamp,
                        request.settings,
                        request.parts,
                    ).map { ExchangeFile(it.name, Base64.encode(it.bytes)) },
                )
                is ExchangeRequest.ReadF3d -> F3dDocuments.read(Base64.decode(request.archive), request.file).let { opened ->
                    ExchangeAnswer(request.id, document = DocumentFormat.encode(opened.document), notice = opened.notice)
                }
                is ExchangeRequest.Read -> StepDocuments.read(request.text, request.file, request.asDocument).let { opened ->
                    ExchangeAnswer(
                        request.id,
                        document = DocumentFormat.encode(opened.document),
                        notice = opened.notice,
                        embedded = opened.embedded,
                    )
                }
            }
        } catch (failure: StepException) {
            ExchangeAnswer(request.id, failed = ExchangeFailure.STEP, reason = failure.message)
        } catch (failure: ArchiveException) {
            ExchangeAnswer(request.id, failed = ExchangeFailure.ARCHIVE, reason = failure.message)
        } catch (failure: IllegalArgumentException) {
            ExchangeAnswer(request.id, failed = ExchangeFailure.DOCUMENT, reason = failure.message)
        }
        return json.encodeToString(ExchangeAnswer.serializer(), answer)
    }
}
