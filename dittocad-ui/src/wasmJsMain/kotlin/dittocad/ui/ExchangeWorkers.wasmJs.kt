@file:OptIn(ExperimentalWasmJsInterop::class)

package dittocad.ui

import dittocad.exchange.archive.ArchiveException
import dittocad.exchange.step.StepException
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.PartId
import dittocad.model.exchange.ExchangeAnswer
import dittocad.model.exchange.ExchangeFailure
import dittocad.model.exchange.ExchangeRequest
import dittocad.model.exchange.ExchangeWork
import dittocad.model.exchange.MeshFile
import dittocad.model.exchange.MeshForm
import dittocad.model.exchange.MeshSettings
import dittocad.model.exchange.OpenedStep
import dittocad.model.exchange.WrittenStep
import kotlinx.coroutines.CompletableDeferred
import kotlin.io.encoding.Base64

/**
 * The page's exchange worker, started at the first STEP file or mesh and kept: it runs the exchange's own module, served beside the
 * page's, and answers each request as text. Its requests wait for their answers by number.
 */
private object ExchangeWorker {
    private val waiting = HashMap<Int, CompletableDeferred<ExchangeAnswer>>()
    private var next = 1

    private val worker: JsAny by lazy {
        startWorker(MODULE) { text ->
            val answer = ExchangeWork.answer(text)
            // The worker itself failing to start or run fails every request waiting on it.
            if (answer.id == FAILED) waiting.values.forEach { it.complete(answer) } else waiting.remove(answer.id)?.complete(answer)
            if (answer.id == FAILED) waiting.clear()
        }
    }

    suspend fun ask(request: (Int) -> ExchangeRequest): ExchangeAnswer {
        val id = next++
        val answer = CompletableDeferred<ExchangeAnswer>()
        waiting[id] = answer
        post(worker, ExchangeWork.request(request(id)))
        return answer.await().also { failed -> failure(failed)?.let { throw it } }
    }

    /** The exception the worker's [answer] failed with, as the work itself would have thrown it here; null where it did not fail. */
    private fun failure(answer: ExchangeAnswer): Exception? = when (answer.failed) {
        ExchangeFailure.STEP -> StepException(answer.reason.orEmpty())
        ExchangeFailure.DOCUMENT -> IllegalArgumentException(answer.reason)
        ExchangeFailure.ARCHIVE -> ArchiveException(answer.reason.orEmpty())
        null -> null
    }

    /** The worker's module, beside the page's. */
    const val MODULE = "dittocad-exchange-worker.mjs"

    /** The number an answer carries when the worker could not answer at all. */
    const val FAILED = -1
}

internal actual suspend fun writeStep(document: Document, title: String, timestamp: String, embed: Boolean): WrittenStep =
    ExchangeWorker.ask { ExchangeRequest.Write(it, DocumentFormat.encode(document), title, timestamp, embed) }.let {
        WrittenStep(checkNotNull(it.text), it.losses)
    }

internal actual suspend fun writeMesh(document: Document, title: String, timestamp: String, wanted: MeshWanted): List<MeshFile> =
    ExchangeWorker.ask {
        ExchangeRequest.Mesh(it, DocumentFormat.encode(document), title, timestamp, wanted.form, wanted.settings, wanted.parts)
    }.files.map { MeshFile(it.name, Base64.decode(it.base64)) }

internal actual suspend fun readF3d(bytes: ByteArray, file: String): OpenedStep =
    ExchangeWorker.ask { ExchangeRequest.ReadF3d(it, Base64.encode(bytes), file) }.let { answer ->
        OpenedStep(DocumentFormat.decode(checkNotNull(answer.document)), answer.notice)
    }

internal actual suspend fun readStep(text: String, file: String, asDocument: Boolean): OpenedStep =
    ExchangeWorker.ask { ExchangeRequest.Read(it, text, file, asDocument) }.let { answer ->
        OpenedStep(DocumentFormat.decode(checkNotNull(answer.document)), answer.notice, answer.embedded)
    }

@JsFun(
    """(url, onAnswer) => {
        const worker = new Worker(url, { type: 'module' });
        // Requests wait until the worker says it is ready: one posted while its module loads would be lost.
        const waiting = [];
        let ready = false;
        worker.onmessage = (event) => {
            if (event.data === 'ready') {
                ready = true;
                waiting.splice(0).forEach((message) => worker.postMessage(message));
            } else {
                onAnswer(event.data);
            }
        };
        const failed = (reason) => onAnswer(JSON.stringify({ id: -1, failed: 'STEP', reason: 'the STEP worker stopped: ' + reason }));
        worker.onerror = (event) => failed(event.message || 'it could not start');
        worker.onmessageerror = () => failed('a message could not be read');
        return { post: (message) => (ready ? worker.postMessage(message) : waiting.push(message)) };
    }""",
)
private external fun startWorker(url: String, onAnswer: (String) -> Unit): JsAny

@JsFun("(worker, message) => worker.post(message)")
private external fun post(worker: JsAny, message: String)
