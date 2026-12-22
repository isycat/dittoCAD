import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Drives a headless browser over the DevTools protocol from a script, one step per line: open URL, click X Y [MODS],
 * drag X0 Y0 X1 Y1, key NAME [MODS], type TEXT, gap MS, wait MS, shot FILE, eval EXPRESSION (its value printed), console (what the page logs from then on is printed), size WIDTH HEIGHT [SCALE] (the page's size and pixel ratio). Started by tools/browser-check.ps1.
 */
public class Drive {
    static WebSocket ws;
    static long gap = 0;
    static volatile boolean console = false;
    /** What is done with each event the browser sends: by default what the page logs is printed, once console is on. */
    static volatile Consumer<String> events = msg -> {
        if (console && (msg.contains("Runtime.consoleAPICalled") || msg.contains("Runtime.exceptionThrown") || msg.contains("Log.entryAdded"))) System.out.println("console " + msg.substring(0, Math.min(msg.length(), 1500)));
    };
    static final AtomicInteger ids = new AtomicInteger();
    static final Map<Integer, CompletableFuture<String>> pending = new ConcurrentHashMap<>();

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        List<String> lines = Files.readAllLines(Path.of(args[1]));
        connect(port);
        send("Emulation.setDeviceMetricsOverride", "{\"width\":1280,\"height\":900,\"deviceScaleFactor\":1,\"mobile\":false}");
        for (String line : lines) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] p = line.split(" ", 2);
            String rest = p.length > 1 ? p[1] : "";
            switch (p[0]) {
                case "open" -> send("Page.navigate", "{\"url\":\"" + rest + "\"}");
                case "gap" -> gap = Long.parseLong(rest);
                case "size" -> { String[] wh = rest.split(" "); send("Emulation.setDeviceMetricsOverride", "{\"width\":" + wh[0] + ",\"height\":" + wh[1] + ",\"deviceScaleFactor\":" + (wh.length > 2 ? wh[2] : "1") + ",\"mobile\":false}"); }
                case "console" -> { console = true; send("Runtime.enable", "{}"); send("Log.enable", "{}"); }
                case "wait" -> Thread.sleep(Long.parseLong(rest));
                case "drag" -> {
                    String[] v = rest.split(" ");
                    double x0 = Double.parseDouble(v[0]), y0 = Double.parseDouble(v[1]), x1 = Double.parseDouble(v[2]), y1 = Double.parseDouble(v[3]);
                    send("Input.dispatchMouseEvent", "{\"type\":\"mouseMoved\",\"x\":" + x0 + ",\"y\":" + y0 + "}");
                    send("Input.dispatchMouseEvent", "{\"type\":\"mousePressed\",\"x\":" + x0 + ",\"y\":" + y0 + ",\"button\":\"left\",\"buttons\":1,\"clickCount\":1}");
                    for (int i = 1; i <= 12; i++) {
                        send("Input.dispatchMouseEvent", "{\"type\":\"mouseMoved\",\"x\":" + (x0 + (x1 - x0) * i / 12) + ",\"y\":" + (y0 + (y1 - y0) * i / 12) + ",\"button\":\"left\",\"buttons\":1}");
                        Thread.sleep(30);
                    }
                    send("Input.dispatchMouseEvent", "{\"type\":\"mouseReleased\",\"x\":" + x1 + ",\"y\":" + y1 + ",\"button\":\"left\",\"buttons\":0,\"clickCount\":1}");
                }
                case "click" -> {
                    String[] xy = rest.split(" ");
                    int cm = 0;
                    for (int i = 2; i < xy.length; i++) cm |= switch (xy[i]) { case "alt" -> 1; case "ctrl" -> 2; case "meta" -> 4; case "shift" -> 8; default -> 0; };
                    String at = "\"x\":" + xy[0] + ",\"y\":" + xy[1] + ",\"modifiers\":" + cm;
                    send("Input.dispatchMouseEvent", "{\"type\":\"mouseMoved\"," + at + "}");
                    send("Input.dispatchMouseEvent", "{\"type\":\"mousePressed\"," + at + ",\"button\":\"left\",\"buttons\":1,\"clickCount\":1}");
                    send("Input.dispatchMouseEvent", "{\"type\":\"mouseReleased\"," + at + ",\"button\":\"left\",\"buttons\":0,\"clickCount\":1}");
                }
                case "type" -> { for (char c : rest.toCharArray()) key(String.valueOf(c), 0); }
                case "key" -> {
                    String[] k = rest.split(" ");
                    int mods = 0;
                    for (int i = 1; i < k.length; i++) mods |= switch (k[i]) { case "alt" -> 1; case "ctrl" -> 2; case "meta" -> 4; case "shift" -> 8; default -> 0; };
                    key(k[0], mods);
                }
                case "shot" -> {
                    String r = send("Page.captureScreenshot", "{\"format\":\"png\"}");
                    Matcher d = Pattern.compile("\"data\":\"([^\"]+)\"").matcher(r); d.find();
                    Files.write(Path.of(rest), Base64.getDecoder().decode(d.group(1)));
                }
                case "eval" -> System.out.println("eval " + rest + " -> " + send("Runtime.evaluate", "{\"expression\":" + q(rest) + ",\"returnByValue\":true,\"awaitPromise\":true}"));
                default -> throw new IllegalArgumentException(line);
            }
        }
        ws.sendClose(WebSocket.NORMAL_CLOSURE, "").get();
    }

    /** Connects to the page of the browser whose DevTools listen on [port]. */
    static void connect(int port) throws Exception {
        HttpClient http = HttpClient.newHttpClient();
        String list = null;
        for (int i = 0; i < 60 && list == null; i++) {
            try {
                list = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/json/list")).build(), HttpResponse.BodyHandlers.ofString()).body();
                if (!list.contains("\"page\"")) list = null;
            } catch (Exception e) { Thread.sleep(500); }
        }
        Matcher m = Pattern.compile("\"type\": \"page\"[\\s\\S]*?\"webSocketDebuggerUrl\": \"([^\"]+)\"").matcher(list);
        if (!m.find()) { m = Pattern.compile("\"webSocketDebuggerUrl\": \"(ws://[^\"]+/page/[^\"]+)\"").matcher(list); m.find(); }
        StringBuilder buf = new StringBuilder();
        ws = http.newWebSocketBuilder().buildAsync(URI.create(m.group(1)), new WebSocket.Listener() {
            public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
                buf.append(data);
                if (last) {
                    String msg = buf.toString(); buf.setLength(0);
                    Matcher id = Pattern.compile("^\\{\"id\":(\\d+)").matcher(msg);
                    if (id.find()) { var f = pending.remove(Integer.parseInt(id.group(1))); if (f != null) f.complete(msg); }
                    else events.accept(msg);
                }
                w.request(1);
                return null;
            }
        }).get();
    }

    /** One key down and up as a keyboard sends it: a character, or a named key (Enter, Tab, Backspace, Home, End, arrows, Escape). */
    static void key(String name, int mods) throws Exception {
        String key, code, text = null; int vk;
        switch (name) {
            case "Enter" -> { key = "Enter"; code = "Enter"; vk = 13; text = "\r"; }
            case "Tab" -> { key = "Tab"; code = "Tab"; vk = 9; }
            case "Backspace" -> { key = "Backspace"; code = "Backspace"; vk = 8; }
            case "Escape" -> { key = "Escape"; code = "Escape"; vk = 27; }
            case "Home" -> { key = "Home"; code = "Home"; vk = 36; }
            case "End" -> { key = "End"; code = "End"; vk = 35; }
            case "Up" -> { key = "ArrowUp"; code = "ArrowUp"; vk = 38; }
            case "Down" -> { key = "ArrowDown"; code = "ArrowDown"; vk = 40; }
            case "Left" -> { key = "ArrowLeft"; code = "ArrowLeft"; vk = 37; }
            case "Right" -> { key = "ArrowRight"; code = "ArrowRight"; vk = 39; }
            case "Space" -> { key = " "; code = "Space"; vk = 32; text = " "; }
            default -> {
                char c = name.charAt(0);
                String shifted = "~!@#$%^&*()_+{}|:\"<>?";
                String plain = "`1234567890-=[]\\;',./";
                int at = shifted.indexOf(c);
                char base = at >= 0 ? plain.charAt(at) : Character.toLowerCase(c);
                if (at >= 0 || Character.isUpperCase(c)) mods |= 8;
                key = (mods & 2) != 0 ? String.valueOf(base) : String.valueOf(c);
                code = Character.isLetter(base) ? "Key" + Character.toUpperCase(base) : Character.isDigit(base) ? "Digit" + base : switch (base) {
                    case '`' -> "Backquote"; case '-' -> "Minus"; case '=' -> "Equal"; case '[' -> "BracketLeft"; case ']' -> "BracketRight";
                    case '\\' -> "Backslash"; case ';' -> "Semicolon"; case '\'' -> "Quote"; case ',' -> "Comma"; case '.' -> "Period"; case '/' -> "Slash";
                    case ' ' -> "Space"; default -> "";
                };
                vk = Character.isLetterOrDigit(base) ? Character.toUpperCase(base) : switch (base) {
                    case ';' -> 186; case '=' -> 187; case ',' -> 188; case '-' -> 189; case '.' -> 190; case '/' -> 191; case '`' -> 192;
                    case '[' -> 219; case '\\' -> 220; case ']' -> 221; case '\'' -> 222; case ' ' -> 32; default -> 0;
                };
                if ((mods & 7) == 0) text = String.valueOf(c);
            }
        }
        if ((mods & 7) != 0) text = null;  // a shortcut, not typing: no text, or the page types it
        String common = "\"modifiers\":" + mods + ",\"key\":" + q(key) + ",\"code\":" + q(code) + ",\"windowsVirtualKeyCode\":" + vk;
        send("Input.dispatchKeyEvent", "{\"type\":\"" + (text != null ? "keyDown" : "rawKeyDown") + "\"," + common + (text != null ? ",\"text\":" + q(text) + ",\"unmodifiedText\":" + q(text) : "") + "}");
        send("Input.dispatchKeyEvent", "{\"type\":\"keyUp\"," + common + "}");
        if (gap > 0) Thread.sleep(gap);
    }

    static String q(String s) { return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "\\r") + "\""; }

    static String send(String method, String params) throws Exception {
        int id = ids.incrementAndGet();
        CompletableFuture<String> f = new CompletableFuture<>();
        pending.put(id, f);
        ws.sendText("{\"id\":" + id + ",\"method\":\"" + method + "\",\"params\":" + params + "}", true).get();
        return f.get(30, TimeUnit.SECONDS);
    }
}
