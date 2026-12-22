package dittocad.bench

import dittocad.exchange.fileText
import dittocad.kernel.geometry.AtRest
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.OpenedStep
import dittocad.model.exchange.StepDocuments
import java.io.File
import java.io.PrintWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * A JVM kept running that makes samples of the face-move corpora's cases again and again as the kernel is changed, the
 * edit-and-measure loop of kernel work (tools/kernel-loop.sh). The STEP files are read and the corpora parsed once, for
 * every sample; before each sample the classes compiled since the last are put in place ([ClassReloads]); the sample's
 * cases are made as FaceMoveCorpusRun makes them, on lanes side by side, each lane evaluating with an evaluator of its
 * own lent the files' solids ([Evaluator.lending]), so nothing a sample made is kept for the next.
 *
 * Args: the port to listen on (loopback only), the folder of the corpus yamls and the folder of the STEP files they
 * name. Asked one line a connection, its words separated by tabs: `run <sample> <out folder> <lanes> <limit ms>` writes
 * each case's line to `<out folder>/l0/<corpus>/r1.tsv` and answers what it did; `stop` ends the JVM. A sample lists
 * cases one a line as `<corpus>#<case index>` in its first column. Where the classes compiled cannot be put in place,
 * or a case of the last sample still runs on, it answers `restart <why>` and ends with status [RESTART_EXIT].
 */
fun main(args: Array<String>) {
    val loop = CaseLoop(File(args[YAMLS_ARG]), File(args[STEPS_ARG]))
    ServerSocket(args[PORT_ARG].toInt(), BACKLOG, InetAddress.getLoopbackAddress()).use { server ->
        generateSequence { server.accept() }.forEach { socket -> socket.use(loop::answer) }
    }
}

/** What [main] keeps between samples: the corpora parsed, the files read, and the lanes left running on a case. */
internal class CaseLoop(private val yamls: File, private val steps: File) {
    private val corpora = HashMap<String, FaceMoveCorpus>()

    // How long each case took when last made, in ms: the costliest parts go first, so that no lane is left at the end.
    private val took = ConcurrentHashMap<String, Long>()

    private val opened = HashMap<String, OpenedStep>()

    private val ranOn = mutableListOf<Thread>()

    fun answer(socket: Socket) {
        val say = PrintWriter(socket.getOutputStream(), true)
        val words = socket.getInputStream().bufferedReader().readLine().orEmpty().split('\t')
        when (words.first()) {
            RUN -> run(words.drop(1), say)
            STOP -> say.println("stopped").also { exitProcess(0) }
            else -> say.println("asked ${words.first()}: only $RUN and $STOP are known")
        }
    }

    private fun run(words: List<String>, say: PrintWriter) {
        val (sample, out, lanes, limit) = words
        val folder = File(out)
        if (folder.exists()) return say.println("$out exists: name a new folder, so that no result is written over")
        ranOn.count(Thread::isAlive).takeIf { it > 0 }?.let { restart(say, "$it cases of the last sample still run on") }
        when (val reload = ClassReloads.reload()) {
            is ClassReloads.Reload.Refused -> restart(say, reload.why)
            is ClassReloads.Reload.Done ->
                say.println("put in place ${reload.redefined} classes compiled again (${reload.notLoaded} not loaded yet)")
        }
        val started = System.nanoTime()
        val cases = File(sample).readLines().mapNotNull(::planned)
        readSteps(cases.map { it.step }.distinct(), say)
        val read = System.nanoTime()
        val made = Sample(cases, folder, limit.toLong()).made(lanes.toInt())
        ranOn += made.ranOn
        if (made.ranOn.isEmpty()) AtRest.comeToRest { }
        val ms = (System.nanoTime() - read) / NANOS_A_MILLI
        say.println("made ${cases.size} cases in $ms ms on $lanes lanes (${(read - started) / NANOS_A_MILLI} ms reading): ${made.tally}")
        say.println("written to $out")
    }

    /** The sample's line as the case it names, with its corpus; null for a header or a line naming no case. */
    private fun planned(line: String): Planned? {
        val (name, index) = line.substringBefore('\t').split('#').takeIf { it.size == 2 } ?: return null
        val number = index.toIntOrNull() ?: return null
        val corpus = corpora.getOrPut(name) { FaceMoveCorpus(File(yamls, "$name.yaml")) }
        return Planned(name, corpus.cases[number], corpus.step)
    }

    /** Reads the STEP files not read yet, side by side. */
    private fun readSteps(names: List<String>, say: PrintWriter) {
        val unread = names.filter { it !in opened }
        val reads = unread.associateWith { name ->
            val file = File(steps, name)
            Executors.newSingleThreadExecutor().let { reader ->
                reader.submit<OpenedStep> { StepDocuments.read(fileText(file.readBytes()), file.name) }.also { reader.shutdown() }
            }
        }
        reads.forEach { (name, read) -> opened[name] = read.get() }
        if (unread.isNotEmpty()) say.println("read ${unread.joinToString()}")
    }

    private fun restart(say: PrintWriter, why: String): Nothing {
        say.println("restart $why")
        say.flush()
        exitProcess(RESTART_EXIT)
    }

    /** One case of a sample: the corpus it is of, the case, and the STEP file it is made in. */
    data class Planned(val corpus: String, val case: FaceMoveCorpus.Case, val step: String) {
        val key: String get() = "$corpus#${case.index}"
    }

    /** What a sample came to: the count of each result, and the lanes' threads left running on a case. */
    data class Made(val tally: Map<String, Int>, val ranOn: List<Thread>)

    /** A sample's [cases] made on lanes side by side, written to [folder], [limit] ms a case. */
    private inner class Sample(private val cases: List<Planned>, private val folder: File, private val limit: Long) {
        private val writers = cases.map { it.corpus }.distinct().associateWith { corpus ->
            File(folder, "l0/$corpus/r1.tsv").apply { parentFile.mkdirs() }.printWriter()
        }

        private val tally = ConcurrentHashMap<String, AtomicInteger>()

        private val ranOn = ConcurrentLinkedQueue<Thread>()

        // A part's cases are made on one lane, which evaluates the part once for all of them; the costliest go first, by
        // what they took when last made, a case not made yet counted as the slowest case made.
        private val groups = (took.values.maxOrNull() ?: 0L).let { unknown ->
            val byPart = cases.groupBy { it.step to it.case.part }.values
            ConcurrentLinkedQueue(byPart.sortedByDescending { group -> group.sumOf { took[it.key] ?: unknown } + group.size })
        }

        fun made(lanes: Int): Made {
            List(lanes) { thread(name = "lane $it") { Lane().drain() } }.forEach(Thread::join)
            writers.values.forEach(PrintWriter::close)
            return Made(tally.mapValues { it.value.get() }.toSortedMap(), ranOn.toList())
        }

        /** One lane: a thread that makes each case, with an evaluator of its own for each file, given up past patience. */
        private inner class Lane {
            private var working: Thread? = null

            private var worker = newWorker()

            private val running = HashMap<String, Running>()

            private val patience = maxOf(limit * HUNG_LIMITS, HUNG_LEAST_MS)

            fun drain() {
                generateSequence { groups.poll() }.flatten().forEach { planned ->
                    val start = System.nanoTime()
                    val line = line(planned)
                    took[planned.key] = (System.nanoTime() - start) / NANOS_A_MILLI
                    written(planned, line)
                }
                worker.shutdown()
            }

            private fun line(planned: Planned): List<Any> {
                val runningIn = running.getOrPut(planned.step) {
                    val step = opened.getValue(planned.step)
                    Running(step.document, (step.solids ?: Evaluator()).lending(), limit)
                }
                val made = worker.submit<List<Any>> { runningIn.line(planned.case) }
                return try {
                    made.get(patience, TimeUnit.MILLISECONDS)
                } catch (_: TimeoutException) {
                    // The thread running on keeps the evaluator it uses: the lane takes a new thread and new evaluators.
                    working?.let(ranOn::add)
                    worker.shutdown()
                    worker = newWorker()
                    running.clear()
                    listOf(planned.case.index, OVER, patience, "$RAN_ON $patience ms", "", "", false)
                }
            }

            private fun written(planned: Planned, line: List<Any>) {
                tally.getOrPut(line[1].toString()) { AtomicInteger() }.incrementAndGet()
                val writer = writers.getValue(planned.corpus)
                synchronized(writer) {
                    writer.println(line.joinToString("\t"))
                    writer.flush()
                }
            }

            private fun newWorker(): ExecutorService =
                Executors.newSingleThreadExecutor { Thread(it).apply { isDaemon = true }.also { made -> working = made } }
        }
    }
}

/** The exit status asking tools/kernel-loop.sh to start the JVM again and ask once more. */
internal const val RESTART_EXIT = 4

private const val RUN = "run"

private const val STOP = "stop"

private const val OVER = "OVER"

private const val PORT_ARG = 0

private const val YAMLS_ARG = 1

private const val STEPS_ARG = 2

/** Connections waiting to be answered: one asks at a time. */
private const val BACKLOG = 1
