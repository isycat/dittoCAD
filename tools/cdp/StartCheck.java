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
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.imageio.ImageIO;

/**
 * Opens the browser app's folder in a headless browser and fails unless it starts: java StartCheck.java SITE WORK DOCUMENT.
 * The app has started once it has drawn on the page; an uncaught error before that, such as a Wasm module whose imports
 * are missing, fails it with the browser's own message; so does a touchpad's pinch left to the browser. It is opened
 * as in a browser without WebGPU, so the outcome is the same on a machine with no GPU. It is then opened with DOCUMENT,
 * a .dittocad file, as in a browser that has WebGPU and finds no graphics adapter for it: the viewport must say so, and
 * nothing may fail uncaught. The browser is Chrome, Chromium or Edge, private, signed in to nothing, in a throwaway
 * profile in WORK; DITTOCAD_BROWSER names another. WORK keeps the last pictures, started.png and no-adapter.png.
 */
public class StartCheck {
    static final Map<String, String> TYPES = Map.of(
        "html", "text/html", "mjs", "text/javascript", "js", "text/javascript", "wasm", "application/wasm", "png", "image/png", "ttf", "font/ttf");

    public static void main(String[] args) throws Exception {
        Path site = Path.of(args[0]).toRealPath();
        Path work = Files.createDirectories(Path.of(args[1]));
        Path profile = Files.createTempDirectory(work, "profile-");
        HttpServer server = serve(site, Path.of(args[2]).toRealPath());
        String url = "http://127.0.0.1:" + server.getAddress().getPort();
        Process browser = new ProcessBuilder(command(profile)).redirectErrorStream(true).redirectOutput(work.resolve("browser.log").toFile()).start();
        String failure;
        try {
            failure = CompletableFuture.supplyAsync(() -> open(url, browser, profile, work)).completeOnTimeout(
                "the app did not draw, or did not say why it draws no model, in " + LIMIT_SECONDS + " s: see the pictures in " + work, LIMIT_SECONDS, TimeUnit.SECONDS).get();
        } finally {
            stop(browser);
            server.stop(0);
            delete(profile);
        }
        System.out.println(failure == null ? "START CHECK OK: " + site : "START CHECK FAILED: " + failure);
        System.exit(failure == null ? 0 : 1);
    }

    /** The bound on a browser that hangs; the check itself ends as soon as the app draws or fails. */
    static final long LIMIT_SECONDS = 180;

    /** Opens the app at [url], both ways: null once it has done what it must each time, or what stopped it. */
    static String open(String url, Process browser, Path profile, Path work) {
        try {
            Path portFile = profile.resolve("DevToolsActivePort");
            while (!Files.exists(portFile) || Files.readAllLines(portFile).isEmpty()) {
                if (!browser.isAlive()) return "the browser stopped at once: " + Files.readString(work.resolve("browser.log"));
                Thread.sleep(50);
            }
            CompletableFuture<String> error = new CompletableFuture<>();
            Drive.events = msg -> { if (msg.contains("\"Runtime.exceptionThrown\"")) error.complete(message(msg)); };
            Drive.connect(Integer.parseInt(Files.readAllLines(portFile).getFirst()));
            Drive.send("Runtime.enable", "{}");
            Drive.send("Page.navigate", "{\"url\":\"" + url + "/index.html?no-webgpu\"}");
            boolean started = false;
            while (!started && !error.isDone()) {
                Thread.sleep(200);
                byte[] picture = picture();
                if (picture != null) Files.write(work.resolve("started.png"), picture);
                started = picture != null && drawn(ImageIO.read(new ByteArrayInputStream(picture)));
            }
            if (error.isDone()) return error.join();
            String pinched = pinched();
            if (pinched != null) return pinched;
            // Through a blank page, so the app's page is loaded anew.
            Drive.send("Page.navigate", "{\"url\":\"about:blank\"}");
            Drive.send("Page.addScriptToEvaluateOnNewDocument", "{\"source\":\"" + NO_ADAPTER + "\"}");
            Drive.send("Page.navigate", "{\"url\":\"" + url + "/index.html#load=" + url + DOCUMENT + "\"}");
            boolean said = false;
            while (!said && !error.isDone()) {
                Thread.sleep(200);
                said = Drive.send("Runtime.evaluate", "{\"expression\":\"" + SAYS_WHY + "\"}").contains("\"value\":true");
                byte[] picture = picture();
                if (picture != null) Files.write(work.resolve("no-adapter.png"), picture);
            }
            return error.isDone() ? "with no graphics adapter, " + error.join() : null;
        } catch (Exception e) {
            return "the check could not run: " + e;
        }
    }

    /** Pinches a touchpad over the app, as the browser reports it; the failure where the page itself would zoom by it. */
    static String pinched() throws Exception {
        String answer = Drive.send("Runtime.evaluate", "{\"expression\":\"(() => { const pinch = new WheelEvent('wheel',"
            + " { deltaY: -10, ctrlKey: true, bubbles: true, composed: true, cancelable: true });"
            + " document.body.dispatchEvent(pinch); return pinch.defaultPrevented; })()\"}");
        return answer.contains("\"value\":true") ? null : "a touchpad's pinch zooms the page, not the view: " + answer;
    }

    /** Where the document opened is served, beside the site. */
    static final String DOCUMENT = "/start-check.dittocad";

    /** Has the page find WebGPU in the browser, and no adapter for it. */
    static final String NO_ADAPTER =
        "Object.defineProperty(navigator, 'gpu', { value: { requestAdapter: () => Promise.resolve(null) } })";

    /**
     * Whether the page says why no model is drawn, with nothing over it still waiting for the model to be drawn: read
     * from what the page gives screen readers, inside the app's shadow root.
     */
    static final String SAYS_WHY = "(() => { const texts = root => [...root.querySelectorAll('*')].flatMap(e => "
        + "e.shadowRoot ? texts(e.shadowRoot) : e.childElementCount == 0 ? [(e.getAttribute('aria-label') || '') + e.textContent] : []); "
        + "const all = texts(document); "
        + "return all.some(t => t.includes('use the graphics of this computer')) && !all.includes('Drawing') })()";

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
            "--user-data-dir=" + profile.toAbsolutePath(), "--window-size=1280,900"));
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

    static HttpServer serve(Path site, Path document) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                String path = exchange.getRequestURI().getPath();
                Path file = path.equals(DOCUMENT) ? document : site.resolve(path.substring(1)).normalize();
                if (!(file.equals(document) || file.startsWith(site)) || !Files.isRegularFile(file)) { exchange.sendResponseHeaders(404, -1); return; }
                String name = file.getFileName().toString();
                exchange.getResponseHeaders().set("Content-Type", TYPES.getOrDefault(name.substring(name.lastIndexOf('.') + 1), "application/octet-stream"));
                exchange.sendResponseHeaders(200, Files.size(file));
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
