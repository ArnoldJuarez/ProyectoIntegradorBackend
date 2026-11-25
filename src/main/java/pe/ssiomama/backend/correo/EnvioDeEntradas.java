package pe.ssiomama.backend.correo;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.io.UnsupportedEncodingException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.HtmlUtils;
import pe.ssiomama.backend.clientes.CanalDeInteraccion;
import pe.ssiomama.backend.clientes.Cliente;
import pe.ssiomama.backend.clientes.ClienteRepository;
import pe.ssiomama.backend.clientes.Interaccion;
import pe.ssiomama.backend.clientes.InteraccionRepository;
import pe.ssiomama.backend.clientes.TipoDeInteraccion;
import pe.ssiomama.backend.entradas.Entrada;
import pe.ssiomama.backend.entradas.EntradaRepository;
import pe.ssiomama.backend.entradas.EstadoDePedido;
import pe.ssiomama.backend.entradas.Pedido;
import pe.ssiomama.backend.entradas.PedidoRepository;

/**
 * Manda por correo al cliente las entradas que compró, con su QR.
 *
 * <p>Es una alerta <b>manual</b>: la dispara alguien de dirección o gerencia
 * desde el panel, nunca el sistema por su cuenta. Hay dos formas:
 *
 * <ul>
 *   <li><b>Un pedido</b> ({@link #enviarPedido}): reenvía las entradas de esa
 *       compra. Es el «no me llegó / lo borré» de la puerta.
 *   <li><b>Un cliente</b> ({@link #enviarACliente}): una alerta con asunto y
 *       mensaje libres, que lleva adjuntas todas sus entradas de noches que aún
 *       no han terminado.
 * </ul>
 *
 * <h2>Qué va en el correo, y qué no</h2>
 *
 * <p>Solo las entradas <b>válidas</b>: una anulada no abre la puerta y una usada
 * ya entró. Cada una lleva su QR como imagen incrustada (los correos no
 * ejecutan JavaScript, así que no se puede dibujar allí como en la web) y un
 * enlace a «Mis entradas» por si el lector de correo bloquea las imágenes.
 *
 * <h2>El correo sale fuera de la transacción</h2>
 *
 * <p>Se lee la base en una transacción corta, se envía sin ninguna abierta y se
 * apunta el envío en otra. Si se mandara dentro, un SMTP lento tendría una
 * conexión de la base bloqueada durante segundos; y si el correo falla, no
 * queda apuntado un envío que no ocurrió.
 *
 * <h2>Queda constancia</h2>
 *
 * <p>Cada envío se registra como interacción del cliente por el canal
 * {@code CORREO}, con quién lo mandó. Aparece en el historial de su ficha.
 */
@Service
public class EnvioDeEntradas {

    private static final Logger LOG = LoggerFactory.getLogger(EnvioDeEntradas.class);

    private static final ZoneId LIMA = ZoneId.of("America/Lima");
    private static final Locale ES_PE = Locale.forLanguageTag("es-PE");
    private static final DateTimeFormatter FECHA =
            DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", ES_PE).withZone(LIMA);
    private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm", ES_PE).withZone(LIMA);

    private final PedidoRepository pedidos;
    private final EntradaRepository entradas;
    private final ClienteRepository clientes;
    private final InteraccionRepository interacciones;
    private final GeneradorDeQr qr;
    private final ObjectProvider<JavaMailSender> correo;
    private final TransactionTemplate lectura;
    private final TransactionTemplate escritura;
    private final String remitente;
    private final String nombreRemitente;
    private final String webPublica;

    public EnvioDeEntradas(
            PedidoRepository pedidos,
            EntradaRepository entradas,
            ClienteRepository clientes,
            InteraccionRepository interacciones,
            GeneradorDeQr qr,
            ObjectProvider<JavaMailSender> correo,
            PlatformTransactionManager transacciones,
            @Value("${ssiomama.correo.remitente:}") String remitente,
            @Value("${ssiomama.correo.nombre-remitente:Ssiomama}") String nombreRemitente,
            @Value("${ssiomama.correo.web-publica:http://localhost:5173}") String webPublica) {
        this.pedidos = pedidos;
        this.entradas = entradas;
        this.clientes = clientes;
        this.interacciones = interacciones;
        this.qr = qr;
        this.correo = correo;
        this.lectura = new TransactionTemplate(transacciones);
        this.lectura.setReadOnly(true);
        this.escritura = new TransactionTemplate(transacciones);
        this.remitente = remitente == null ? "" : remitente.trim();
        this.nombreRemitente = nombreRemitente;
        this.webPublica = webPublica.replaceAll("/+$", "");
    }

    // ── Lo que se lee de la base, ya sin entidades ────────────────

    /** Una entrada lista para el correo. {@code codigo} es lo que va en el QR. */
    record EntradaParaCorreo(Long numero, String codigo, String tipo, String titular) {}

    /** Las entradas de un pedido, con su noche. */
    record PedidoParaCorreo(
            String codigo, String noche, String sala, Instant puertasA, List<EntradaParaCorreo> entradas) {}

    /** Todo lo que hace falta para escribir un correo, leído en una sola transacción. */
    record Borrador(Long clienteId, String email, String nombre, List<PedidoParaCorreo> pedidos) {

        int totalDeEntradas() {
            return pedidos.stream().mapToInt(p -> p.entradas().size()).sum();
        }
    }

    /** Lo que se le contesta al panel. El correo va sin enmascarar: es quien lo pidió. */
    public record Resultado(String destinatario, int entradas, String mensaje) {}

    // ── Las dos formas de enviar ──────────────────────────────────

    /**
     * Reenvía al comprador las entradas de un pedido.
     *
     * @param mensaje unas líneas opcionales que van encima de las entradas
     * @param quien el nombre de quien lo manda, para el historial del cliente
     */
    public Resultado enviarPedido(String codigoDePedido, String mensaje, String quien) {
        Borrador borrador = lectura.execute(estado -> {
            Pedido p = pedidos.buscarPorCodigoConLineas(codigoDePedido.trim())
                    .orElseThrow(() -> new CorreoRechazado("No existe ese pedido."));
            if (p.getEstado() != EstadoDePedido.PAGADO) {
                throw new CorreoRechazado("Ese pedido no está pagado: todavía no tiene entradas que enviar.");
            }
            Cliente c = p.getCliente();
            PedidoParaCorreo leido = leer(p);
            if (leido.entradas().isEmpty()) {
                throw new CorreoRechazado("Ninguna entrada de ese pedido sigue válida: no hay nada que enviar.");
            }
            return new Borrador(c.getId(), c.getEmail(), c.getNombre(), List.of(leido));
        });

        exigirCorreo(borrador);
        PedidoParaCorreo unico = borrador.pedidos().getFirst();
        String asunto = "Tus entradas para " + unico.noche();
        enviar(borrador, asunto, mensaje);

        int n = borrador.totalDeEntradas();
        apuntar(borrador.clienteId(), "Entradas del pedido " + unico.codigo() + " enviadas por correo ("
                + n + (n == 1 ? " entrada" : " entradas") + ")" + firma(quien));
        LOG.info("Entradas del pedido {} enviadas por correo al cliente {} ({} entradas)",
                unico.codigo(), borrador.clienteId(), n);

        return new Resultado(borrador.email(), n,
                n == 1 ? "Entrada enviada a " + borrador.email() + "."
                        : n + " entradas enviadas a " + borrador.email() + ".");
    }

    /**
     * Una alerta a un cliente, con todas sus entradas de noches que no han
     * terminado.
     *
     * <p>Si no tiene ninguna, la alerta puede salir igual pero solo con mensaje:
     * enviar un correo vacío no se admite.
     */
    public Resultado enviarACliente(Long clienteId, String asunto, String mensaje, String quien) {
        Borrador borrador = lectura.execute(estado -> {
            Cliente c = clientes.findById(clienteId)
                    .orElseThrow(() -> new CorreoRechazado("No existe ese cliente."));
            List<PedidoParaCorreo> vigentes = new ArrayList<>();
            for (Pedido p : pedidos.buscarPagadosVigentesDe(clienteId, EstadoDePedido.PAGADO, Instant.now())) {
                PedidoParaCorreo leido = leer(p);
                if (!leido.entradas().isEmpty()) {
                    vigentes.add(leido);
                }
            }
            return new Borrador(c.getId(), c.getEmail(), c.getNombre(), vigentes);
        });

        exigirCorreo(borrador);
        boolean sinMensaje = mensaje == null || mensaje.isBlank();
        if (borrador.pedidos().isEmpty() && sinMensaje) {
            throw new CorreoRechazado(
                    "Este cliente no tiene entradas para noches próximas. Escribe un mensaje si quieres avisarle igual.");
        }

        String titulo = asunto == null || asunto.isBlank()
                ? (borrador.pedidos().isEmpty() ? "Un aviso de Ssiomama" : "Tus entradas de Ssiomama")
                : asunto.trim();
        enviar(borrador, titulo, mensaje);

        int n = borrador.totalDeEntradas();
        apuntar(borrador.clienteId(), "Alerta por correo «" + titulo + "»"
                + (n == 0 ? " sin entradas" : " con " + n + (n == 1 ? " entrada" : " entradas")) + firma(quien));
        LOG.info("Alerta por correo al cliente {} ({} entradas)", borrador.clienteId(), n);

        return new Resultado(borrador.email(), n,
                n == 0 ? "Alerta enviada a " + borrador.email() + "."
                        : "Alerta enviada a " + borrador.email() + " con " + n
                                + (n == 1 ? " entrada." : " entradas."));
    }

    // ── Piezas ────────────────────────────────────────────────────

    /** Las entradas válidas de un pedido. Se llama dentro de la transacción de lectura. */
    private PedidoParaCorreo leer(Pedido p) {
        List<EntradaParaCorreo> validas = entradas.buscarPorCodigoDePedido(p.getCodigo()).stream()
                .filter(Entrada::esValida)
                .map(e -> new EntradaParaCorreo(
                        e.getId(), e.getCodigo(), e.getTipoDeEntrada().getNombre(), e.getTitular()))
                .toList();
        var noche = p.getEvento();
        return new PedidoParaCorreo(
                p.getCodigo(), noche.getTitulo(), noche.getSala().getNombre(), noche.getPuertasA(), validas);
    }

    private static void exigirCorreo(Borrador b) {
        if (b.email() == null || b.email().isBlank()) {
            throw new CorreoRechazado("Ese cliente no tiene correo registrado.");
        }
    }

    private void enviar(Borrador b, String asunto, String mensaje) {
        JavaMailSender cartero = correo.getIfAvailable();
        if (cartero == null || remitente.isBlank()) {
            throw new CorreoNoDisponible(
                    "El correo no está configurado: falta MAIL_USERNAME y MAIL_PASSWORD (contraseña de aplicación de Gmail).");
        }

        try {
            MimeMessage carta = cartero.createMimeMessage();
            // multipart = true: texto, HTML y las imágenes de los QR en un mismo correo.
            MimeMessageHelper ayuda = new MimeMessageHelper(carta, true, "UTF-8");
            ayuda.setFrom(remitente, nombreRemitente);
            ayuda.setTo(b.email());
            ayuda.setSubject(asunto);
            ayuda.setText(texto(b, mensaje), html(b, asunto, mensaje));

            // Las imágenes van después del texto: MimeMessageHelper lo exige.
            for (PedidoParaCorreo p : b.pedidos()) {
                for (EntradaParaCorreo e : p.entradas()) {
                    ayuda.addInline(cid(e), new ByteArrayResource(qr.png(e.codigo())), "image/png");
                }
            }
            cartero.send(carta);
        } catch (MailAuthenticationException e) {
            throw new CorreoNoDisponible(
                    "El servidor de correo rechazó la cuenta. Revisa MAIL_USERNAME y la contraseña de aplicación.", e);
        } catch (MailException e) {
            throw new CorreoNoDisponible("No se pudo enviar el correo: el servidor no respondió. Prueba en un momento.", e);
        } catch (MessagingException | UnsupportedEncodingException e) {
            throw new CorreoNoDisponible("No se pudo preparar el correo.", e);
        }
    }

    private void apuntar(Long clienteId, String resumen) {
        escritura.executeWithoutResult(estado -> interacciones.save(Interaccion.registrar(
                clientes.getReferenceById(clienteId), TipoDeInteraccion.NOTA, CanalDeInteraccion.CORREO, resumen)));
    }

    private static String firma(String quien) {
        return quien == null || quien.isBlank() ? "" : " — por " + quien;
    }

    private static String cid(EntradaParaCorreo e) {
        return "qr-" + e.numero();
    }

    private String enlace(PedidoParaCorreo p) {
        return webPublica + "/entradas/" + p.codigo();
    }

    private static String cuando(Instant puertas) {
        String dia = FECHA.format(puertas);
        return Character.toUpperCase(dia.charAt(0)) + dia.substring(1) + " · puertas " + HORA.format(puertas);
    }

    // ── El cuerpo del correo ──────────────────────────────────────

    /** La versión en texto plano, para lectores que no pintan HTML. */
    private String texto(Borrador b, String mensaje) {
        StringBuilder t = new StringBuilder("Hola, ").append(b.nombre()).append(".\n\n");
        if (mensaje != null && !mensaje.isBlank()) {
            t.append(mensaje.trim()).append("\n\n");
        }
        for (PedidoParaCorreo p : b.pedidos()) {
            t.append(p.noche()).append(" — ").append(cuando(p.puertasA())).append(" — ").append(p.sala()).append('\n');
            t.append("Pedido ").append(p.codigo()).append(": ").append(p.entradas().size())
                    .append(p.entradas().size() == 1 ? " entrada" : " entradas").append('\n');
            t.append("Tus QR: ").append(enlace(p)).append("\n\n");
        }
        t.append("Enseña el QR en la puerta desde el móvil. Cada código deja pasar a una sola persona: no lo compartas.\n");
        return t.toString();
    }

    /**
     * La versión HTML. Tablas y estilos en línea: es lo único que respetan todos
     * los lectores de correo. Todo lo que escribe una persona pasa por
     * {@link HtmlUtils#htmlEscape}: un mensaje con {@code <script>} o un nombre
     * con etiquetas no puede convertirse en HTML dentro del correo.
     */
    private String html(Borrador b, String asunto, String mensaje) {
        StringBuilder h = new StringBuilder();
        h.append("<!doctype html><html lang=\"es\"><head><meta charset=\"utf-8\"><title>")
                .append(esc(asunto)).append("</title></head>")
                .append("<body style=\"margin:0;padding:0;background:#f3f0f7;font-family:Arial,Helvetica,sans-serif;color:#1d1629\">")
                .append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" style=\"background:#f3f0f7\"><tr><td align=\"center\" style=\"padding:24px 12px\">")
                .append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" style=\"max-width:560px;background:#ffffff;border-radius:12px;overflow:hidden\">")
                // Cabecera con la marca.
                .append("<tr><td style=\"background:#0b0710;padding:20px 24px\">")
                .append("<span style=\"color:#ff3d9a;font-size:20px;font-weight:bold;letter-spacing:3px\">SSIOMAMA</span>")
                .append("</td></tr>")
                .append("<tr><td style=\"padding:24px\">")
                .append("<p style=\"margin:0 0 12px;font-size:16px\">Hola, ").append(esc(b.nombre())).append(".</p>");

        if (mensaje != null && !mensaje.isBlank()) {
            h.append("<div style=\"margin:0 0 20px;padding:14px 16px;background:#fff0f7;border-left:4px solid #d81b72;border-radius:6px;font-size:15px;line-height:1.5\">")
                    .append(esc(mensaje.trim()).replace("\n", "<br>"))
                    .append("</div>");
        }

        for (PedidoParaCorreo p : b.pedidos()) {
            h.append("<h2 style=\"margin:20px 0 4px;font-size:18px\">").append(esc(p.noche())).append("</h2>")
                    .append("<p style=\"margin:0 0 12px;color:#6b6278;font-size:14px\">")
                    .append(esc(cuando(p.puertasA()))).append(" · ").append(esc(p.sala()))
                    .append(" · pedido ").append(esc(p.codigo())).append("</p>");

            for (EntradaParaCorreo e : p.entradas()) {
                h.append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" style=\"margin:0 0 12px;border:1px solid #e4dfeb;border-radius:10px\"><tr>")
                        .append("<td width=\"170\" style=\"padding:12px\"><img src=\"cid:").append(cid(e))
                        .append("\" width=\"150\" height=\"150\" alt=\"QR de la entrada ").append(e.numero())
                        .append("\" style=\"display:block\"></td>")
                        .append("<td style=\"padding:12px;font-size:14px;line-height:1.5\">")
                        .append("<strong style=\"font-size:16px\">").append(esc(e.tipo())).append("</strong><br>")
                        .append(e.titular() == null ? "" : "A nombre de " + esc(e.titular()) + "<br>")
                        .append("<span style=\"color:#6b6278\">Entrada nº ").append(e.numero()).append("</span>")
                        .append("</td></tr></table>");
            }

            h.append("<p style=\"margin:4px 0 16px\"><a href=\"").append(esc(enlace(p)))
                    .append("\" style=\"display:inline-block;background:#d81b72;color:#ffffff;text-decoration:none;padding:10px 18px;border-radius:8px;font-weight:bold\">Ver mis entradas</a></p>");
        }

        h.append("<p style=\"margin:20px 0 0;color:#6b6278;font-size:13px;line-height:1.5\">")
                .append("Enseña el QR en la puerta desde el móvil, con el brillo alto. Cada código deja pasar a una sola persona: no lo compartas ni lo publiques.")
                .append("</p></td></tr></table></td></tr></table></body></html>");
        return h.toString();
    }

    private static String esc(String s) {
        return s == null ? "" : HtmlUtils.htmlEscape(s, "UTF-8");
    }
}
