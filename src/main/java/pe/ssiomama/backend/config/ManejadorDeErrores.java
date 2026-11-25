package pe.ssiomama.backend.config;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import pe.ssiomama.backend.auth.PersonalRechazado;
import pe.ssiomama.backend.caja.CajaRechazada;
import pe.ssiomama.backend.clientes.CrmRechazado;
import pe.ssiomama.backend.correo.CorreoNoDisponible;
import pe.ssiomama.backend.correo.CorreoRechazado;
import pe.ssiomama.backend.entradas.CompraRechazada;
import pe.ssiomama.backend.eventos.EventoRechazado;
import pe.ssiomama.backend.ia.AgenteSinDatos;
import pe.ssiomama.backend.ia.IaNoDisponible;
import pe.ssiomama.backend.ia.IaSinFormato;
import pe.ssiomama.backend.gastos.GastoRechazado;
import pe.ssiomama.backend.inventario.AlmacenRechazado;
import pe.ssiomama.backend.noches.NocheRechazada;
import pe.ssiomama.backend.promotores.ComisionRechazada;
import pe.ssiomama.backend.promotores.ListaRechazada;
import pe.ssiomama.backend.reservados.ReservaRechazada;

/**
 * Da a los errores de la API una forma única: {@code {"error": "..."}}.
 *
 * <h2>Por qué hace falta</h2>
 *
 * <p>Spring, por su cuenta, responde a un {@code ResponseStatusException} con un
 * cuerpo genérico —{@code {"status":409,"error":"Conflict","path":...}}— y
 * <b>tira el motivo</b>. Es decir: se escribe «ese reservado es para un máximo
 * de 6 personas» y al cliente le llega «Conflict». Lo mismo con las
 * validaciones: los mensajes de {@code @NotBlank} no salen del servidor.
 *
 * <p>El resultado era una web que sabe que algo falló pero no puede decir qué,
 * que es la peor versión de un formulario.
 *
 * <h2>Lo que NO hace</h2>
 *
 * <p>No captura {@code Exception}. Un fallo inesperado tiene que seguir siendo
 * un 500 con el cuerpo por defecto: convertir cualquier excepción en un mensaje
 * para el cliente es como se acaban publicando trazas de la base de datos.
 */
@RestControllerAdvice
public class ManejadorDeErrores {

    /** La forma que espera el frontend. Una sola clave y en castellano. */
    public record Problema(String error) {}

    /**
     * Los errores que un controlador lanza a propósito, con su motivo escrito
     * para que lo lea una persona.
     */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Problema> deEstado(ResponseStatusException e) {
        String motivo = e.getReason();
        return ResponseEntity.status(e.getStatusCode())
                .body(new Problema(motivo == null || motivo.isBlank() ? "No se pudo." : motivo));
    }

    /**
     * Un id que no es un número en la ruta ({@code /api/clientes/abc}).
     *
     * <p>Los ids son enteros: uno que no lo es no puede existir, así que la
     * respuesta es la misma que para un número que no está en la base, 404, y
     * no un 400 genérico. Es también lo que recibe quien guardó un enlace de
     * cuando los ids eran texto.
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Problema> deIdQueNoEsNumero(MethodArgumentTypeMismatchException e) {
        Class<?> esperado = e.getRequiredType();
        if (esperado == Long.class || esperado == long.class) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new Problema("No existe."));
        }
        return ResponseEntity.badRequest().body(new Problema("Hay un dato con un formato que no se entiende."));
    }

    /**
     * Validación del cuerpo de la petición.
     *
     * <p>Se devuelve <b>el primer</b> mensaje y no la lista entera: un
     * formulario de cinco campos con cinco errores a la vez no se arregla más
     * rápido enseñándolos todos, y el primero es el que la persona va a
     * corregir.
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Problema> deValidacion(MethodArgumentNotValidException e) {
        String mensaje = e.getBindingResult().getFieldErrors().stream()
                .map(campo -> campo.getDefaultMessage())
                .filter(m -> m != null && !m.isBlank())
                .findFirst()
                .orElse("Revisa los datos.");

        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(new Problema(mensaje));
    }

    /**
     * Una compra que el negocio no admite: se agotaron, es de otra fecha, el
     * pedido ya no se puede pagar.
     *
     * <p>409 y no 400: la petición estaba bien formada, lo que pasa es que el
     * estado del mundo cambió mientras alguien rellenaba el formulario. El
     * mensaje va escrito para el comprador y sale tal cual.
     */
    @ExceptionHandler(CompraRechazada.class)
    public ResponseEntity<Problema> deCompra(CompraRechazada e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new Problema(e.getMessage()));
    }

    /**
     * Una operación de caja que el negocio no admite: la caja está cerrada, es
     * de otra persona, el producto ya no existe.
     *
     * <p>Mismo criterio que {@link #deCompra}: 409 con el motivo tal cual, que
     * está escrito para leerlo quien está en la barra.
     */
    @ExceptionHandler(CajaRechazada.class)
    public ResponseEntity<Problema> deCaja(CajaRechazada e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new Problema(e.getMessage()));
    }

    /**
     * Un cambio en la programación que el negocio no admite: mover una fecha con
     * entradas fuera, pasarse del aforo, bajar un cupo por debajo de lo vendido.
     */
    @ExceptionHandler(EventoRechazado.class)
    public ResponseEntity<Problema> deEvento(EventoRechazado e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new Problema(e.getMessage()));
    }

    /**
     * Una operación de almacén que el negocio no admite: registrar una venta a
     * mano, una cantidad de cero, una categoría que no existe.
     */
    @ExceptionHandler(AlmacenRechazado.class)
    public ResponseEntity<Problema> deAlmacen(AlmacenRechazado e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new Problema(e.getMessage()));
    }

    /**
     * Una operación del CRM que el negocio no admite: un segmento que no existe,
     * una campaña por correo sin asunto, cambiar una que ya salió.
     */
    @ExceptionHandler(CrmRechazado.class)
    public ResponseEntity<Problema> deCrm(CrmRechazado e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new Problema(e.getMessage()));
    }

    /** Un cambio en el personal que no se admite: correo repetido, quitarse el acceso a uno mismo. */
    @ExceptionHandler(PersonalRechazado.class)
    public ResponseEntity<Problema> dePersonal(PersonalRechazado e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new Problema(e.getMessage()));
    }

    /** Una reserva de box que el negocio no admite: el box está pedido, no caben, el paso no existe. */
    @ExceptionHandler(ReservaRechazada.class)
    public ResponseEntity<Problema> deReserva(ReservaRechazada e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new Problema(e.getMessage()));
    }

    /** Un gasto que no se puede apuntar o tocar: importe en cero, categoría que no existe. */
    @ExceptionHandler(GastoRechazado.class)
    public ResponseEntity<Problema> deGasto(GastoRechazado e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new Problema(e.getMessage()));
    }

    /** Una lista de invitados que no admite el cambio: está llena, la noche ya pasó, ya entró alguien. */
    @ExceptionHandler(ListaRechazada.class)
    public ResponseEntity<Problema> deLista(ListaRechazada e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new Problema(e.getMessage()));
    }

    /** Una incidencia o unas notas de cierre que no se pueden guardar. */
    @ExceptionHandler(NocheRechazada.class)
    public ResponseEntity<Problema> deNoche(NocheRechazada e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new Problema(e.getMessage()));
    }

    /** Una liquidación de promotor que no procede: no hay nada pendiente, ya estaba anulada. */
    @ExceptionHandler(ComisionRechazada.class)
    public ResponseEntity<Problema> deComision(ComisionRechazada e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new Problema(e.getMessage()));
    }

    /** Un agente sin nada sobre lo que trabajar: no hay noches publicadas, no hay histórico. */
    @ExceptionHandler(AgenteSinDatos.class)
    public ResponseEntity<Problema> deAgenteSinDatos(AgenteSinDatos e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new Problema(e.getMessage()));
    }

    /**
     * El proveedor de IA no contesta o rechaza la clave.
     *
     * <p>503 y no 500: no es un fallo de este servidor sino de uno del que
     * depende, y el mensaje dice qué mirar.
     */
    @ExceptionHandler(IaNoDisponible.class)
    public ResponseEntity<Problema> deIaNoDisponible(IaNoDisponible e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new Problema(e.getMessage()));
    }

    /** Un envío por correo que no procede: pedido sin pagar, cliente sin correo, nada válido que mandar. */
    @ExceptionHandler(CorreoRechazado.class)
    public ResponseEntity<Problema> deCorreoRechazado(CorreoRechazado e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new Problema(e.getMessage()));
    }

    /**
     * El correo no está configurado o el servidor SMTP no responde. 503, como la
     * IA: falla un servicio del que se depende, no este. El mensaje no lleva la
     * cuenta ni la contraseña; la causa completa queda en el log del servidor.
     */
    @ExceptionHandler(CorreoNoDisponible.class)
    public ResponseEntity<Problema> deCorreoNoDisponible(CorreoNoDisponible e) {
        org.slf4j.LoggerFactory.getLogger(ManejadorDeErrores.class)
                .warn("Correo no enviado: {}", e.getCause() == null ? e.getMessage() : e.getCause().toString());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new Problema(e.getMessage()));
    }

    /** El modelo no dio un JSON válido en tres intentos. */
    @ExceptionHandler(IaSinFormato.class)
    public ResponseEntity<Problema> deIaSinFormato(IaSinFormato e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(new Problema(e.getMessage()));
    }
}
