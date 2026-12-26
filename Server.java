import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.Scope;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;

import javax.imageio.ImageIO;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.swing.JOptionPane;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.awt.FileDialog;
import java.awt.Frame;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.module.ModuleFinder;
import java.lang.reflect.Modifier;
import java.net.BindException;
import java.net.InetAddress;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.StringJoiner;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Buz: a tiny local Java runner. Start with: java Server.java */
public class Server {
    static final int PORT = Integer.getInteger("buz.port", 8765);
    static final long MAX_OUTPUT = 1_000_000;
    static final Path WEB = Path.of("web").toAbsolutePath().normalize();

    /** The user program that is running now, if any. */
    static Process current;
    static Path launcherDir;
    /** A secret only this Windows user can read. The page must send it with every request. */
    static String token;

    /** Starts the user's main class with unbuffered output, so prompts show before input is typed. */
    static final String LAUNCHER = """
            import java.io.*;
            public class BuzLauncher {
                public static void main(String[] args) throws Throwable {
                    System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, "UTF-8"));
                    System.setErr(System.out);
                    var type = Class.forName(args[0]);
                    java.lang.reflect.Method main;
                    Object[] params;
                    try {
                        main = type.getDeclaredMethod("main", String[].class);
                        params = new Object[] { new String[0] };
                    } catch (NoSuchMethodException e) {
                        try {
                            main = type.getDeclaredMethod("main");
                            params = new Object[0];
                        } catch (NoSuchMethodException none) {
                            System.out.println("No main method found in class " + args[0]);
                            System.exit(1);
                            return;
                        }
                    }
                    if (!java.lang.reflect.Modifier.isStatic(main.getModifiers())) {
                        System.out.println("The main method must be static.");
                        System.exit(1);
                    }
                    main.setAccessible(true);
                    try {
                        main.invoke(null, params);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        // Show only the frames of the user code, not the ones Buz adds below it.
                        Throwable cause = e.getCause();
                        var trace = cause.getStackTrace();
                        for (int i = trace.length - 1; i >= 0; i--) {
                            if (trace[i].getClassName().equals("jdk.internal.reflect.DirectMethodHandleAccessor")) {
                                cause.setStackTrace(java.util.Arrays.copyOf(trace, i));
                                break;
                            }
                        }
                        throw cause;
                    }
                }
            }
            """;

    public static void main(String[] args) throws Exception {
        boolean openBrowser = !List.of(args).contains("--no-browser");
        String address = "http://127.0.0.1:" + PORT + "/";
        token = loadToken();
        if (List.of(args).contains("--quit")) {
            quit(address);
            return;
        }
        String url = address + "#key=" + token;

        HttpServer server;
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT), 0);
        } catch (BindException e) {
            System.out.println("Port " + PORT + " is busy. Buz is probably running already: " + address);
            if (openBrowser) open(url);
            return;
        }

        if (ToolProvider.getSystemJavaCompiler() == null) {
            System.out.println("A Java JDK is required (not only a JRE).");
            System.exit(1);
        }
        launcherDir = Files.createTempDirectory("buz-launcher");
        launcherDir.toFile().deleteOnExit();
        Path source = Files.writeString(launcherDir.resolve("BuzLauncher.java"), LAUNCHER);
        ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", launcherDir.toString(), source.toString());

        server.createContext("/", Server::handle);
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            stop();
            delete(launcherDir);
        }));

        if (List.of(args).contains("--tray")) addTrayIcon(url);
        System.out.println("Buz is running at " + address);
        System.out.println("Keep this window open. Close it to stop Buz.");
        if (openBrowser) open(url);
    }

    static String loadToken() throws IOException {
        String base = System.getenv("LOCALAPPDATA");
        Path file = Path.of(base != null ? base : System.getProperty("user.home"), "Buz", "token");
        if (Files.isRegularFile(file)) {
            String saved = Files.readString(file).strip();
            if (saved.length() == 64) return saved;
        }
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        String created = HexFormat.of().formatHex(random);
        Files.createDirectories(file.getParent());
        Files.writeString(file, created);
        return created;
    }

    /** Asks a running Buz to close. The installer uses this before it updates or removes files. */
    static void quit(String address) {
        try {
            var connection = (HttpURLConnection) URI.create(address + "quit").toURL().openConnection();
            connection.setRequestMethod("POST");
            connection.setRequestProperty("X-Buz", token);
            connection.setConnectTimeout(2000);
            connection.setReadTimeout(2000);
            connection.getResponseCode();
            Thread.sleep(1500); // give it time to let go of its files
        } catch (IOException | InterruptedException e) {
            // Buz was not running.
        }
    }

    /** The small icon near the clock. Buz has no window of its own. */
    static void addTrayIcon(String url) {
        if (!SystemTray.isSupported()) return;
        java.awt.Image image;
        try {
            image = ImageIO.read(WEB.resolve("logo-small.png").toFile());
        } catch (IOException e) {
            return; // without its picture there is no icon; Buz still works
        }

        PopupMenu menu = new PopupMenu();
        MenuItem openItem = new MenuItem("Open Buz");
        MenuItem quitItem = new MenuItem("Quit Buz");
        menu.add(openItem);
        menu.add(quitItem);
        TrayIcon icon = new TrayIcon(image, "Buz", menu);
        icon.setImageAutoSize(true);
        openItem.addActionListener(e -> openQuietly(url));
        icon.addActionListener(e -> openQuietly(url)); // double click
        quitItem.addActionListener(e -> System.exit(0));
        try {
            SystemTray.getSystemTray().add(icon);
        } catch (java.awt.AWTException e) {
            // No tray available. Buz still works.
        }
    }

    static void openQuietly(String url) {
        try {
            open(url);
        } catch (IOException e) {
            // Nothing useful to show.
        }
    }

    static void open(String url) throws IOException {
        if (System.getProperty("os.name").startsWith("Windows")) {
            new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start();
        }
    }

    static void handle(HttpExchange x) {
        try (x) {
            // Only this computer's own Buz page may use the server: it runs any code it is given.
            String host = x.getRequestHeaders().getFirst("Host");
            if (!("127.0.0.1:" + PORT).equals(host) && !("localhost:" + PORT).equals(host)) {
                send(x, 403, "text/plain", "Forbidden");
                return;
            }
            String path = x.getRequestURI().getPath();
            if (x.getRequestMethod().equals("GET")) {
                file(x, path);
                return;
            }
            String origin = x.getRequestHeaders().getFirst("Origin");
            if (!x.getRequestMethod().equals("POST")
                    || !token.equals(x.getRequestHeaders().getFirst("X-Buz"))
                    || (origin != null && !origin.equals("http://" + host))) {
                send(x, 403, "text/plain", "Forbidden");
                return;
            }
            String body = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            switch (path) {
                case "/run" -> run(x, body);
                case "/check" -> send(x, 200, "application/json", check(body));
                case "/generate" -> send(x, 200, "application/json", generate(body,
                        x.getRequestHeaders().getFirst("X-Kind"),
                        Integer.parseInt(x.getRequestHeaders().getFirst("X-From")),
                        Integer.parseInt(x.getRequestHeaders().getFirst("X-To"))));
                case "/open" -> send(x, 200, "application/json", openFile());
                case "/save" -> send(x, 200, "application/json", saveFile(body,
                        header(x, "X-File"), header(x, "X-Name"), "1".equals(header(x, "X-Ask"))));
                case "/complete" -> send(x, 200, "application/json",
                        complete(body, Integer.parseInt(header(x, "X-From"))));
                case "/update" -> send(x, 200, "application/json", update("force".equals(body)));
                case "/quit" -> {
                    send(x, 200, "text/plain", "ok");
                    new Thread(() -> System.exit(0)).start();
                }
                case "/input" -> {
                    input(body);
                    send(x, 200, "text/plain", "ok");
                }
                case "/stop" -> {
                    stop();
                    send(x, 200, "text/plain", "ok");
                }
                default -> send(x, 404, "text/plain", "Not found");
            }
        } catch (IOException e) {
            // The browser closed the connection. Nothing to do.
        }
    }

    static void file(HttpExchange x, String path) throws IOException {
        Path file = WEB.resolve(path.equals("/") ? "index.html" : path.substring(1)).normalize();
        if (!file.startsWith(WEB) || !Files.isRegularFile(file)) {
            send(x, 404, "text/plain", "Not found");
            return;
        }
        String name = file.getFileName().toString();
        String type = name.endsWith(".html") ? "text/html; charset=utf-8"
                : name.endsWith(".js") ? "text/javascript; charset=utf-8"
                : name.endsWith(".css") ? "text/css; charset=utf-8"
                : name.endsWith(".png") ? "image/png"
                : name.endsWith(".ttf") ? "font/ttf"
                : "application/octet-stream";
        x.getResponseHeaders().set("Content-Type", type);
        x.sendResponseHeaders(200, Files.size(file));
        Files.copy(file, x.getResponseBody());
    }

    static void send(HttpExchange x, int status, String type, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type", type);
        x.sendResponseHeaders(status, bytes.length);
        x.getResponseBody().write(bytes);
    }

    /**
     * Compiles and runs the code, streaming output to the browser.
     * The stream ends with: NUL, exit code, comma, milliseconds.
     */
    static void run(HttpExchange x, String code) throws IOException {
        stop();
        long start = System.currentTimeMillis();
        x.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        x.sendResponseHeaders(200, 0);
        OutputStream out = x.getResponseBody();
        Path dir = Files.createTempDirectory("buz-run");
        Process process = null;
        try {
            String mainClass = mainClass(code);
            String simpleName = mainClass.substring(mainClass.lastIndexOf('.') + 1);
            Path source = Files.writeString(dir.resolve(simpleName + ".java"), code);
            String errors = compile(source, dir);
            if (errors != null) {
                write(out, errors);
                finish(out, 1, start);
                return;
            }
            process = new ProcessBuilder(
                    Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Xmx512m", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1",
                    "-Dstdin.encoding=UTF-8", "-Dstdout.encoding=UTF-8",
                    "-cp", launcherDir + File.pathSeparator + dir,
                    "BuzLauncher", mainClass)
                    .directory(dir.toFile())
                    .redirectErrorStream(true)
                    .start();
            synchronized (Server.class) {
                current = process;
            }
            InputStream in = process.getInputStream();
            byte[] buffer = new byte[8192];
            long total = 0;
            int n;
            while ((n = in.read(buffer)) != -1) {
                for (int i = 0; i < n; i++) {
                    if (buffer[i] == 0) buffer[i] = ' ';
                }
                out.write(buffer, 0, n);
                out.flush();
                total += n;
                if (total > MAX_OUTPUT) {
                    write(out, "\n[Stopped: more than 1 MB of output]\n");
                    process.destroyForcibly();
                    break;
                }
            }
            finish(out, process.waitFor(), start);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            if (process != null) {
                process.destroyForcibly();
                try {
                    process.waitFor();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            delete(dir);
        }
    }

    /** Finds the class to run: the public one, else the first one declared. */
    static String mainClass(String code) {
        // Blank out comments and text, so words inside them are not mistaken for declarations.
        String clean = code.replaceAll(
                "(?s)\"\"\".*?\"\"\"|\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])+'|//[^\\n]*|/\\*.*?\\*/", " ");
        String name = "Main";
        Matcher m = Pattern.compile("\\bpublic\\s+(?:(?:final|abstract)\\s+)*(?:class|record|enum|interface)\\s+([\\p{L}_$][\\p{L}\\p{N}_$]*)")
                .matcher(clean);
        if (!m.find()) {
            m = Pattern.compile("\\b(?:class|record|enum|interface)\\s+([\\p{L}_$][\\p{L}\\p{N}_$]*)").matcher(clean);
            if (m.find()) name = m.group(1);
        } else {
            name = m.group(1);
        }
        Matcher p = Pattern.compile("\\bpackage\\s+([\\w.]+)\\s*;").matcher(clean);
        return p.find() ? p.group(1) + "." + name : name;
    }

    /**
     * Compiles without running, for the editor's underlines. Returns a JSON list of errors, each with
     * its position in the code and, for a class that is not imported, the classes it could be.
     */
    static String check(String code) throws IOException {
        Path dir = Files.createTempDirectory("buz-check");
        try {
            String mainClass = mainClass(code);
            String simpleName = mainClass.substring(mainClass.lastIndexOf('.') + 1);
            Path source = Files.writeString(dir.resolve(simpleName + ".java"), code);
            StringJoiner list = new StringJoiner(",", "[", "]");
            for (Diagnostic<? extends JavaFileObject> d : diagnose(source, dir)) {
                if (d.getKind() != Diagnostic.Kind.ERROR) continue;
                int start = (int) Math.max(0, d.getStartPosition());
                int end = (int) Math.min(code.length(), Math.max(d.getEndPosition(), start + 1));
                StringJoiner imports = new StringJoiner(",", "[", "]");
                if (d.getCode().startsWith("compiler.err.cant.resolve") && start < end) {
                    for (String name : classes().getOrDefault(code.substring(start, end), List.of())) {
                        imports.add(json(name));
                    }
                }
                list.add("{\"start\":" + start + ",\"end\":" + end
                        + ",\"message\":" + json(d.getMessage(Locale.ENGLISH))
                        + ",\"imports\":" + imports + "}");
            }
            return list.toString();
        } finally {
            delete(dir);
        }
    }

    /** Simple name to full names, for every public class of the Java standard library. */
    static Map<String, List<String>> classIndex;

    static synchronized Map<String, List<String>> classes() throws IOException {
        if (classIndex != null) return classIndex;
        Map<String, List<String>> index = new HashMap<>();
        var runtime = FileSystems.getFileSystem(URI.create("jrt:/"));
        for (var module : ModuleFinder.ofSystem().findAll()) {
            String moduleName = module.descriptor().name();
            if (!moduleName.startsWith("java.")) continue;
            for (var exported : module.descriptor().exports()) {
                if (exported.isQualified()) continue;
                Path folder = runtime.getPath("modules", moduleName, exported.source().replace('.', '/'));
                if (!Files.isDirectory(folder)) continue;
                try (Stream<Path> paths = Files.list(folder)) {
                    paths.map(p -> p.getFileName().toString())
                            .filter(f -> f.endsWith(".class") && !f.contains("$") && !f.contains("-"))
                            .forEach(f -> {
                                String simple = f.substring(0, f.length() - 6);
                                String full = exported.source() + "." + simple;
                                if (isPublic(full)) index.computeIfAbsent(simple, k -> new ArrayList<>()).add(full);
                            });
                }
            }
        }
        // Most likely choice first: java.util.List before java.awt.List.
        index.values().forEach(names -> names.sort(Comparator.comparingInt(Server::rank).thenComparing(n -> n)));
        classIndex = index;
        return index;
    }

    static boolean isPublic(String name) {
        try {
            var type = Class.forName(name, false, ClassLoader.getPlatformClassLoader());
            return Modifier.isPublic(type.getModifiers());
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    static int rank(String name) {
        String[] preferred = {"java.util.", "java.io.", "java.nio.", "java.time.", "java.math.", "java.security."};
        for (int i = 0; i < preferred.length; i++) {
            if (name.startsWith(preferred[i])) return i;
        }
        return name.startsWith("java.awt.") ? preferred.length + 1 : preferred.length;
    }

    static String json(String text) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else if (c < ' ') out.append(String.format("\\u%04x", (int) c));
            else out.append(c);
        }
        return out.append('"').toString();
    }

    static List<Diagnostic<? extends JavaFileObject>> diagnose(Path source, Path dir) throws IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        try (StandardJavaFileManager files = compiler.getStandardFileManager(diagnostics, Locale.ENGLISH, StandardCharsets.UTF_8)) {
            compiler.getTask(null, files, diagnostics,
                    List.of("-d", dir.toString(), "-proc:none"), null,
                    files.getJavaFileObjects(source.toFile())).call();
        }
        return diagnostics.getDiagnostics();
    }

    /** Returns null on success, otherwise the error messages. */
    static String compile(Path source, Path dir) throws IOException {
        var diagnostics = diagnose(source, dir);
        if (diagnostics.stream().noneMatch(d -> d.getKind() == Diagnostic.Kind.ERROR)) return null;
        StringBuilder text = new StringBuilder("Compile error:\n");
        for (Diagnostic<? extends JavaFileObject> d : diagnostics) {
            if (d.getKind() != Diagnostic.Kind.ERROR) continue;
            text.append("Line ").append(d.getLineNumber()).append(": ")
                    .append(d.getMessage(Locale.ENGLISH)).append('\n');
        }
        return text.toString();
    }

    /**
     * Writes constructors, getters or setters for the class around the cursor. from and to are the
     * selected part of the code: if it covers some fields, only those are used, otherwise all fields.
     * Returns JSON: either {"at": position, "text": code to insert} or {"message": why not}.
     */
    static String generate(String code, String kind, int from, int to) throws IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        var file = new SimpleJavaFileObject(URI.create("string:///Main.java"), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return code;
            }
        };
        JavacTask task = (JavacTask) compiler.getTask(null, null, d -> { }, List.of("-proc:none"), null, List.of(file));
        CompilationUnitTree unit = task.parse().iterator().next();
        SourcePositions positions = Trees.instance(task).getSourcePositions();

        // The innermost named class around the cursor, else the first class in the file.
        ClassTree[] found = new ClassTree[1];
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitClass(ClassTree type, Void unused) {
                if (!type.getSimpleName().isEmpty()
                        && positions.getStartPosition(unit, type) <= from
                        && from <= positions.getEndPosition(unit, type)) {
                    found[0] = type;
                }
                return super.visitClass(type, unused);
            }
        }.scan(unit, null);
        ClassTree type = found[0];
        if (type == null) {
            for (Tree declaration : unit.getTypeDecls()) {
                if (declaration instanceof ClassTree first) {
                    type = first;
                    break;
                }
            }
        }
        if (type == null) return message("There is no class here.");
        if (type.getKind() == Tree.Kind.RECORD) return message("A record already has a constructor and getters.");
        if (type.getKind() != Tree.Kind.CLASS && type.getKind() != Tree.Kind.ENUM) {
            return message("This works inside a class or an enum.");
        }
        int end = (int) positions.getEndPosition(unit, type);
        if (end <= 0 || code.charAt(end - 1) != '}') return message("Add the closing } of the class first.");

        List<VariableTree> fields = new ArrayList<>();
        List<VariableTree> selected = new ArrayList<>();
        Set<String> methods = new HashSet<>();
        Set<String> constructors = new HashSet<>();
        for (Tree member : type.getMembers()) {
            if (member instanceof VariableTree field) {
                if (field.getModifiers().getFlags().contains(javax.lang.model.element.Modifier.STATIC)) continue;
                fields.add(field);
                if (from < to && positions.getStartPosition(unit, field) < to
                        && positions.getEndPosition(unit, field) > from) {
                    selected.add(field);
                }
            } else if (member instanceof MethodTree method) {
                // The compiler adds a constructor of its own, without an end position. Skip that one.
                if (positions.getEndPosition(unit, method) < 0) continue;
                String types = method.getParameters().stream()
                        .map(p -> p.getType().toString()).collect(Collectors.joining(","));
                if (method.getName().contentEquals("<init>")) constructors.add(types);
                else methods.add(method.getName() + "(" + types + ")");
            }
        }
        List<VariableTree> chosen = selected.isEmpty() ? fields : selected;

        String name = type.getSimpleName().toString();
        String access = type.getKind() == Tree.Kind.ENUM ? "" : "public ";
        List<String> blocks = new ArrayList<>();
        switch (kind) {
            case "noargs" -> {
                if (fields.stream().anyMatch(f -> isFinal(f) && f.getInitializer() == null)) {
                    return message("A final field needs a value, so a constructor without arguments will not compile.");
                }
                if (constructors.contains("")) return message("This constructor already exists.");
                blocks.add(access + name + "() {\n}");
            }
            case "constructor" -> {
                List<VariableTree> used = chosen.stream()
                        .filter(f -> !(isFinal(f) && f.getInitializer() != null)).toList();
                if (used.isEmpty()) return message("Add some fields first.");
                String types = used.stream().map(f -> f.getType().toString()).collect(Collectors.joining(","));
                if (constructors.contains(types)) return message("This constructor already exists.");
                String parameters = used.stream().map(f -> f.getType() + " " + f.getName())
                        .collect(Collectors.joining(", "));
                String body = used.stream().map(f -> "    this." + f.getName() + " = " + f.getName() + ";\n")
                        .collect(Collectors.joining());
                blocks.add(access + name + "(" + parameters + ") {\n" + body + "}");
            }
            case "getters", "setters", "both" -> {
                if (chosen.isEmpty()) return message("Add some fields first.");
                for (VariableTree field : chosen) {
                    String variable = field.getName().toString();
                    String valueType = field.getType().toString();
                    boolean bool = valueType.equals("boolean");
                    // A boolean called isActive gets isActive() and setActive().
                    String base = bool && variable.matches("is\\p{Lu}.*") ? variable.substring(2) : variable;
                    String suffix = Character.toUpperCase(base.charAt(0)) + base.substring(1);
                    String getter = (bool ? "is" : "get") + suffix;
                    String setter = "set" + suffix;
                    if (!kind.equals("setters") && !methods.contains(getter + "()")) {
                        blocks.add("public " + valueType + " " + getter + "() {\n    return " + variable + ";\n}");
                    }
                    if (!kind.equals("getters") && !isFinal(field) && !methods.contains(setter + "(" + valueType + ")")) {
                        blocks.add("public void " + setter + "(" + valueType + " " + variable + ") {\n    this."
                                + variable + " = " + variable + ";\n}");
                    }
                }
                if (blocks.isEmpty()) return message("Nothing to add: they already exist, or the fields are final.");
            }
            default -> {
                return message("Unknown choice.");
            }
        }

        // Indent one level deeper than the line that declares the class.
        int start = (int) positions.getStartPosition(unit, type);
        String declarationLine = code.substring(code.lastIndexOf('\n', start) + 1, start);
        String outer = declarationLine.substring(0, declarationLine.length() - declarationLine.stripLeading().length());
        String inner = outer + "    ";
        String text = blocks.stream()
                .map(block -> block.lines().map(line -> inner + line).collect(Collectors.joining("\n")))
                .collect(Collectors.joining("\n\n", "", "\n"));

        // Insert just above the closing brace of the class.
        int brace = end - 1;
        int lineStart = code.lastIndexOf('\n', brace) + 1;
        int at = lineStart;
        if (!code.substring(lineStart, brace).isBlank()) {
            at = brace;
            text = "\n" + text + outer;
        }
        String above = code.substring(0, at).replace("\r", "");
        if (!above.endsWith("\n\n") && !above.stripTrailing().endsWith("{")) text = "\n" + text;
        return "{\"at\":" + at + ",\"text\":" + json(text) + "}";
    }

    static boolean isFinal(VariableTree field) {
        return field.getModifiers().getFlags().contains(javax.lang.model.element.Modifier.FINAL);
    }

    static String message(String text) {
        return "{\"message\":" + json(text) + "}";
    }

    static String header(HttpExchange x, String name) {
        String value = x.getRequestHeaders().getFirst(name);
        return value == null ? "" : URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    // ---- Open and save, with the normal Windows windows ----

    /** Files the user picked in a window. Only these may be saved to without asking again. */
    static final Set<Path> chosenFiles = new HashSet<>();
    static String lastFolder;

    static synchronized String openFile() {
        Path file = chooseFile(false, "*.java");
        if (file == null) return "{\"cancelled\":true}";
        try {
            String text = Files.readString(file);
            if (text.startsWith("\uFEFF")) text = text.substring(1);
            chosenFiles.add(file);
            return fileResult(file, ",\"text\":" + json(text));
        } catch (CharacterCodingException e) {
            return message(file.getFileName() + " is not a UTF-8 text file");
        } catch (IOException e) {
            return message("Could not open " + file.getFileName());
        }
    }

    static synchronized String saveFile(String code, String current, String suggested, boolean ask) {
        Path file = current.isEmpty() ? null : Path.of(current);
        if (ask || file == null || !chosenFiles.contains(file)) {
            file = chooseFile(true, file != null ? file.getFileName().toString() : suggested);
        }
        if (file == null) return "{\"cancelled\":true}";
        try {
            Files.writeString(file, code);
            chosenFiles.add(file);
            return fileResult(file, "");
        } catch (IOException e) {
            return message("Could not save " + file.getFileName());
        }
    }

    static String fileResult(Path file, String more) {
        return "{\"path\":" + json(file.toString()) + ",\"name\":" + json(file.getFileName().toString()) + more + "}";
    }

    /** Shows the Open or Save window in front of the browser. Returns null if the user cancels. */
    static Path chooseFile(boolean saving, String name) {
        Frame owner = new Frame();
        try {
            owner.setUndecorated(true);
            owner.setAlwaysOnTop(true);
            owner.setLocationRelativeTo(null);
            owner.setVisible(true);
            owner.toFront();
            FileDialog dialog = new FileDialog(owner, saving ? "Save Java file" : "Open Java file",
                    saving ? FileDialog.SAVE : FileDialog.LOAD);
            if (lastFolder != null) dialog.setDirectory(lastFolder);
            dialog.setFile(name);
            dialog.setVisible(true);
            if (dialog.getFile() == null) return null;
            lastFolder = dialog.getDirectory();
            Path file = Path.of(dialog.getDirectory(), dialog.getFile());
            if (saving && !dialog.getFile().contains(".")) {
                file = Path.of(dialog.getDirectory(), dialog.getFile() + ".java");
                // The window only asked about replacing the name without ".java".
                if (Files.exists(file) && JOptionPane.showConfirmDialog(owner, file.getFileName() + " exists. Replace it?",
                        "Save Java file", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
                    return null;
                }
            }
            return file;
        } finally {
            owner.dispose();
        }
    }

    // ---- Autocomplete ----

    static final String MARK = "buzCursor";
    static final String[] KEYWORDS = ("abstract boolean break byte case catch char class continue default do double "
            + "else enum extends final finally float for if implements import instanceof int interface long new "
            + "package private protected public record return short static super switch this throw throws try var "
            + "void while").split(" ");

    /** Suggestions at a position in the code, as a JSON list. */
    static String complete(String code, int cursor) throws IOException {
        int start = cursor;
        while (start > 0 && Character.isJavaIdentifierPart(code.charAt(start - 1))) start--;
        String prefix = code.substring(start, cursor);
        String lineBefore = code.substring(code.lastIndexOf('\n', start - 1) + 1, start);
        Map<String, Suggestion> found = new LinkedHashMap<>();

        if (lineBefore.stripLeading().startsWith("import ")) {
            String typed = lineBefore.strip().substring(6).replace("static", "").strip();
            for (List<String> names : classes().values()) {
                for (String full : names) {
                    if (!full.startsWith(typed)) continue;
                    String part = full.substring(typed.length()).split("\\.")[0];
                    add(found, prefix, part, full.endsWith(typed + part) ? "class" : "package", "", part);
                }
            }
            return toJson(found);
        }

        // Put a marker name where the cursor is, so that the compiler can say what may go there.
        long open = lineBefore.chars().filter(c -> c == '(').count() - lineBefore.chars().filter(c -> c == ')').count();
        String rest = code.substring(cursor);
        int skip = 0;
        while (skip < rest.length() && Character.isJavaIdentifierPart(rest.charAt(skip))) skip++;
        rest = rest.substring(skip);
        boolean inside = open > 0 || rest.stripLeading().startsWith(";") || rest.stripLeading().startsWith(".");
        String patched = code.substring(0, start) + MARK
                + (inside ? ")".repeat(rest.stripLeading().startsWith(")") ? 0 : (int) Math.max(0, open))
                        + (open > 0 && !rest.stripLeading().startsWith(")") && !rest.stripLeading().startsWith(";") ? ";" : "")
                        : "();")
                + rest;

        String name = mainClass(patched);
        var file = new SimpleJavaFileObject(URI.create("string:///" + name.substring(name.lastIndexOf('.') + 1) + ".java"),
                JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return patched;
            }
        };
        JavacTask task = (JavacTask) ToolProvider.getSystemJavaCompiler()
                .getTask(null, null, d -> { }, List.of("-proc:none"), null, List.of(file));
        CompilationUnitTree unit = task.parse().iterator().next();
        task.analyze();
        Trees trees = Trees.instance(task);

        TreePath[] mark = new TreePath[1];
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitIdentifier(com.sun.source.tree.IdentifierTree node, Void unused) {
                if (node.getName().contentEquals(MARK)) mark[0] = getCurrentPath();
                return null;
            }

            @Override
            public Void visitMemberSelect(MemberSelectTree node, Void unused) {
                if (node.getIdentifier().contentEquals(MARK)) mark[0] = getCurrentPath();
                return super.visitMemberSelect(node, unused);
            }
        }.scan(unit, null);

        boolean afterDot = lineBefore.stripTrailing().endsWith(".");
        if (mark[0] != null) {
            Scope scope = trees.getScope(mark[0]);
            if (mark[0].getLeaf() instanceof MemberSelectTree select) {
                members(task, trees, scope, new TreePath(mark[0], select.getExpression()), prefix, found);
            } else {
                inScope(task, scope, prefix, found);
            }
        }
        if (!afterDot) {
            for (String word : KEYWORDS) add(found, prefix, word, "keyword", "", word);
            if (!prefix.isEmpty()) {
                for (var entry : classes().entrySet()) {
                    if (found.size() >= 200) break;
                    add(found, prefix, entry.getKey(), "class", entry.getValue().get(0), entry.getKey());
                }
            }
        }
        return toJson(found);
    }

    /** What can follow a dot: the members of a value, or the static members of a class. */
    static void members(JavacTask task, Trees trees, Scope scope, TreePath target, String prefix,
            Map<String, Suggestion> found) {
        TypeMirror type = trees.getTypeMirror(target);
        if (type == null) return;
        Element element = trees.getElement(target);
        boolean onClass = element != null && (element.getKind().isClass() || element.getKind().isInterface());
        if (type.getKind() == TypeKind.ARRAY) {
            add(found, prefix, "length", "field", "int", "length");
            add(found, prefix, "clone", "method", "", "clone()");
        }
        if (!(type instanceof DeclaredType declared) || !(declared.asElement() instanceof TypeElement owner)) return;
        for (Element member : task.getElements().getAllMembers(owner)) {
            boolean isStatic = member.getModifiers().contains(javax.lang.model.element.Modifier.STATIC);
            if (onClass != isStatic) continue;
            if (!trees.isAccessible(scope, member, declared)) continue;
            // Rarely wanted, and they would crowd the list.
            if (member.getSimpleName().toString().matches("wait|notify|notifyAll")) continue;
            describe(member, prefix, found);
        }
    }

    /** Names that can be used without a dot: variables, and the fields and methods of the class. */
    static void inScope(JavacTask task, Scope scope, String prefix, Map<String, Suggestion> found) {
        ExecutableElement method = scope.getEnclosingMethod();
        boolean inStatic = method != null && method.getModifiers().contains(javax.lang.model.element.Modifier.STATIC);
        for (Scope s = scope; s != null; s = s.getEnclosingScope()) {
            for (Element local : s.getLocalElements()) {
                if (local.getKind() == ElementKind.LOCAL_VARIABLE || local.getKind() == ElementKind.PARAMETER
                        || local.getKind() == ElementKind.BINDING_VARIABLE || local.getKind() == ElementKind.EXCEPTION_PARAMETER) {
                    describe(local, prefix, found);
                }
            }
        }
        for (TypeElement type = scope.getEnclosingClass(); type != null;
                type = type.getEnclosingElement() instanceof TypeElement outer ? outer : null) {
            for (Element member : task.getElements().getAllMembers(type)) {
                if (inStatic && !member.getModifiers().contains(javax.lang.model.element.Modifier.STATIC)) continue;
                // Leave out what every object inherits, such as wait and notify.
                if (member.getEnclosingElement().toString().equals("java.lang.Object")) continue;
                describe(member, prefix, found);
            }
        }
    }

    record Suggestion(String label, String kind, String detail, String insert) { }

    static void describe(Element element, String prefix, Map<String, Suggestion> found) {
        String name = element.getSimpleName().toString();
        if (name.startsWith("<") || name.equals(MARK) || name.equals("this") || name.equals("super")) return;
        if (element instanceof ExecutableElement method) {
            String parameters = method.getParameters().stream()
                    .map(p -> shortName(p.asType())
                            // The names inside Java's own classes are not known: arg0, arg1...
                            + (p.getSimpleName().toString().matches("arg\\d+") ? "" : " " + p.getSimpleName()))
                    .collect(Collectors.joining(", "));
            add(found, prefix, name, "method", "(" + parameters + ") : " + shortName(method.getReturnType()),
                    name + (method.getParameters().isEmpty() ? "()" : "($0)"));
        } else {
            add(found, prefix, name, element.getKind() == ElementKind.FIELD || element.getKind() == ElementKind.ENUM_CONSTANT
                    ? "field" : element.getKind().isClass() || element.getKind().isInterface() ? "class" : "variable",
                    shortName(element.asType()), name);
        }
    }

    /** java.util.List<java.lang.String> becomes List<String>. */
    static String shortName(TypeMirror type) {
        return type.toString().replaceAll("\\b[a-z_]\\w*\\.", "");
    }

    static void add(Map<String, Suggestion> found, String prefix, String label, String kind, String detail, String insert) {
        if (label.isEmpty() || !label.toLowerCase().startsWith(prefix.toLowerCase())) return;
        // The detail is part of the key, so that each version of a method is listed.
        found.putIfAbsent(label + detail, new Suggestion(label, kind, detail, insert));
    }

    static String toJson(Map<String, Suggestion> found) {
        return found.values().stream()
                .map(s -> "{\"label\":" + json(s.label()) + ",\"kind\":" + json(s.kind())
                        + ",\"detail\":" + json(s.detail()) + ",\"insert\":" + json(s.insert()) + "}")
                .collect(Collectors.joining(",", "[", "]"));
    }

    // ---- Is there a newer Buz? ----

    static String latestVersion;
    static long latestCheckedAt;

    /**
     * Compares this version with the newest release on GitHub. The answer is kept for six hours,
     * unless the user asks by clicking Update.
     */
    static synchronized String update(boolean force) {
        Properties release = new Properties();
        try (var reader = Files.newBufferedReader(Path.of("release.properties"))) {
            release.load(reader);
        } catch (IOException e) {
            return message("This copy of Buz does not know its version.");
        }
        String current = release.getProperty("version", "").strip();
        String repo = release.getProperty("repo", "").strip();
        if (!repo.matches("[\\w.-]+/[\\w.-]+")) return message("Update checks are not set up in this copy.");

        if (force || System.currentTimeMillis() - latestCheckedAt > 6 * 60 * 60 * 1000) {
            latestVersion = fetchLatest(System.getProperty("buz.updateUrl",
                    "https://api.github.com/repos/" + repo + "/releases/latest"));
            latestCheckedAt = System.currentTimeMillis();
        }
        if (latestVersion == null) return message("Could not check for updates.");
        return "{\"current\":" + json(current) + ",\"latest\":" + json(latestVersion)
                + ",\"available\":" + isNewer(latestVersion, current)
                + ",\"url\":" + json("https://github.com/" + repo + "/releases/latest") + "}";
    }

    /** Returns the newest release's version, or null if GitHub cannot be asked. */
    static String fetchLatest(String address) {
        try {
            var connection = (HttpURLConnection) URI.create(address).toURL().openConnection();
            connection.setRequestProperty("User-Agent", "Buz");
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            if (connection.getResponseCode() != 200) return null;
            try (InputStream in = connection.getInputStream()) {
                Matcher tag = Pattern.compile("\"tag_name\"\\s*:\\s*\"v?(\\d+(?:\\.\\d+)*)\"")
                        .matcher(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                return tag.find() ? tag.group(1) : null;
            }
        } catch (IOException e) {
            return null; // no internet, for example
        }
    }

    /** Compares versions number by number, so that 1.10 is newer than 1.9. */
    static boolean isNewer(String latest, String current) {
        String[] a = latest.split("\\."), b = current.split("\\.");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int x = i < a.length ? Integer.parseInt(a[i]) : 0;
            int y = i < b.length && b[i].matches("\\d+") ? Integer.parseInt(b[i]) : 0;
            if (x != y) return x > y;
        }
        return false;
    }

    static synchronized void input(String line) {
        if (current == null || !current.isAlive()) return;
        try {
            current.getOutputStream().write((line + "\n").getBytes(StandardCharsets.UTF_8));
            current.getOutputStream().flush();
        } catch (IOException e) {
            // The program ended before the input arrived.
        }
    }

    static synchronized void stop() {
        if (current != null) {
            current.descendants().forEach(ProcessHandle::destroyForcibly);
            current.destroyForcibly();
            current = null;
        }
    }

    static void write(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    static void finish(OutputStream out, int exitCode, long start) throws IOException {
        write(out, "\0" + exitCode + "," + (System.currentTimeMillis() - start));
    }

    static void delete(Path dir) {
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException e) {
            // Temp files that stay behind are harmless.
        }
    }
}
