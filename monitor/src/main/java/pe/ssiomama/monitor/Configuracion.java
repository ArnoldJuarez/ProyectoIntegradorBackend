package pe.ssiomama.monitor;

import java.nio.file.Path;

/**
 * Lo que necesita el monitor para arrancar.
 *
 * <p>Se lee de argumentos ({@code --web=...}) y, si faltan, de variables de
 * entorno ({@code MONITOR_WEB}). Las credenciales del panel van <b>solo</b> por
 * entorno: un argumento queda en el historial de la consola y en la lista de
 * procesos, a la vista de cualquiera.
 *
 * @param web la web pública (el Vite en desarrollo)
 * @param api el backend
 * @param email cuenta del panel para las comprobaciones con sesión; nula = se omiten
 * @param clave su contraseña
 * @param cadaMinutos cada cuánto repetir; 0 = una sola ronda
 * @param visible abrir Chrome con ventana en vez de en segundo plano
 * @param umbralMs a partir de cuántos milisegundos una comprobación es «lenta»
 * @param carpeta dónde van el historial, el informe y las capturas
 */
public record Configuracion(
        String web,
        String api,
        String email,
        String clave,
        int cadaMinutos,
        boolean visible,
        long umbralMs,
        Path carpeta) {

    static Configuracion desde(String[] args) {
        String web = arg(args, "web", env("MONITOR_WEB", "http://localhost:5173"));
        String api = arg(args, "api", env("MONITOR_API", "http://localhost:8080"));
        int cada = Integer.parseInt(arg(args, "cada", env("MONITOR_CADA_MINUTOS", "0")));
        long umbral = Long.parseLong(arg(args, "umbral", env("MONITOR_UMBRAL_MS", "3000")));
        boolean visible = hay(args, "visible");
        Path carpeta = Path.of(arg(args, "informes", env("MONITOR_INFORMES", "informes")));

        return new Configuracion(
                sinBarraFinal(web),
                sinBarraFinal(api),
                vacioANulo(System.getenv("MONITOR_EMAIL")),
                vacioANulo(System.getenv("MONITOR_CLAVE")),
                Math.max(0, cada),
                visible,
                Math.max(100, umbral),
                carpeta);
    }

    boolean conSesion() {
        return email != null && clave != null;
    }

    private static String arg(String[] args, String nombre, String porDefecto) {
        String prefijo = "--" + nombre + "=";
        for (String a : args) {
            if (a.startsWith(prefijo)) {
                return a.substring(prefijo.length());
            }
        }
        return porDefecto;
    }

    private static boolean hay(String[] args, String nombre) {
        for (String a : args) {
            if (a.equals("--" + nombre)) {
                return true;
            }
        }
        return false;
    }

    private static String env(String nombre, String porDefecto) {
        String v = System.getenv(nombre);
        return v == null || v.isBlank() ? porDefecto : v.trim();
    }

    private static String vacioANulo(String v) {
        return v == null || v.isBlank() ? null : v;
    }

    private static String sinBarraFinal(String url) {
        return url.replaceAll("/+$", "");
    }
}
