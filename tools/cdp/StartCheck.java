import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.LongAdder;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;

/**
 * Opens the browser app's folder in a headless browser: java StartCheck.java SITE WORK DOCUMENT DESIGN_DIRECTORY.
 * Only dropping a design may fetch the circuit editor. Two designs share it and the keyboard follows the active tab.
 * The app has started once it has drawn on the page; an uncaught error before that, such as a Wasm module whose imports
 * are missing, fails it with the browser's own message; so does a pinch, of a touchpad or of two fingers, left to the browser; so does a page that does not fetch its own font (ditto-fonts/roboto-flex.ttf) or a console that
 * says a font is missing. It is opened
 * as in a browser without WebGPU, so the outcome is the same on a machine with no GPU. It is then opened with DOCUMENT,
 * a .dittocad file, as in a browser that has WebGPU and finds no graphics adapter for it: the viewport must say so, and
 * nothing may fail uncaught. Last it is opened with DOCUMENT and the browser's own software WebGPU, and the graphics of
 * the model and of the interface are taken away once the model is drawn: both must come back by themselves, and two
 * fingers parted on the page must leave its own zoom as it is. The browser is Chrome, Chromium or Edge, private, signed
 * in to nothing, in a throwaway profile in WORK; DITTOCAD_BROWSER names another. WORK keeps the last pictures, started.png, no-adapter.png and graphics-again.png.
 */
public class StartCheck {
    static final Map<String, String> TYPES = Map.of(
        "html", "text/html", "mjs", "text/javascript", "js", "text/javascript", "wasm", "application/wasm", "png", "image/png", "ttf", "font/ttf");

    public static void main(String[] args) throws Exception {
        Path site = Path.of(args[0]).toRealPath();
        Path design = Path.of(args[3]).toRealPath();
        Path work = Files.createDirectories(Path.of(args[1]));
        Path profile = Files.createTempDirectory(work, "profile-");
        HttpServer server = serve(site, Path.of(args[2]).toRealPath());
        String url = "http://127.0.0.1:" + server.getAddress().getPort();
        Process browser = new ProcessBuilder(command(profile)).redirectErrorStream(true).redirectOutput(work.resolve("browser.log").toFile()).start();
        String failure;
        try {
            failure = CompletableFuture.supplyAsync(() -> open(url, browser, profile, work, design)).get(LIMIT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            failure = "in " + LIMIT_SECONDS + " s the app did not " + awaited + ": see the pictures in " + work;
        } finally {
            stop(browser);
            server.stop(0);
            delete(profile);
        }
        System.out.println(failure == null ? "START CHECK OK: " + site : "START CHECK FAILED: " + failure);
        System.exit(failure == null ? 0 : 1);
    }

    /** What the app is waited on to do. */
    static volatile String awaited = "draw";

    /** The bound on a browser that hangs; the check itself ends as soon as the app draws or fails. */
    static final long LIMIT_SECONDS = 180;

    /** Opens the app at [url], both ways: null once it has done what it must each time, or what stopped it. */
    static String open(String url, Process browser, Path profile, Path work, Path design) {
        try {
            Path portFile = profile.resolve("DevToolsActivePort");
            while (!Files.exists(portFile) || Files.readAllLines(portFile).isEmpty()) {
                if (!browser.isAlive()) return "the browser stopped at once: " + Files.readString(work.resolve("browser.log"));
                Thread.sleep(50);
            }
            CompletableFuture<String> error = new CompletableFuture<>();
            Drive.events = msg -> {
                if (msg.contains("\"Runtime.exceptionThrown\"")) error.complete(message(msg));
                else if (MISSING_FONT.matcher(msg).find()) missingFont.add(msg);
            };
            Drive.connect(Integer.parseInt(Files.readAllLines(portFile).getFirst()));
            Drive.send("Runtime.enable", "{}");
            Drive.send("Log.enable", "{}");
            // Without it the browser takes the scripts a page is to begin with, and runs none of them.
            Drive.send("Page.enable", "{}");
            Drive.send("Page.navigate", "{\"url\":\"" + url + "/index.html?no-webgpu\"}");
            boolean started = false;
            while (!started && !error.isDone()) {
                Thread.sleep(200);
                byte[] picture = picture();
                if (picture != null) Files.write(work.resolve("started.png"), picture);
                started = picture != null && drawn(ImageIO.read(new ByteArrayInputStream(picture)));
            }
            if (error.isDone()) return error.join();
            String fonts = fonts(work);
            if (fonts != null) return fonts;
            String pinched = pinched();
            if (pinched != null) return pinched;
            report("First contentful paint (ms)", FIRST_PAINT);
            System.out.println("Cold start page: " + bytes.sum() + " response body bytes, " + wasmBytes.sum() + " Wasm bytes");
            memory("Cold start");
            // Through a blank page, so the app's page is loaded anew.
            Drive.send("Page.navigate", "{\"url\":\"about:blank\"}");
            String noAdapter = Drive.send("Page.addScriptToEvaluateOnNewDocument", "{\"source\":\"" + NO_ADAPTER + "\"}");
            Drive.send("Page.navigate", "{\"url\":\"" + url + "/index.html#load=" + url + DOCUMENT + "\"}");
            awaited = "say why it draws no model, with no graphics adapter";
            boolean said = false;
            while (!said && !error.isDone()) {
                Thread.sleep(200);
                said = Drive.send("Runtime.evaluate", "{\"expression\":\"" + SAYS_WHY + "\"}").contains("\"value\":true");
                byte[] picture = picture();
                if (picture != null) Files.write(work.resolve("no-adapter.png"), picture);
            }
            if (error.isDone()) return "with no graphics adapter, " + error.join();
            if (!Drive.send("Runtime.evaluate", "{\"expression\":\"window.skiaAfterIcon\"}").contains("\"value\":true"))
                return "the page opened without checking that the icon can arrive before Skia";
            Matcher script = Pattern.compile("\"identifier\":\"([^\"]+)\"").matcher(noAdapter);
            if (!script.find()) return "the browser did not name the script it was given: " + noAdapter;
            Drive.send("Page.navigate", "{\"url\":\"about:blank\"}");
            Drive.send("Page.removeScriptToEvaluateOnNewDocument", "{\"identifier\":\"" + script.group(1) + "\"}");
            Drive.send("Page.addScriptToEvaluateOnNewDocument", "{\"source\":" + Drive.q(STANDS_IN + FIRST_MODEL + SEARCH_KEYS) + "}");
            Drive.send("Page.navigate", "{\"url\":\"" + url + "/index.html#load=" + url + DOCUMENT + "\"}");
            for (String until : List.of(PRESENTED, LOSE, DRAWN_AGAIN)) {
                if (until.equals(LOSE)) {
                    String first = firstStart(error);
                    if (first != null) return first;
                    report("Sample navigation to first model frame (ms)", "window.firstModel");
                    String title = titleBar(error, work);
                    if (title != null) return title;
                }
                awaited = until.equals(DRAWN_AGAIN) ? "come back once its graphics were taken away" : "draw a document's model";
                while (!Drive.send("Runtime.evaluate", "{\"awaitPromise\":true,\"expression\":\"" + until + "\"}").contains("\"value\":true")) {
                    if (error.isDone()) return "with its graphics taken away, " + error.join();
                    Thread.sleep(200);
                }
            }
            byte[] picture = picture();
            if (picture != null) Files.write(work.resolve("graphics-again.png"), picture);
            if (error.isDone()) return "with its graphics taken away, " + error.join();
            memory("Model after graphics recovery");
            evaluate(WHEEL_FRAME);
            Drive.send("Input.dispatchMouseEvent", "{\"type\":\"mouseWheel\",\"x\":640,\"y\":450,\"deltaX\":0,\"deltaY\":-120}");
            report("Wheel event to next model frame (ms)", "window.wheelFrame");
            for (int y : PARTED_AT) {
                String parted = parted(y);
                if (parted != null) return parted;
            }
            if (error.isDone()) return "with two fingers on it, " + error.join();
            designs(design, profile, error, work);
            return error.isDone() ? "with circuit documents, " + error.join() : fonts(work);
        } catch (Exception e) {
            return "the check could not run: " + e;
        }
    }

    // A one-file design is the project directory zipped. Chromium takes a real file path on drop.
    static void pack(Path design, Path file) throws IOException {
        try (Stream<Path> paths = Files.walk(design); ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            for (Path path : paths.filter(Files::isRegularFile).sorted().toList()) {
                ZipEntry entry = new ZipEntry(design.relativize(path).toString().replace(File.separatorChar, '/'));
                byte[] contents = Files.readAllBytes(path);
                CRC32 crc = new CRC32();
                crc.update(contents);
                entry.setMethod(ZipEntry.STORED);
                entry.setSize(contents.length);
                entry.setCrc(crc.getValue());
                zip.putNextEntry(entry);
                zip.write(contents);
                zip.closeEntry();
            }
        }
    }

    static final String GUEST = "document.querySelector('[data-ditto-guest]')";
    static final int DRAG_COPY = 1, DRAG_LINK = 2, DRAG_MOVE = 16;
    static final List<String> circuitRequests = new CopyOnWriteArrayList<>();
    static final List<String> circuitBodies = new CopyOnWriteArrayList<>();
    static final LongAdder circuitBytes = new LongAdder();

    static void designs(Path design, Path profile, CompletableFuture<String> error, Path work) throws Exception {
        Path first = profile.resolve("first-design.dittotrace"), second = profile.resolve("second-design.dittotrace");
        pack(design, first);
        Files.copy(first, second);
        Drive.send("Emulation.setTouchEmulationEnabled", "{\"enabled\":false}");
        List<String> early = served.stream().filter(path -> path.startsWith("/circuits/")).toList();
        if (!early.isEmpty()) throw new IOException("Opening only CAD documents fetched circuit files: " + early);
        for (Path file : List.of(first, second)) {
            awaited = "open " + file.getFileName() + " in the circuit editor";
            evaluate("delete window.droppedAt; window.addEventListener('drop', () => { window.droppedAt = performance.now(); },"
                + " { capture: true, once: true })");
            for (String action : List.of("dragEnter", "dragOver", "drop")) {
                String answer = Drive.send("Input.dispatchDragEvent", "{\"type\":\"" + action + "\",\"x\":640,\"y\":450,"
                    + "\"data\":{\"items\":[],\"files\":[" + Drive.q(file.toAbsolutePath().toString()) + "],\"dragOperationsMask\":"
                    + (DRAG_COPY | DRAG_LINK | DRAG_MOVE) + "}}");
                if (answer.contains("\"error\"")) throw new IOException("Cannot drop " + file + ": " + answer);
            }
            String tab = file.getFileName().toString().replace(".dittotrace", "");
            waitFor("(() => { const stage = " + GUEST + "; return stage && stage.clientWidth && stage.clientHeight"
                + " && getComputedStyle(stage).visibility === 'visible' && stage.contains(document.activeElement)"
                + " && " + PLACE.formatted("Close " + tab) + "; })()", error, work);
            report(tab + " drop to focused tab (ms)", "window.readyAt - window.droppedAt");
            if (file.equals(first)) evaluate("window.firstGuest = " + GUEST);
            else if (!evaluate(PLACE.formatted("first-design") + " || " + PLACE.formatted("Close first-design"))
                .contains("\"type\":\"string\""))
                throw new IOException(kept(work, "Opening the second design lost the first tab"));
            if (!evaluate("document.querySelectorAll('[data-ditto-guest]').length === 1 && " + GUEST + " === window.firstGuest")
                .contains("\"value\":true")) throw new IOException(kept(work, "The circuit editor was created twice"));
            checkDownloads(tab);
            memory(tab);
            checkSearch("design", error, work);
            awaited = "return to the CAD model after " + tab;
            Matcher model = Pattern.compile("\"value\":\"(\\d+),(\\d+)\"").matcher(evaluate(PLACE.formatted("start-check")));
            if (!model.find()) throw new IOException(kept(work, "The CAD tab disappeared"));
            click(model);
            waitFor("getComputedStyle(window.firstGuest).visibility === 'hidden' && !window.firstGuest.contains(document.activeElement)"
                + " && document.activeElement !== document.body && " + PLACE.formatted("model view"), error, work);
            checkSearch("model", error, work);
        }
        checkDownloads("Back in the model");
    }

    static void checkDownloads(String stage) throws IOException {
        System.out.println(stage + " cumulative circuit response bytes: " + circuitBytes.sum() + ", requests: " + circuitRequests);
        if (java.util.Collections.frequency(circuitBodies, "/circuits/dittotrace.mjs") != 1
            || circuitBodies.stream().filter(path -> path.matches("/circuits/dittotrace(?:\\.[0-9a-f]+)?\\.wasm")).count() != 1)
            throw new IOException("Expected one circuit editor download, got " + circuitBodies);
    }

    static final String FIELD = "(() => { let at = document.activeElement;"
        + " while (at?.shadowRoot?.activeElement) at = at.shadowRoot.activeElement;"
        + " return !!at && (at.matches('input, textarea') || at.isContentEditable); })()";

    // The host stops a shortcut in window capture, so observe its target before the host starts.
    static final String SEARCH_KEYS = "window.addEventListener('keydown', e => { if (e.ctrlKey && e.code === 'Space')"
        + " window.heardBy = e.composedPath().includes(window.firstGuest) ? 'design' : 'model'; }, true);";

    static void checkSearch(String editor, CompletableFuture<String> error, Path work) throws Exception {
        awaited = "keep every letter in quick search from the " + editor;
        evaluate("window.heardBy = null");
        String query = "filletzzq";
        Drive.key("Space", 2);
        for (char key : query.toCharArray()) Drive.key(String.valueOf(key), 0);
        String heard = evaluate("window.heardBy");
        if (!heard.contains("\"value\":\"" + editor + "\"")) throw new IOException(kept(work, "Wrong keyboard focus: " + heard));
        String empty = PLACE.formatted("Nothing matches “" + query + "”");
        waitFor(FIELD + " && " + empty, error, work);
        awaited = "clear the query in the " + editor;
        Drive.key("Escape", 0);
        waitFor(FIELD + " && !" + empty, error, work);
        awaited = "return the keyboard to the " + editor;
        Drive.key("Escape", 0);
        waitFor("!" + FIELD + " && document.activeElement !== document.body && window.firstGuest.contains(document.activeElement) === "
            + editor.equals("design"), error, work);
    }

    static void waitFor(String condition, CompletableFuture<String> error, Path work) throws Exception {
        String check = "new Promise(resolve => { const check = () => { if (" + condition
            + ") { window.readyAt = performance.now(); resolve(true); } else requestAnimationFrame(check); }; check(); })";
        try {
            String answer = Drive.send("Runtime.evaluate", "{\"awaitPromise\":true,\"expression\":" + Drive.q(check) + "}");
            if (!answer.contains("\"value\":true")) throw new IOException("Could not " + awaited + ": " + answer);
        } catch (TimeoutException timeout) {
            throw new IOException(kept(work, "The app did not " + awaited + ": " + error.getNow("no script error")), timeout);
        }
    }

    /** The paths the site served, as the browser asked for them. */
    static final java.util.Set<String> served = java.util.concurrent.ConcurrentHashMap.newKeySet();
    static final LongAdder bytes = new LongAdder(), wasmBytes = new LongAdder();

    /** What the console said about a font that could not be had: an error, or a warning, naming a font. */
    static final java.util.List<String> missingFont = new java.util.concurrent.CopyOnWriteArrayList<>();
    static final Pattern MISSING_FONT = Pattern.compile("\"(?:Runtime.consoleAPICalled|Log.entryAdded)\".*(?:error|warning).*(?:[Ff]ont|\\.ttf)");

    /** The font the page loads by itself, which it must ask for once it has started. */
    static final String FONT = "/ditto-fonts/roboto-flex.ttf";

    /** The failure where the page has not fetched its own font, or the console complains of a missing one. */
    static String fonts(Path work) throws Exception {
        awaited = "fetch " + FONT;
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(STEP_SECONDS);
        while (!served.contains(FONT)) {
            if (System.nanoTime() > until) return kept(work, "the page did not fetch " + FONT + "; it fetched " + served);
            Thread.sleep(200);
        }
        return missingFont.isEmpty() ? null : "the console says a font is missing: " + missingFont.getFirst();
    }

    /** Pinches a touchpad over the app, as the browser reports it; the failure where the page itself would zoom by it. */
    static String pinched() throws Exception {
        String answer = Drive.send("Runtime.evaluate", "{\"expression\":\"(() => { const pinch = new WheelEvent('wheel',"
            + " { deltaY: -10, ctrlKey: true, bubbles: true, composed: true, cancelable: true });"
            + " (" + CANVAS + ").dispatchEvent(pinch); return pinch.defaultPrevented; })()\"}");
        return answer.contains("\"value\":true") ? null : "a touchpad's pinch zooms the page, not the view: " + answer;
    }

    /** Parts two fingers [y] pixels down the page on a touch screen; the failure where the page itself would zoom by it. */
    static String parted(int y) throws Exception {
        Drive.send("Emulation.setTouchEmulationEnabled", "{\"enabled\":true,\"maxTouchPoints\":2}");
        touch("touchStart", y, PINCHED_FROM);
        touch("touchStart", y, PINCHED_FROM, -PINCHED_FROM);
        for (int apart = PINCHED_FROM; apart <= PINCHED_TO; apart += PINCHED_STEP) touch("touchMove", y, apart, -apart);
        touch("touchEnd", y);
        String scale = evaluate("visualViewport.scale");
        return scale.contains("\"value\":1,") ? null : "two fingers " + y + " pixels down zoom the page: " + scale;
    }

    /** The canvas the interface is drawn on, in the page's words. */
    static final String CANVAS = "[...document.querySelectorAll('*')].map((node) => node.shadowRoot?.querySelector('canvas')).find((canvas) => canvas)";

    // Where two fingers part: on the title bar, which has no use for them, and over the model.
    static final int[] PARTED_AT = { 20, 450 };

    // How far from the middle of the page two fingers come down and go, and each of their steps, in pixels.
    static final int PINCHED_FROM = 60, PINCHED_TO = 180, PINCHED_STEP = 20;

    /** Tells the browser that fingers stand at [across] pixels beside the middle of the page, [y] down it. */
    static void touch(String type, int y, int... across) throws Exception {
        String points = java.util.Arrays.stream(across).mapToObj(x -> "{\"x\":" + (640 + x) + ",\"y\":" + y + ",\"id\":" + (x > 0 ? 1 : 2) + "}")
            .collect(java.util.stream.Collectors.joining(","));
        Drive.send("Input.dispatchTouchEvent", "{\"type\":\"" + type + "\",\"touchPoints\":[" + points + "]}");
    }

    /**
     * Uses the title bar with the document open, as its menu changes with what is in front: the menu, the start page, the
     * document's tab, the menu again. The failure where the page stops or shows something else.
     */
    static String titleBar(CompletableFuture<String> error, Path work) throws Exception {
        for (String[] step : TITLE_BAR) {
            awaited = "show \"" + step[1] + "\" after a click on \"" + step[0] + "\"";
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(STEP_SECONDS);
            Matcher place = null;
            while (place == null || !place.find()) {
                if (error.isDone()) return "before a click on \"" + step[0] + "\", " + error.join();
                if (System.nanoTime() > until) return kept(work, "the page has no \"" + step[0] + "\" to click");
                Thread.sleep(200);
                place = Pattern.compile("\"value\":\"(\\d+),(\\d+)\"").matcher(evaluate(PLACE.formatted(step[0])));
            }
            click(place);
            while (!evaluate(PLACE.formatted(step[1])).contains("\"type\":\"string\"")) {
                if (error.isDone()) return "after a click on \"" + step[0] + "\", " + error.join();
                if (System.nanoTime() > until) return kept(work, "the app did not " + awaited);
                Thread.sleep(200);
            }
            if (step.length > 2) Drive.key(step[2], 0);
        }
        return null;
    }

    /** [failure], with what the page shows kept beside it. */
    static String kept(Path work, String failure) throws Exception {
        byte[] picture = picture();
        if (picture != null) Files.write(work.resolve("title-bar.png"), picture);
        return failure + ": see title-bar.png in " + work;
    }

    /** Answers what a first start asks over the whole window; the failure where the question is not asked or stays. */
    static String firstStart(CompletableFuture<String> error) throws Exception {
        awaited = "ask how many buttons to show, and take the answer";
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(STEP_SECONDS);
        boolean asked = false;
        while (true) {
            Matcher answer = Pattern.compile("\"value\":\"(\\d+),(\\d+)\"").matcher(evaluate(PLACE.formatted(FIRST_ANSWER)));
            boolean shown = answer.find();
            if (asked && !shown) return null;
            if (error.isDone()) return "at the first start's question, " + error.join();
            if (System.nanoTime() > until) return "the app did not " + awaited;
            if (shown) click(answer);
            asked |= shown;
            Thread.sleep(200);
        }
    }

    /** Clicks at the [place] found by [PLACE]. */
    static void click(Matcher place) throws Exception {
        for (String press : List.of("mouseMoved", "mousePressed", "mouseReleased"))
            Drive.send("Input.dispatchMouseEvent", "{\"type\":\"" + press + "\",\"x\":" + place.group(1) + ",\"y\":" + place.group(2)
                + (press.equals("mouseMoved") ? "}" : ",\"button\":\"left\",\"clickCount\":1}"));
    }

    /** One of the answers to what a first start asks. */
    static final String FIRST_ANSWER = "Clicky";

    static String evaluate(String expression) throws Exception {
        return Drive.send("Runtime.evaluate", "{\"expression\":" + Drive.q(expression) + "}");
    }

    static void memory(String when) throws Exception {
        String heap = Drive.send("Runtime.getHeapUsage", "{}");
        if (!heap.contains("\"usedSize\"")) throw new IOException("Cannot read page memory: " + heap);
        System.out.println(when + " V8 (bytes): " + heap);
    }

    static void report(String label, String expression) throws Exception {
        awaited = "measure " + label;
        String answer;
        try {
            answer = Drive.send("Runtime.evaluate", "{\"awaitPromise\":true,\"expression\":" + Drive.q(expression) + "}");
        } catch (TimeoutException timeout) {
            throw new IOException("Timed out waiting for " + label, timeout);
        }
        Matcher number = Pattern.compile("\"value\":([0-9.eE+-]+)").matcher(answer);
        if (!number.find()) throw new IOException("No measurement for " + label + ": " + answer);
        System.out.println(label + ": " + number.group(1));
    }

    /** What is clicked in the title bar, what must then be shown, and the key that puts it away. */
    static final List<String[]> TITLE_BAR = List.of(
        new String[] { "The menu", "Preferences", "Escape" },
        new String[] { "Start", "Open" },
        new String[] { "start-check", "model view" },
        new String[] { "The menu", "Preferences", "Escape" });

    /** The longest one step of [TITLE_BAR] may take. */
    static final long STEP_SECONDS = 20;

    /** The middle of the first thing shown whose name or text begins so, as the page tells screen readers; none, null. */
    static final String PLACE = "(() => { const all = root => [...root.querySelectorAll('*')].flatMap(e => [e, ...(e.shadowRoot ? all(e.shadowRoot) : [])]);"
        + " const at = all(document).filter(e => (e.getAttribute('aria-label') || (e.childElementCount == 0 ? e.textContent : '')).startsWith('%s'))"
        + ".map(e => e.getBoundingClientRect()).find(it => it.width > 0 && it.height > 0);"
        + " return at ? Math.round(at.x + at.width / 2) + ',' + Math.round(at.y + at.height / 2) : null; })()";

    /** Where the document opened is served, beside the site. */
    static final String DOCUMENT = "/start-check.dittocad";

    /** With no adapter, also hold Skia until the page has received the icon and had a turn to read it. */
    static final String NO_ADAPTER =
        "Object.defineProperty(navigator, 'gpu', { value: { requestAdapter: () => Promise.resolve(null) } });"
        + "(() => { const fetch = window.fetch.bind(window); window.fetch = async (...args) => {"
        + " const response = await fetch(...args); const path = new URL(response.url).pathname;"
        + " if (path.includes('/skiko.') && path.endsWith('.wasm')) {"
        + "   const icon = new URL('app-icon.png', location.href).href;"
        + "   while (!performance.getEntriesByName(icon, 'resource').length) await new Promise(requestAnimationFrame);"
        + "   await new Promise(requestAnimationFrame); window.skiaAfterIcon = true;"
        + " } return response; }; })()";

    /**
     * Whether the page says why no model is drawn, with nothing over it still waiting for the model to be drawn: read
     * from what the page gives screen readers, inside the app's shadow root.
     */
    static final String SAYS_WHY = "(() => { const texts = root => [...root.querySelectorAll('*')].flatMap(e => "
        + "e.shadowRoot ? texts(e.shadowRoot) : e.childElementCount == 0 ? [(e.getAttribute('aria-label') || '') + e.textContent] : []); "
        + "const all = texts(document); "
        + "return all.some(t => t.includes('use the graphics of this computer')) && !all.includes('Drawing') })()";

    /**
     * Keeps the GPU devices and WebGL contexts the page is given, and gives the model's canvas an ordinary texture to be
     * drawn into in place of its own, which the browser can't hand to the page without a graphics card.
     */
    static final String STANDS_IN = "window.devices = []; window.contexts = [];"
        + "const ask = GPUAdapter.prototype.requestDevice;"
        + "GPUAdapter.prototype.requestDevice = async function(...given) { const device = await ask.apply(this, given); devices.push(device); return device; };"
        + "const canvas = GPUCanvasContext.prototype;"
        + "canvas.configure = function(given) { this.given = given; this.texture = null; };"
        + "canvas.unconfigure = function() { this.given = null; this.texture = null; };"
        + "canvas.getCurrentTexture = function() { const { width, height } = this.canvas;"
        + " if (!this.texture || this.texture.width != width || this.texture.height != height) this.texture = this.given.device.createTexture("
        + "{ size: [width, height], format: this.given.format, usage: GPUTextureUsage.RENDER_ATTACHMENT | GPUTextureUsage.COPY_SRC });"
        + " window.shown = this; return this.texture; };"
        + "const context = HTMLCanvasElement.prototype.getContext;"
        + "HTMLCanvasElement.prototype.getContext = function(kind, ...given) { const made = context.call(this, kind, ...given);"
        + " if (kind == 'webgl2' && made && !contexts.includes(made)) contexts.push(made); return made; };";

    /** Whether the model has been drawn. */
    static final String PRESENTED = "devices.length == 1 && +(document.getElementById('dittocad-model')?.dataset.presents || 0) > 0";

    static final String FIRST_PAINT = "new Promise(resolve => {"
        + " const paints = new PerformanceObserver(entries => {"
        + " const first = entries.getEntriesByName('first-contentful-paint')[0];"
        + " if (first) { paints.disconnect(); resolve(first.startTime); } });"
        + " paints.observe({ type: 'paint', buffered: true }); })";

    // Measure the app's own presentation signal in the page, independently of how often the check polls.
    static final String FIRST_MODEL = "window.firstModel = new Promise(resolve => {"
        + " const frames = new MutationObserver(records => {"
        + " if (records.some(r => r.target.id === 'dittocad-model' && +r.target.dataset.bodyDraws > 0)) {"
        + " frames.disconnect(); resolve(performance.now()); } });"
        + " frames.observe(document, { subtree: true, attributeFilter: ['data-presents'] }); });";

    static final String WHEEL_FRAME = "window.wheelFrame = new Promise(resolve => {"
        + " window.addEventListener('wheel', () => { const start = performance.now();"
        + " const frames = new MutationObserver(() => { frames.disconnect(); resolve(performance.now() - start); });"
        + " frames.observe(document.getElementById('dittocad-model'), { attributeFilter: ['data-presents'] });"
        + " }, { capture: true, once: true }); })";

    /** Takes the graphics away, the model's and the interface's. */
    static final String LOSE = "(() => { const before = contexts.length; window.lost = before; devices[0].destroy();"
        + " contexts.forEach(it => it.getExtension('WEBGL_lose_context')?.loseContext()); return before > 0; })()";

    /**
     * Whether the interface is on graphics of its own again, one of it, and the model on another device: read back from
     * what is drawn, a part of which is as bright as the model's lit face only with the model in it: the grid's lines are
     * too thin to cover a fiftieth of the view.
     */
    static final String DRAWN_AGAIN = "(async () => { if (devices.length < 2 || contexts.length <= lost || !shown.texture) return false;"
        + " if (document.querySelectorAll('#dittocad-model').length != 1 || shown.given.device != devices.at(-1)) return false;"
        + " const { device } = shown.given, { texture } = shown, across = Math.ceil(texture.width / 64) * 256;"
        + " const read = device.createBuffer({ size: across * texture.height, usage: GPUBufferUsage.COPY_DST | GPUBufferUsage.MAP_READ });"
        + " const encoder = device.createCommandEncoder();"
        + " encoder.copyTextureToBuffer({ texture }, { buffer: read, bytesPerRow: across }, [texture.width, texture.height]);"
        + " device.queue.submit([encoder.finish()]); await read.mapAsync(GPUMapMode.READ);"
        + " const bytes = new Uint8Array(read.getMappedRange()); let lit = 0;"
        + " for (let y = 0; y < texture.height; y++) for (let x = 0; x < texture.width; x++) {"
        + " const at = y * across + x * 4; if (Math.max(bytes[at], bytes[at + 1], bytes[at + 2]) > 96) lit++; }"
        + " return lit * 50 > texture.width * texture.height; })()";

    /** The page as it looks now; null while the browser is still going to it and has none to show. */
    static byte[] picture() throws Exception {
        Matcher data = Pattern.compile("\"data\":\"([^\"]+)\"").matcher(Drive.send("Page.captureScreenshot", "{\"format\":\"png\"}"));
        return data.find() ? Base64.getDecoder().decode(data.group(1)) : null;
    }

    /** Whether anything is on the page: before the app draws, it is its background alone, one colour. */
    static boolean drawn(BufferedImage image) {
        int background = image.getRGB(0, 0);
        for (int y = 0; y < image.getHeight(); y++)
            for (int x = 0; x < image.getWidth(); x++) if (image.getRGB(x, y) != background) return true;
        return false;
    }

    /** The error's own words in the browser's event. */
    static String message(String event) {
        Matcher description = Pattern.compile("\"description\":\"((?:[^\"\\\\]|\\\\.)*+)\"").matcher(event);
        return description.find() ? description.group(1).replace("\\n", "\n").replace("\\\"", "\"") : event;
    }

    static List<String> command(Path profile) {
        String browser = browser();
        List<String> command = new ArrayList<>(List.of(browser, "--headless=new", browser.contains("edge") ? "--inprivate" : "--incognito",
            "--disable-sync", "--no-first-run", "--no-default-browser-check", "--remote-debugging-port=0",
            "--user-data-dir=" + profile.toAbsolutePath(), "--window-size=1280,900",
            // WebGPU drawn by the browser itself, the same on every machine.
            "--enable-unsafe-webgpu", "--use-webgpu-adapter=swiftshader", "--enable-unsafe-swiftshader"));
        // Chrome refuses its sandbox to root, which is who a container runs as.
        if ("root".equals(System.getProperty("user.name"))) command.add("--no-sandbox");
        command.add("about:blank");
        return command;
    }

    static String browser() {
        String named = System.getenv("DITTOCAD_BROWSER");
        if (named != null) return named;
        List<Path> places = new ArrayList<>();
        for (String folder : System.getenv().getOrDefault("PATH", "").split(File.pathSeparator))
            for (String name : List.of("google-chrome", "chromium", "chromium-browser", "microsoft-edge")) places.add(Path.of(folder, name));
        for (String variable : List.of("ProgramFiles(x86)", "ProgramFiles")) {
            String folder = System.getenv(variable);
            if (folder == null) continue;
            places.add(Path.of(folder, "Microsoft", "Edge", "Application", "msedge.exe"));
            places.add(Path.of(folder, "Google", "Chrome", "Application", "chrome.exe"));
        }
        places.add(Path.of("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"));
        places.add(Path.of("/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge"));
        return places.stream().filter(Files::isExecutable).map(Path::toString).findFirst()
            .orElseThrow(() -> new IllegalStateException("No Chrome, Chromium or Edge found: name one in DITTOCAD_BROWSER"));
    }

    // The board worker imports the same program as the page. Hosting keeps named binaries and revalidates modules.
    static boolean unchanged(HttpExchange exchange, Path file, long size) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String tag = "W/\"" + size + "-" + Files.getLastModifiedTime(file).toMillis() + "\"";
        boolean cached = tag.equals(exchange.getRequestHeaders().getFirst("If-None-Match"));
        String destination = exchange.getRequestHeaders().getFirst("Sec-Fetch-Dest");
        circuitRequests.add(destination + " " + path + (cached ? " 304" : " 200"));
        exchange.getResponseHeaders().set("ETag", tag);
        exchange.getResponseHeaders().set("Cache-Control", path.endsWith(".wasm")
            ? "public, max-age=31536000, immutable" : "no-cache");
        if (cached) exchange.sendResponseHeaders(304, -1);
        else {
            circuitBodies.add(path);
            circuitBytes.add(size);
        }
        return cached;
    }

    static HttpServer serve(Path site, Path document) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                String path = exchange.getRequestURI().getPath();
                served.add(path);
                Path file = path.equals(DOCUMENT) ? document : site.resolve(path.substring(1)).normalize();
                if (!(file.equals(document) || file.startsWith(site)) || !Files.isRegularFile(file)) { exchange.sendResponseHeaders(404, -1); return; }
                String name = file.getFileName().toString();
                exchange.getResponseHeaders().set("Content-Type", TYPES.getOrDefault(name.substring(name.lastIndexOf('.') + 1), "application/octet-stream"));
                long size = Files.size(file);
                if (path.startsWith("/circuits/") && unchanged(exchange, file, size)) return;
                bytes.add(size);
                if (name.endsWith(".wasm")) wasmBytes.add(size);
                exchange.sendResponseHeaders(200, size);
                Files.copy(file, exchange.getResponseBody());
            }
        });
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
        return server;
    }

    /** Stops the browser and every process it started. */
    static void stop(Process browser) throws InterruptedException {
        List<ProcessHandle> all = Stream.concat(browser.descendants(), Stream.of(browser.toHandle())).toList();
        all.forEach(ProcessHandle::destroyForcibly);
        for (ProcessHandle process : all) process.onExit().orTimeout(10, TimeUnit.SECONDS).exceptionally(e -> process).join();
    }

    static void delete(Path folder) throws IOException {
        try (Stream<Path> files = Files.walk(folder)) {
            files.sorted(Comparator.reverseOrder()).forEach(file -> file.toFile().delete());
        }
    }
}
