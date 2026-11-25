package pe.ssiomama.monitor;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import org.openqa.selenium.By;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.TakesScreenshot;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.logging.LogEntry;
import org.openqa.selenium.logging.LogType;
import org.openqa.selenium.logging.LoggingPreferences;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.WebDriverWait;
import pe.ssiomama.monitor.Chequeo.Estado;

/**
 * Una ronda del monitor: recorre la web como lo haría una persona y apunta qué
 * funcionó, qué tardó y qué falló.
 *
 * <h2>Qué se comprueba</h2>
 *
 * <ol>
 *   <li>La API pública responde (sin navegador, con HTTP).
 *   <li>La API privada <b>sigue cerrada</b>: sin sesión, {@code /api/pedidos}
 *       tiene que contestar 401. Si un día contesta 200, alguien abrió por
 *       error los datos de los clientes, y eso es lo primero que hay que saber.
 *   <li>La portada pinta su titular.
 *   <li>La agenda carga las noches desde el backend.
 *   <li>La ficha de la primera noche se abre.
 *   <li>Con credenciales: el login del panel, el resumen y la lista de pedidos.
 *   <li>La consola del navegador no tiene errores.
 * </ol>
 *
 * <p>Cada comprobación mide el tiempo <b>hasta que el contenido se ve</b>, no
 * hasta que llega el HTML: una página que carga en 200 ms y tarda 6 s en pedir
 * los datos es una página lenta para quien la usa.
 *
 * <p>Si una falla, se guarda una captura de pantalla con lo que se veía en ese
 * momento: es lo que ahorra media hora de «a mí me funciona».
 */
final class Recorrido {

    private static final DateTimeFormatter SELLO =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault());

    /** Lo que se espera a que aparezca un elemento antes de darlo por fallido. */
    private static final Duration ESPERA = Duration.ofSeconds(15);

    private final Configuracion cfg;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final List<Chequeo> resultados = new ArrayList<>();
    private final List<String> erroresDeConsola = new ArrayList<>();

    private WebDriver navegador;

    Recorrido(Configuracion cfg) {
        this.cfg = cfg;
    }

    /** Hace la ronda entera y devuelve los resultados. Nunca lanza: un fallo es un resultado. */
    List<Chequeo> ejecutar() {
        medir("La API pública responde", this::apiPublica);
        medir("La API privada rechaza sin sesión (401)", this::apiCerrada);

        try {
            navegador = abrirNavegador();
        } catch (RuntimeException e) {
            resultados.add(new Chequeo(Instant.now(), "Abrir Chrome", Estado.FALLO, 0,
                    "No se pudo abrir Chrome: " + resumen(e), null));
            return resultados;
        }

        try {
            medir("La portada carga", this::portada);
            medir("La agenda muestra las noches", this::agenda);
            medir("La ficha de una noche se abre", this::fichaDeNoche);
            if (cfg.conSesion()) {
                medir("El login del panel funciona", this::login);
                medir("El resumen del panel carga", this::resumenDelPanel);
                medir("La lista de pedidos carga", this::pedidos);
            } else {
                omitir("El login del panel funciona", "Faltan MONITOR_EMAIL y MONITOR_CLAVE");
                omitir("El resumen del panel carga", "Sin sesión");
                omitir("La lista de pedidos carga", "Sin sesión");
            }
            consola();
        } finally {
            navegador.quit();
        }
        return resultados;
    }

    // ── Las comprobaciones ────────────────────────────────────────

    private String apiPublica() throws Exception {
        HttpResponse<String> r = get(cfg.api() + "/api/publico/agenda");
        if (r.statusCode() != 200) {
            throw new IllegalStateException("El backend respondió " + r.statusCode() + " en /api/publico/agenda");
        }
        return "200 · " + r.body().length() + " bytes";
    }

    private String apiCerrada() throws Exception {
        HttpResponse<String> r = get(cfg.api() + "/api/pedidos");
        if (r.statusCode() != 401) {
            throw new IllegalStateException(
                    "/api/pedidos sin sesión respondió " + r.statusCode() + " (se esperaba 401): revisar SecurityConfig");
        }
        return "401 sin sesión, como debe";
    }

    private String portada() {
        navegador.get(cfg.web() + "/");
        WebElement titular = esperar().until(ExpectedConditions.visibilityOfElementLocated(By.tagName("h1")));
        recogerConsola();
        return "«" + titular.getText().replaceAll("\\s+", " ").trim() + "» · título de la pestaña: "
                + navegador.getTitle();
    }

    private String agenda() {
        navegador.get(cfg.web() + "/agenda");
        // O hay noches, o el aviso de que no las hay. Lo que no vale es quedarse
        // en «Cargando…» o enseñar el aviso de error del backend.
        esperar().until(ExpectedConditions.or(
                ExpectedConditions.presenceOfElementLocated(By.cssSelector("a.fila-noche")),
                ExpectedConditions.textToBePresentInElementLocated(By.cssSelector("p.aviso"), "No hay fechas")));
        int noches = navegador.findElements(By.cssSelector("a.fila-noche")).size();
        recogerConsola();
        return noches == 0 ? "La agenda carga, sin noches anunciadas" : noches + " noches anunciadas";
    }

    private String fichaDeNoche() {
        List<WebElement> noches = navegador.findElements(By.cssSelector("a.fila-noche"));
        if (noches.isEmpty()) {
            throw new Omitido("No hay ninguna noche publicada que abrir");
        }
        String destino = noches.getFirst().getAttribute("href");
        noches.getFirst().click();
        WebElement nombre = esperar().until(
                ExpectedConditions.visibilityOfElementLocated(By.cssSelector("h1.hero__nombre")));
        recogerConsola();
        return "«" + nombre.getText().trim() + "» · " + destino;
    }

    private String login() {
        navegador.get(cfg.web() + "/panel");
        WebElement correo = esperar().until(
                ExpectedConditions.visibilityOfElementLocated(By.cssSelector(".login input[type=email]")));
        correo.clear();
        correo.sendKeys(cfg.email());
        WebElement clave = navegador.findElement(By.cssSelector(".login input[type=password]"));
        clave.clear();
        clave.sendKeys(cfg.clave());
        navegador.findElement(By.cssSelector(".login button[type=submit]")).click();

        // O entra (aparece el menú lateral), o el login dice por qué no.
        esperar().until(ExpectedConditions.or(
                ExpectedConditions.visibilityOfElementLocated(By.cssSelector("aside.lateral")),
                ExpectedConditions.visibilityOfElementLocated(By.cssSelector(".login__error"))));
        List<WebElement> error = navegador.findElements(By.cssSelector(".login__error"));
        if (!error.isEmpty() && error.getFirst().isDisplayed()) {
            throw new IllegalStateException("El login rechazó la cuenta: " + error.getFirst().getText());
        }
        return "Sesión abierta como " + cfg.email();
    }

    private String resumenDelPanel() {
        navegador.get(cfg.web() + "/panel");
        esperar().until(ExpectedConditions.textToBePresentInElementLocated(By.cssSelector(".cabecera h2"), "Resumen"));
        esperar().until(ExpectedConditions.visibilityOfElementLocated(By.cssSelector(".tarjetas")));
        int tarjetas = navegador.findElements(By.cssSelector(".tarjetas > *")).size();
        recogerConsola();
        return tarjetas + " tarjetas de resumen";
    }

    private String pedidos() {
        navegador.get(cfg.web() + "/panel/pedidos");
        esperar().until(ExpectedConditions.or(
                ExpectedConditions.presenceOfElementLocated(By.cssSelector("table.tabla tbody tr")),
                ExpectedConditions.textToBePresentInElementLocated(By.cssSelector("p.aviso"), "Todavía no hay pedidos")));
        int filas = navegador.findElements(By.cssSelector("table.tabla tbody tr")).size();
        recogerConsola();
        return filas + " pedidos en la lista";
    }

    /** No se mide: resume lo que la consola fue soltando en toda la ronda. */
    private void consola() {
        recogerConsola();
        if (erroresDeConsola.isEmpty()) {
            resultados.add(new Chequeo(Instant.now(), "La consola del navegador está limpia", Estado.OK, 0,
                    "Sin errores en ninguna página", null));
        } else {
            resultados.add(new Chequeo(Instant.now(), "La consola del navegador está limpia", Estado.FALLO, 0,
                    erroresDeConsola.size() + " errores; el primero: " + erroresDeConsola.getFirst(), null));
        }
    }

    // ── Piezas ────────────────────────────────────────────────────

    @FunctionalInterface
    private interface Paso {
        String hacer() throws Exception;
    }

    /** Una comprobación que no se puede hacer por falta de datos, no porque algo falle. */
    private static final class Omitido extends RuntimeException {
        Omitido(String motivo) {
            super(motivo);
        }
    }

    private void medir(String nombre, Paso paso) {
        Instant inicio = Instant.now();
        long t0 = System.nanoTime();
        try {
            String detalle = paso.hacer();
            long ms = (System.nanoTime() - t0) / 1_000_000;
            Estado estado = ms > cfg.umbralMs() ? Estado.LENTO : Estado.OK;
            resultados.add(new Chequeo(inicio, nombre, estado, ms,
                    estado == Estado.LENTO ? detalle + " (más de " + cfg.umbralMs() + " ms)" : detalle, null));
        } catch (Omitido o) {
            resultados.add(new Chequeo(inicio, nombre, Estado.OMITIDO, 0, o.getMessage(), null));
        } catch (Exception | AssertionError e) {
            long ms = (System.nanoTime() - t0) / 1_000_000;
            resultados.add(new Chequeo(inicio, nombre, Estado.FALLO, ms, resumen(e), capturar(nombre)));
        }
    }

    private void omitir(String nombre, String motivo) {
        resultados.add(new Chequeo(Instant.now(), nombre, Estado.OMITIDO, 0, motivo, null));
    }

    private WebDriverWait esperar() {
        return new WebDriverWait(navegador, ESPERA);
    }

    private HttpResponse<String> get(String url) throws IOException, InterruptedException {
        HttpRequest pedido = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "application/json")
                .GET()
                .build();
        return http.send(pedido, HttpResponse.BodyHandlers.ofString());
    }

    private WebDriver abrirNavegador() {
        ChromeOptions opciones = new ChromeOptions();
        if (!cfg.visible()) {
            opciones.addArguments("--headless=new");
        }
        opciones.addArguments("--window-size=1366,900", "--no-first-run", "--disable-search-engine-choice-screen");
        // Lo que escribe la página en su consola: se lee al final de cada paso.
        LoggingPreferences registros = new LoggingPreferences();
        registros.enable(LogType.BROWSER, Level.ALL);
        opciones.setCapability("goog:loggingPrefs", registros);

        ChromeDriver chrome = new ChromeDriver(opciones);
        chrome.manage().timeouts().pageLoadTimeout(Duration.ofSeconds(30));
        return chrome;
    }

    /**
     * Apunta los errores graves de la consola.
     *
     * <p>Se ignora el 401 de {@code /api/auth/yo}: es como el frontend pregunta
     * si hay sesión, y sin sesión la respuesta correcta es justo esa.
     */
    private void recogerConsola() {
        try {
            for (LogEntry e : navegador.manage().logs().get(LogType.BROWSER)) {
                if (e.getLevel().intValue() >= Level.SEVERE.intValue() && !e.getMessage().contains("/api/auth/yo")) {
                    erroresDeConsola.add(e.getMessage());
                }
            }
        } catch (RuntimeException ignorada) {
            // Un driver que no expone los registros no debe tumbar la ronda.
        }
    }

    /** Guarda lo que se veía al fallar. Devuelve la ruta relativa a la carpeta de informes, o nulo. */
    private String capturar(String nombre) {
        if (navegador == null) {
            return null;
        }
        try {
            Path temporal = ((TakesScreenshot) navegador).getScreenshotAs(OutputType.FILE).toPath();
            String archivo = "capturas/" + SELLO.format(Instant.now()) + "-"
                    + nombre.toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "") + ".png";
            Path destino = cfg.carpeta().resolve(archivo);
            Files.createDirectories(destino.getParent());
            Files.copy(temporal, destino, StandardCopyOption.REPLACE_EXISTING);
            return archivo;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** La primera línea del error, sin la traza de Selenium que ocupa media pantalla. */
    private static String resumen(Throwable e) {
        String mensaje = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        String primera = mensaje.lines().findFirst().orElse(mensaje).trim();
        if (e instanceof org.openqa.selenium.TimeoutException) {
            primera = "No apareció a tiempo: " + primera.replaceFirst("^Expected condition failed: ", "");
        } else if (e instanceof java.net.ConnectException) {
            primera = "No se pudo conectar: el servidor parece apagado";
        }
        return primera.length() > 240 ? primera.substring(0, 240) + "…" : primera;
    }
}
