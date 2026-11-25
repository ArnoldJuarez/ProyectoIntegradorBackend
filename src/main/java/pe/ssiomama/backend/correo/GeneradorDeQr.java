package pe.ssiomama.backend.correo;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Dibuja el QR de una entrada como PNG.
 *
 * <p>Usa los mismos parámetros que la página «Mis entradas» del frontend
 * (corrección de errores M, margen 2, negro sobre blanco): el lector de la
 * puerta tiene que leer igual el QR del correo que el de la web.
 *
 * <p>Lo que va dentro es el código completo de la entrada, {@code id.firma}. Es
 * la llave de la puerta, así que solo viaja al correo de quien la compró.
 */
@Component
public class GeneradorDeQr {

    private static final int LADO = 320;

    private static final Map<EncodeHintType, Object> AJUSTES = Map.of(
            EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN, 2,
            EncodeHintType.CHARACTER_SET, "UTF-8");

    public byte[] png(String contenido) {
        try {
            BitMatrix matriz = new QRCodeWriter().encode(contenido, BarcodeFormat.QR_CODE, LADO, LADO, AJUSTES);
            ByteArrayOutputStream salida = new ByteArrayOutputStream();
            MatrixToImageWriter.writeToStream(matriz, "PNG", salida);
            return salida.toByteArray();
        } catch (WriterException | IOException e) {
            // Un código de entrada son unas decenas de caracteres: si no cabe en
            // un QR, el dato está roto y no hay nada sensato que mandar.
            throw new IllegalStateException("No se pudo dibujar el QR de la entrada", e);
        }
    }
}
