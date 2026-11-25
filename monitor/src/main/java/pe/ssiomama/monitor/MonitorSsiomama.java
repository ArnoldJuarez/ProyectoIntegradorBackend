package pe.ssiomama.monitor;

import java.io.IOException;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import pe.ssiomama.monitor.Chequeo.Estado;

/**
 * Punto de entrada del monitor.
 *
 * <pre>
 *   Una ronda y termina (código de salida 1 si algo falló):
 *     ..\mvnw.cmd -q compile exec:java
 *
 *   Cada 5 minutos, hasta Ctrl+C:
 *     ..\mvnw.cmd -q compile exec:java -Dexec.args="--cada=5"
 *
 *   Viendo el navegador:
 *     ..\mvnw.cmd -q compile exec:java -Dexec.args="--visible"
 * </pre>
 *
 * <p>Opciones ({@code --nombre=valor}, o su variable de entorno):
 * {@code --web} (MONITOR_WEB), {@code --api} (MONITOR_API), {@code --cada}
 * minutos (MONITOR_CADA_MINUTOS), {@code --umbral} ms (MONITOR_UMBRAL_MS),
 * {@code --informes} carpeta (MONITOR_INFORMES) y {@code --visible}. La cuenta
 * del panel, solo por entorno: MONITOR_EMAIL y MONITOR_CLAVE.
 */
public final class MonitorSsiomama {

    private MonitorSsiomama() {}

    public static void main(String[] args) throws InterruptedException {
        // Selenium avisa por consola de cada versión de CDP que no conoce: ruido
        // que tapa la tabla de resultados.
        Logger.getLogger("org.openqa.selenium").setLevel(Level.SEVERE);

        Configuracion cfg = Configuracion.desde(args);
        Informe informe = new Informe(cfg.carpeta());

        System.out.println("Monitor de Ssiomama · web " + cfg.web() + " · API " + cfg.api()
                + (cfg.conSesion() ? " · con sesión de panel" : " · sin sesión (faltan MONITOR_EMAIL y MONITOR_CLAVE)")
                + (cfg.cadaMinutos() > 0 ? " · cada " + cfg.cadaMinutos() + " min" : " · una ronda"));

        boolean huboFallos;
        do {
            List<Chequeo> ronda = new Recorrido(cfg).ejecutar();
            Informe.imprimir(ronda);
            try {
                informe.guardar(cfg, ronda);
                System.out.println("Informe: " + informe.html().toAbsolutePath());
            } catch (IOException e) {
                System.err.println("No se pudo escribir el informe: " + e.getMessage());
            }
            huboFallos = ronda.stream().anyMatch(c -> c.estado() == Estado.FALLO);

            if (cfg.cadaMinutos() > 0) {
                Thread.sleep(cfg.cadaMinutos() * 60_000L);
            }
        } while (cfg.cadaMinutos() > 0);

        // Con una sola ronda, el código de salida dice si todo fue bien: así se
        // puede colgar del Programador de tareas de Windows o de un CI.
        System.exit(huboFallos ? 1 : 0);
    }
}
