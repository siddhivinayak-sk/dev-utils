package com.sk.devutils.poc;

import com.fasterxml.jackson.databind.JsonNode;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.WaitUntilState;
import com.sk.devutils.util.http.HttpModelJson;
import java.awt.BorderLayout;
import java.net.CookieHandler;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javafx.application.Platform;
import javafx.concurrent.Worker;
import javafx.embed.swing.JFXPanel;
import javafx.scene.Scene;
import javafx.scene.web.WebEngine;
import javafx.scene.web.WebView;
import javafx.stage.Stage;

public final class GatewayBrowserPoc {
    private static final int LOGIN_TIMEOUT_MS = 300_000;
    private final URI target;
    private final Path reportFile;
    private final CookieManager fxCookies = new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER);
    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(Duration.ofSeconds(15)).build();
    private final Map<String, Object> results = new LinkedHashMap<>();
    private final JTextArea output = new JTextArea(18, 85);
    private final JButton edgeButton = new JButton("Test Playwright / Edge");
    private final JButton fxButton = new JButton("Test JavaFX WebView");
    private final JButton cancelButton = new JButton("Cancel active test");
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final AtomicBoolean fxVerifying = new AtomicBoolean();
    private final List<Stage> popups = new ArrayList<>();
    private final List<WebEngine> fxEngines = new ArrayList<>();
    private JFrame fxWindow;
    private Path fxDataDirectory;
    private Timer fxTimeout;
    private boolean running;
    private boolean compare;
    private volatile boolean fxStarted;

    private GatewayBrowserPoc(URI target, Path reportFile, boolean compare) {
        if (!"https".equalsIgnoreCase(target.getScheme()) || target.getHost() == null ||
            target.getRawUserInfo() != null || target.getRawQuery() != null || target.getRawFragment() != null ||
            !target.getPath().endsWith("/.well-known/openid-configuration")) {
            throw new IllegalArgumentException("Use an HTTPS discovery URL without credentials, query or fragment.");
        }
        this.target = target;
        this.reportFile = reportFile.toAbsolutePath();
        this.compare = compare;
        CookieHandler.setDefault(fxCookies);
    }

    public static void main(String[] args) {
        if (args.length < 2) throw new IllegalArgumentException("Arguments: <HTTPS discovery URL> <sanitized report file> [compare]");
        var poc = new GatewayBrowserPoc(URI.create(args[0]), Path.of(args[1]), args.length > 2 && "compare".equals(args[2]));
        SwingUtilities.invokeLater(poc::show);
    }

    private void show() {
        output.setEditable(false);
        output.setLineWrap(true);
        var controls = new JPanel();
        controls.add(edgeButton);
        controls.add(fxButton);
        controls.add(cancelButton);
        var frame = new JFrame("Gateway browser comparison - no cookie values are logged");
        frame.add(new JLabel("Complete SSO/MFA yourself. Discovery and empty token/introspection probes only."), BorderLayout.NORTH);
        frame.add(new JScrollPane(output), BorderLayout.CENTER);
        frame.add(controls, BorderLayout.SOUTH);
        frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        frame.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowClosed(java.awt.event.WindowEvent event) {
                compare = false;
                cancelled.set(true);
                closeFx();
                if (fxStarted) Platform.exit();
            }
        });
        edgeButton.addActionListener(event -> startEdge());
        fxButton.addActionListener(event -> startFx());
        cancelButton.addActionListener(event -> {
            cancelled.set(true);
            compare = false;
            if (fxWindow != null) {
                record("javafx", Map.of("stage", "cancelled"));
                closeFx();
                if (!fxVerifying.get()) finish("javafx");
            }
        });
        cancelButton.setEnabled(false);
        frame.pack();
        frame.setLocationByPlatform(true);
        frame.setVisible(true);
        if (compare) startEdge();
    }

    private boolean begin() {
        if (running) return false;
        running = true;
        cancelled.set(false);
        edgeButton.setEnabled(false);
        fxButton.setEnabled(false);
        cancelButton.setEnabled(true);
        return true;
    }

    private void finish(String mode) {
        SwingUtilities.invokeLater(() -> {
            running = false;
            edgeButton.setEnabled(true);
            fxButton.setEnabled(true);
            cancelButton.setEnabled(false);
            if (compare && "playwright".equals(mode) && !cancelled.get()) {
                compare = false;
                startFx();
            }
        });
    }

    private void startEdge() {
        if (!begin()) return;
        record("playwright", Map.of("stage", "launching"));
        new Thread(() -> {
            String stage = "launch";
            try (Playwright playwright = Playwright.create(new Playwright.CreateOptions().setEnv(
                Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1", "DEBUG", "", "PWDEBUG", "")))) {
                try (Browser browser = playwright.chromium().launch(new BrowserType.LaunchOptions()
                    .setChannel("msedge").setHeadless(false));
                    BrowserContext context = browser.newContext()) {
                    Page page = context.newPage();
                    AtomicBoolean returned = new AtomicBoolean();
                    page.onResponse(response -> {
                        if (response.status() == 200 && isTarget(response.url())) returned.set(true);
                    });
                    stage = "navigation";
                    page.navigate(target.toString(), new Page.NavigateOptions()
                        .setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(30_000));
                    record("playwright", Map.of("stage", "waiting_for_login"));
                    stage = "login";
                    page.waitForCondition(() -> cancelled.get() || returned.get(),
                        new Page.WaitForConditionOptions().setTimeout(LOGIN_TIMEOUT_MS));
                    if (cancelled.get()) {
                        record("playwright", Map.of("stage", "cancelled"));
                    } else {
                        stage = "cookie_extraction";
                        var cookies = context.cookies(target.toString()).stream().filter(c -> gatewayCookie(c.name)).toList();
                        String header = String.join("; ", cookies.stream().map(c -> c.name + "=" + c.value).toList());
                        List<Map<String, Object>> metadata = cookies.stream().map(c -> cookieInfo(c.name, c.httpOnly, c.secure)).toList();
                        stage = "native_http_verification";
                        record("playwright", verify(header, metadata));
                    }
                }
            } catch (Exception failure) {
                record("playwright", Map.of("stage", cancelled.get() ? "cancelled" : stage,
                    "errorType", failure.getClass().getSimpleName(), "success", false));
            } finally {
                finish("playwright");
            }
        }, "gateway-poc-playwright").start();
    }

    private void startFx() {
        if (!begin()) return;
        fxCookies.getCookieStore().removeAll();
        fxVerifying.set(false);
        record("javafx", Map.of("stage", "launching"));
        try {
            Files.createDirectories(reportFile.getParent());
            fxDataDirectory = Files.createTempDirectory(reportFile.getParent(), "javafx-profile-");
            JFXPanel bridge = new JFXPanel();
            fxStarted = true;
            Platform.setImplicitExit(false);
            fxWindow = new JFrame("JavaFX WebView - complete SSO/MFA here");
            fxWindow.add(bridge);
            fxWindow.setSize(1050, 800);
            fxWindow.setLocationByPlatform(true);
            fxWindow.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
            fxWindow.addWindowListener(new java.awt.event.WindowAdapter() {
                @Override public void windowClosing(java.awt.event.WindowEvent event) { cancelButton.doClick(); }
            });
            fxWindow.setVisible(true);
            fxTimeout = new Timer(LOGIN_TIMEOUT_MS, event -> {
                cancelled.set(true);
                record("javafx", Map.of("stage", "login_timeout", "success", false));
                closeFx();
                if (!fxVerifying.get()) finish("javafx");
            });
            fxTimeout.setRepeats(false);
            fxTimeout.start();
            Platform.runLater(() -> {
                try {
                    WebView view = new WebView();
                    configureFx(view.getEngine());
                    bridge.setScene(new Scene(view));
                    record("javafx", Map.of("stage", "waiting_for_login"));
                    view.getEngine().load(target.toString());
                } catch (Exception | LinkageError failure) {
                    record("javafx", Map.of("stage", "engine", "errorType", failure.getClass().getSimpleName(), "success", false));
                    SwingUtilities.invokeLater(() -> { closeFx(); finish("javafx"); });
                }
            });
        } catch (Exception | LinkageError failure) {
            record("javafx", Map.of("stage", "launch", "errorType", failure.getClass().getSimpleName(), "success", false));
            closeFx();
            finish("javafx");
        }
    }

    private void configureFx(WebEngine engine) {
        fxEngines.add(engine);
        engine.setUserDataDirectory(fxDataDirectory.toFile());
        engine.setJavaScriptEnabled(true);
        engine.setCreatePopupHandler(features -> {
            WebView popup = new WebView();
            configureFx(popup.getEngine());
            Stage stage = new Stage();
            stage.setScene(new Scene(popup, 900, 750));
            popups.add(stage);
            stage.show();
            return popup.getEngine();
        });
        engine.getLoadWorker().stateProperty().addListener((observable, old, state) -> {
            if (state == Worker.State.FAILED) {
                Throwable failure = engine.getLoadWorker().getException();
                record("javafx", Map.of("stage", "page_load_failed",
                    "errorType", failure == null ? "unknown" : failure.getClass().getSimpleName(), "success", false));
            }
            if (state == Worker.State.SUCCEEDED && isTarget(engine.getLocation()) && fxVerifying.compareAndSet(false, true)) {
                new Thread(() -> {
                    try {
                        var cookies = fxCookies.getCookieStore().get(target).stream()
                            .filter(c -> gatewayCookie(c.getName()) && !c.hasExpired() && pathMatches(c.getPath())).toList();
                        String header = String.join("; ", cookies.stream().map(c -> c.getName() + "=" + c.getValue()).toList());
                        List<Map<String, Object>> metadata = cookies.stream().map(c -> cookieInfo(c.getName(), c.isHttpOnly(), c.getSecure())).toList();
                        Map<String, Object> result = verify(header, metadata);
                        if (!cancelled.get()) record("javafx", result);
                    } catch (Exception failure) {
                        if (!cancelled.get()) record("javafx", Map.of("stage", "native_http_verification",
                            "errorType", failure.getClass().getSimpleName(), "success", false));
                    } finally {
                        SwingUtilities.invokeLater(() -> { closeFx(); finish("javafx"); });
                    }
                }, "gateway-poc-javafx-verify").start();
            }
        });
    }

    private boolean pathMatches(String path) {
        if (path == null || path.isEmpty()) return true;
        String request = target.getRawPath();
        return request.equals(path) || request.startsWith(path) && (path.endsWith("/") || request.charAt(path.length()) == '/');
    }

    private boolean isTarget(String location) {
        try {
            URI uri = URI.create(location);
            return sameOrigin(uri) && target.getRawPath().equals(uri.getRawPath());
        } catch (IllegalArgumentException invalidLocation) {
            return false;
        }
    }

    private boolean sameOrigin(URI uri) {
        return "https".equalsIgnoreCase(uri.getScheme()) && target.getHost().equalsIgnoreCase(uri.getHost()) &&
            (target.getPort() == -1 ? 443 : target.getPort()) == (uri.getPort() == -1 ? 443 : uri.getPort()) &&
            uri.getRawUserInfo() == null;
    }

    private static boolean gatewayCookie(String name) {
        return name.equals("_oauth2_proxy") || name.matches("_oauth2_proxy_[0-9]+");
    }

    private static Map<String, Object> cookieInfo(String name, boolean httpOnly, boolean secure) {
        return Map.of("name", name, "httpOnly", httpOnly, "secure", secure);
    }

    private HttpResponse<String> send(URI uri, String method, String cookies) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(25)).header("Accept", "application/json");
        if (!cookies.isEmpty()) request.header("Cookie", cookies);
        if ("POST".equals(method)) {
            request.header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.noBody());
        } else request.GET();
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private Map<String, Object> verify(String cookies, List<Map<String, Object>> metadata) throws Exception {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("stage", "complete");
        result.put("cookieMetadata", metadata);
        int discoveryWithout = send(target, "GET", "").statusCode();
        result.put("discoveryWithoutCookies", discoveryWithout);
        if (cookies.isEmpty()) {
            result.put("success", false);
            result.put("reason", "No gateway session cookies were obtained.");
            return result;
        }
        var discovery = send(target, "GET", cookies);
        result.put("discoveryWithCookies", discovery.statusCode());
        if (discovery.statusCode() != 200 || !isJson(discovery)) {
            result.put("success", false);
            result.put("reason", "The Java HTTP client did not receive discovery JSON.");
            return result;
        }
        JsonNode document = HttpModelJson.INSTANCE.getMapper().readTree(discovery.body());
        boolean success = isRedirect(discoveryWithout);
        for (String endpoint : List.of("token_endpoint", "introspection_endpoint")) {
            JsonNode value = document.get(endpoint);
            if (value == null || !value.isTextual() || !sameOrigin(URI.create(value.asText()))) {
                result.put(endpoint, Map.of("skipped", "Missing or outside the explicitly configured origin"));
                success = false;
                continue;
            }
            URI uri = URI.create(value.asText());
            var without = send(uri, "POST", "");
            var with = send(uri, "POST", cookies);
            String error = "";
            if (isJson(with)) {
                JsonNode body = HttpModelJson.INSTANCE.getMapper().readTree(with.body());
                JsonNode code = body == null ? null : body.get("error");
                if (code != null && code.isTextual() && code.asText().matches("[a-z_]{1,60}")) error = code.asText();
            }
            result.put(endpoint, Map.of("withoutCookies", without.statusCode(), "withCookies", with.statusCode(), "oauthError", error));
            success &= isRedirect(without.statusCode()) &&
                (with.statusCode() == 400 || with.statusCode() == 401) && !error.isEmpty();
        }
        result.put("success", success);
        result.put("scope", "Gateway access only; no OAuth credentials or tokens were supplied.");
        return result;
    }

    private boolean isJson(HttpResponse<?> response) {
        return response.headers().firstValue("Content-Type").orElse("").toLowerCase(java.util.Locale.ROOT).contains("application/json");
    }

    private boolean isRedirect(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    private synchronized void record(String mode, Map<String, Object> result) {
        results.put(mode, result);
        try {
            Files.createDirectories(reportFile.getParent());
            var report = Map.of("updatedAt", Instant.now().toString(), "results", new LinkedHashMap<>(results),
                "temporaryFxDirectory", fxDataDirectory == null ? "" : fxDataDirectory.getFileName().toString());
            String json = HttpModelJson.INSTANCE.getMapper().writerWithDefaultPrettyPrinter().writeValueAsString(report);
            Files.writeString(reportFile, json);
            SwingUtilities.invokeLater(() -> output.setText(json));
        } catch (java.io.IOException failure) {
            SwingUtilities.invokeLater(() -> output.setText("Sanitized report could not be written: " + failure.getClass().getSimpleName()));
            throw new java.io.UncheckedIOException(failure);
        }
    }

    private void closeFx() {
        if (fxTimeout != null) fxTimeout.stop();
        if (fxWindow != null) {
            fxWindow.dispose();
            fxWindow = null;
        }
        if (fxStarted) Platform.runLater(() -> {
            fxEngines.forEach(engine -> { engine.getLoadWorker().cancel(); engine.load(null); });
            fxEngines.clear();
            popups.forEach(Stage::close);
            popups.clear();
            fxCookies.getCookieStore().removeAll();
        });
    }
}
