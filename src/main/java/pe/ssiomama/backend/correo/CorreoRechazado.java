package pe.ssiomama.backend.correo;

/**
 * Un envío por correo que el negocio no admite: el pedido no está pagado, el
 * cliente no tiene correo, no queda ninguna entrada válida que mandar.
 *
 * <p>Mismo criterio que {@code CompraRechazada} o {@code CrmRechazado}: es una
 * respuesta del negocio y no un fallo del programa. Sale como 409 en
 * {@code ManejadorDeErrores} con el motivo tal cual.
 */
public class CorreoRechazado extends RuntimeException {

    public CorreoRechazado(String motivo) {
        super(motivo);
    }
}
