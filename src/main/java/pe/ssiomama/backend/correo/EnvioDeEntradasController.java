package pe.ssiomama.backend.correo;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.ssiomama.backend.auth.Usuario;
import pe.ssiomama.backend.correo.EnvioDeEntradas.Resultado;

/**
 * Las alertas por correo al cliente, desde el panel.
 *
 * <p>Las dos rutas cuelgan de {@code /api/pedidos/**} y {@code /api/clientes/**},
 * así que heredan el permiso de esas secciones: solo dirección y gerencia
 * (ver {@code SecurityConfig}). No se abre nada nuevo: un portero o alguien de
 * barra no puede mandar entradas a nadie.
 */
@RestController
public class EnvioDeEntradasController {

    private final EnvioDeEntradas envio;

    public EnvioDeEntradasController(EnvioDeEntradas envio) {
        this.envio = envio;
    }

    /** Unas líneas opcionales que van encima de las entradas. */
    public record EnvioDePedido(
            @Size(max = 2000, message = "El mensaje tiene como máximo 2000 caracteres") String mensaje) {}

    /** Asunto y mensaje de la alerta. Los dos opcionales si el cliente tiene entradas. */
    public record AlertaACliente(
            @Size(max = 150, message = "El asunto tiene como máximo 150 caracteres") String asunto,
            @Size(max = 2000, message = "El mensaje tiene como máximo 2000 caracteres") String mensaje) {}

    /** Reenvía al comprador las entradas válidas de un pedido pagado. */
    @PostMapping("/api/pedidos/{codigo}/correo")
    public Resultado enviarPedido(
            @PathVariable String codigo,
            @Valid @RequestBody(required = false) EnvioDePedido cuerpo,
            @AuthenticationPrincipal Usuario quien) {
        return envio.enviarPedido(codigo, cuerpo == null ? null : cuerpo.mensaje(), nombre(quien));
    }

    /** Una alerta al cliente con sus entradas de noches próximas. */
    @PostMapping("/api/clientes/{id}/alerta")
    public Resultado alertarCliente(
            @PathVariable Long id,
            @Valid @RequestBody(required = false) AlertaACliente cuerpo,
            @AuthenticationPrincipal Usuario quien) {
        return envio.enviarACliente(
                id,
                cuerpo == null ? null : cuerpo.asunto(),
                cuerpo == null ? null : cuerpo.mensaje(),
                nombre(quien));
    }

    private static String nombre(Usuario quien) {
        return quien == null ? null : quien.getNombre();
    }
}
