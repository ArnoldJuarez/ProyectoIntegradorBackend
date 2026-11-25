package pe.ssiomama.monitor;

import java.time.Instant;

/**
 * El resultado de una comprobación del monitor.
 *
 * @param nombre lo que se comprobó, escrito para leerlo («La agenda muestra noches»)
 * @param estado cómo salió
 * @param milisegundos lo que tardó, de principio a contenido visible
 * @param detalle una línea con lo observado o con el motivo del fallo
 * @param captura la captura de pantalla del fallo, relativa a la carpeta de informes; o nulo
 */
public record Chequeo(
        Instant cuando, String nombre, Estado estado, long milisegundos, String detalle, String captura) {

    public enum Estado {
        /** Funcionó dentro del tiempo aceptable. */
        OK,
        /** Funcionó, pero tardó más que el umbral. */
        LENTO,
        /** No funcionó. Lleva captura de pantalla si había navegador de por medio. */
        FALLO,
        /** No se pudo comprobar porque falta un dato (credenciales, una noche publicada). */
        OMITIDO;

        /** ¿Cuenta como «el servicio estaba disponible»? */
        public boolean disponible() {
            return this == OK || this == LENTO;
        }
    }
}
