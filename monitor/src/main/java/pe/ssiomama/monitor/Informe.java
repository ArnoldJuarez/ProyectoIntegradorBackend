package pe.ssiomama.monitor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import pe.ssiomama.monitor.Chequeo.Estado;

/**
 * Lo que deja escrito cada ronda.
 *
 * <ul>
 *   <li>{@code historial.csv}: una fila por comprobación y ronda. Es la serie
 *       temporal: de aquí sale la disponibilidad y se abre en Excel.
 *   <li>{@code informe.html}: la última ronda y la disponibilidad acumulada por
 *       comprobación, con enlace a la captura de cada fallo.
 * </ul>
 */
final class Informe {

    private static final DateTimeFormatter FECHA =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());
    private static final String CABECERA_CSV = "fecha;comprobacion;estado;ms;detalle;captura";

    private final Path carpeta;

    Informe(Path carpeta) {
        this.carpeta = carpeta;
    }

    Path historial() {
        return carpeta.resolve("historial.csv");
    }

    Path html() {
        return carpeta.resolve("informe.html");
    }

    void guardar(Configuracion cfg, List<Chequeo> ronda) throws IOException {
        Files.createDirectories(carpeta);
        anadirAlHistorial(ronda);
        Files.writeString(html(), html(cfg, ronda, disponibilidad()), StandardCharsets.UTF_8);
    }

    /** La ronda por consola, en una tabla que se lee de un vistazo. */
    static void imprimir(List<Chequeo> ronda) {
        System.out.println();
        System.out.printf("%-42s %-8s %8s  %s%n", "Comprobación", "Estado", "ms", "Detalle");
        System.out.println("-".repeat(110));
        for (Chequeo c : ronda) {
            System.out.printf("%-42s %-8s %8s  %s%n",
                    c.nombre(), c.estado(), c.milisegundos() == 0 ? "-" : c.milisegundos(), c.detalle());
        }
        long fallos = ronda.stream().filter(c -> c.estado() == Estado.FALLO).count();
        System.out.println("-".repeat(110));
        System.out.println(fallos == 0 ? "Todo en orden." : fallos + " comprobaciones fallaron.");
    }

    // ── Historial ─────────────────────────────────────────────────

    private void anadirAlHistorial(List<Chequeo> ronda) throws IOException {
        StringBuilder filas = new StringBuilder();
        if (!Files.exists(historial())) {
            filas.append(CABECERA_CSV).append('\n');
        }
        for (Chequeo c : ronda) {
            filas.append(FECHA.format(c.cuando())).append(';')
                    .append(csv(c.nombre())).append(';')
                    .append(c.estado()).append(';')
                    .append(c.milisegundos()).append(';')
                    .append(csv(c.detalle())).append(';')
                    .append(c.captura() == null ? "" : c.captura()).append('\n');
        }
        Files.writeString(historial(), filas, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    /** Por comprobación: [disponibles, medidas, suma de ms]. Las omitidas no cuentan. */
    private Map<String, long[]> disponibilidad() throws IOException {
        Map<String, long[]> porNombre = new LinkedHashMap<>();
        for (String linea : Files.readAllLines(historial(), StandardCharsets.UTF_8)) {
            String[] campos = linea.split(";", -1);
            if (campos.length < 4 || campos[0].equals("fecha")) {
                continue;
            }
            Estado estado;
            try {
                estado = Estado.valueOf(campos[2]);
            } catch (IllegalArgumentException e) {
                continue;
            }
            if (estado == Estado.OMITIDO) {
                continue;
            }
            long[] cuenta = porNombre.computeIfAbsent(campos[1], k -> new long[3]);
            cuenta[1]++;
            if (estado.disponible()) {
                cuenta[0]++;
                cuenta[2] += Long.parseLong(campos[3]);
            }
        }
        return porNombre;
    }

    // ── HTML ──────────────────────────────────────────────────────

    private static String html(Configuracion cfg, List<Chequeo> ronda, Map<String, long[]> disponibilidad) {
        long fallos = ronda.stream().filter(c -> c.estado() == Estado.FALLO).count();
        StringBuilder h = new StringBuilder("""
                <!doctype html><html lang="es"><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width,initial-scale=1">
                <title>Monitor Ssiomama</title>
                <style>
                  body{font-family:system-ui,Segoe UI,Arial,sans-serif;margin:0;background:#0b0710;color:#f6f2fb}
                  main{max-width:1100px;margin:0 auto;padding:28px 20px}
                  h1{margin:0 0 4px;font-size:24px} h2{margin:32px 0 10px;font-size:18px}
                  p.meta{margin:0;color:#b9afc8;font-size:14px}
                  .resumen{display:inline-block;margin-top:14px;padding:8px 14px;border-radius:8px;font-weight:600}
                  .bien{background:rgb(62 230 160/.13);color:#3ee6a0}.mal{background:rgb(255 61 154/.14);color:#ff3d9a}
                  table{width:100%;border-collapse:collapse;font-size:14px;background:#161020;border-radius:10px;overflow:hidden}
                  th,td{text-align:left;padding:10px 12px;border-bottom:1px solid #271e36;vertical-align:top}
                  th{color:#b9afc8;font-weight:500} td.num{text-align:right;font-variant-numeric:tabular-nums}
                  .e{display:inline-block;padding:2px 8px;border-radius:999px;font-size:12px;font-weight:600}
                  .OK{background:rgb(62 230 160/.13);color:#3ee6a0}.LENTO{background:rgb(255 196 61/.15);color:#ffc43d}
                  .FALLO{background:rgb(255 61 154/.14);color:#ff3d9a}.OMITIDO{background:#271e36;color:#81778f}
                  a{color:#ff3d9a}
                </style></head><body><main>
                <h1>Monitor de Ssiomama</h1>
                """);
        h.append("<p class=\"meta\">Última ronda: ").append(FECHA.format(Instant.now()))
                .append(" · web ").append(esc(cfg.web())).append(" · API ").append(esc(cfg.api()))
                .append(" · umbral de lentitud ").append(cfg.umbralMs()).append(" ms</p>");
        h.append("<div class=\"resumen ").append(fallos == 0 ? "bien\">Todo en orden" : "mal\">" + fallos
                + (fallos == 1 ? " comprobación falló" : " comprobaciones fallaron")).append("</div>");

        h.append("<h2>Última ronda</h2><table><thead><tr><th>Comprobación</th><th>Estado</th>"
                + "<th class=\"num\">ms</th><th>Detalle</th></tr></thead><tbody>");
        for (Chequeo c : ronda) {
            h.append("<tr><td>").append(esc(c.nombre())).append("</td><td><span class=\"e ")
                    .append(c.estado()).append("\">").append(c.estado()).append("</span></td><td class=\"num\">")
                    .append(c.milisegundos() == 0 ? "—" : c.milisegundos()).append("</td><td>")
                    .append(esc(c.detalle()));
            if (c.captura() != null) {
                h.append(" · <a href=\"").append(esc(c.captura())).append("\">captura</a>");
            }
            h.append("</td></tr>");
        }
        h.append("</tbody></table>");

        h.append("<h2>Disponibilidad acumulada</h2><table><thead><tr><th>Comprobación</th>"
                + "<th class=\"num\">Disponible</th><th class=\"num\">Rondas</th><th class=\"num\">ms medio</th>"
                + "</tr></thead><tbody>");
        for (var e : disponibilidad.entrySet()) {
            long[] c = e.getValue();
            double pct = c[1] == 0 ? 0 : 100.0 * c[0] / c[1];
            h.append("<tr><td>").append(esc(e.getKey())).append("</td><td class=\"num\">")
                    .append(String.format("%.1f %%", pct)).append("</td><td class=\"num\">").append(c[1])
                    .append("</td><td class=\"num\">").append(c[0] == 0 ? "—" : c[2] / c[0]).append("</td></tr>");
        }
        h.append("</tbody></table><p class=\"meta\" style=\"margin-top:16px\">El detalle de cada ronda está en "
                + "historial.csv (se abre con Excel).</p></main></body></html>");
        return h.toString();
    }

    /** Un texto que no rompa el CSV: sin separadores ni saltos de línea. */
    private static String csv(String s) {
        return s == null ? "" : s.replace(';', ',').replaceAll("[\\r\\n]+", " ");
    }

    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
