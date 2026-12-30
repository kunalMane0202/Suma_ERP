package com.suma.auth;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.qrcode.QRCodeWriter;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

final class AuthenticatorQr {
    private AuthenticatorQr() {}

    static String encode(String username, String secret) {
        String account = URLEncoder.encode(username.replace(':', '-'), StandardCharsets.UTF_8).replace("+", "%20");
        String uri = "otpauth://totp/SUMA:" + account + "?secret=" + secret + "&issuer=SUMA";
        try {
            var matrix = new QRCodeWriter().encode(uri, BarcodeFormat.QR_CODE, 240, 240);
            var image = new BufferedImage(matrix.getWidth(), matrix.getHeight(), BufferedImage.TYPE_BYTE_BINARY);
            for (int y = 0; y < matrix.getHeight(); y++) {
                for (int x = 0; x < matrix.getWidth(); x++) {
                    image.setRGB(x, y, matrix.get(x, y) ? 0xff000000 : 0xffffffff);
                }
            }
            var png = new ByteArrayOutputStream();
            ImageIO.write(image, "png", png);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(png.toByteArray());
        } catch (WriterException | IOException ex) {
            throw new IllegalStateException("Could not generate authenticator enrollment QR code", ex);
        }
    }
}
