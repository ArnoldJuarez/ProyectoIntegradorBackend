package pe.ssiomama.backend.correo;

/**
 * El servidor de correo no está configurado, no contesta o rechaza la cuenta.
 *
 * <p>Como {@code IaNoDisponible}: no es un fallo de este servidor sino de uno del
 * que depende, así que sale como 503 con un mensaje que dice qué mirar. Nunca
 * lleva la contraseña ni el detalle del protocolo.
 */
public class CorreoNoDisponible extends RuntimeException {

    public CorreoNoDisponible(String motivo) {
        super(motivo);
    }

    public CorreoNoDisponible(String motivo, Throwable causa) {
        super(motivo, causa);
    }
}
