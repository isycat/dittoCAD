@file:OptIn(ExperimentalWasmJsInterop::class)

package dittocad.ui

import dittocad.exchange.step.StepException
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.exchange.OpenedStep
import dittocad.model.exchange.StepAnswer
import dittocad.model.exchange.StepFailure
import dittocad.model.exchange.StepRequest
import dittocad.model.exchange.StepWork
import kotlinx.coroutines.CompletableDeferred

/**
 * The page's STEP worker, started at the first STEP file and kept: it runs the exchange's own module, served beside the
 * page's, and answers each request as text. Its requests wait for their answers by number.
 */
private object StepWorker {
    private val waiting = HashMap<Int, CompletableDeferred<StepAnswer>>()
    private var next = 1

    private val worker: JsAny by lazy {
        startWorker(MODULE) { text ->
            val answer = StepWork.answer(text)
            // The worker itself failing to start or run fails every request waiting on it.
            if (answer.id == FAILED) waiting.values.forEach { it.complete(answer) } else waiting.remove(answer.id)?.complete(answer)
            if (answer.id == FAILED) waiting.clear()
        }
    }

    suspend fun ask(request: (Int) -> StepRequest): StepAnswer {
        val id = next++
        val answer = CompletableDeferred<StepAnswer>()
        waiting[id] = answer
        post(worker, StepWork.request(request(id)))
        return answer.await().also { failed ->
            when (failed.failed) {
                StepFailure.STEP -> throw StepException(failed.reason.orEmpty())
                StepFailure.DOCUMENT -> throw IllegalArgumentException(failed.reason)
                null -> Unit
            }
        }
    }

    /** The worker's module, beside the page's. */
    const val MODULE = "dittocad-exchange-worker.mjs"

    /** The number an answer carries when the worker could not answer at all. */
    const val FAILED = -1
}

internal actual suspend fun writeStep(document: Document, title: String, timestamp: String, embed: Boolean): String =
    checkNotNull(StepWorker.ask { StepRequest.Write(it, DocumentFormat.encode(document), title, timestamp, embed) }.text)

internal actual suspend fun readStep(text: String, file: String): OpenedStep =
    StepWorker.ask { StepRequest.Read(it, text, file) }.let { answer ->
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
