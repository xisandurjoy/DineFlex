package com.dineflex.dineflex.utility;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.qrcode.QRCodeWriter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.util.Locale;

@Component
public class QrCodes {
    public static final int PRINT_SIZE = 1600;
    private final String baseUrl;
    private final String webSocketOrigin;

    public QrCodes(@Value("${app.base-url}") String baseUrl, Environment environment) {
        URI uri;
        try {
            uri = URI.create(baseUrl.strip());
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("APP_BASE_URL must be an absolute HTTP(S) origin.");
        }
        if (!("https".equals(uri.getScheme()) || "http".equals(uri.getScheme())) || uri.getHost() == null
                || !uri.getRawPath().matches("/*")
                || uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("APP_BASE_URL must be an absolute HTTP(S) origin.");
        }
        boolean secure = "https".equals(uri.getScheme());
        String host = uri.getHost().toLowerCase(Locale.ROOT).replaceFirst("\\.$", "");
        boolean local = "localhost".equals(host) || host.endsWith(".localhost") || host.startsWith("127.")
                || "0.0.0.0".equals(host) || "[::1]".equals(host) || "[::]".equals(host);
        if (environment.acceptsProfiles(Profiles.of("prod | production | online-demo")) && (!secure || local || uri.getPort() == 0)) {
            throw new IllegalArgumentException("APP_BASE_URL must be the public HTTPS origin in production.");
        }
        this.baseUrl = uri.getScheme() + "://" + uri.getRawAuthority();
        this.webSocketOrigin = (secure ? "wss://" : "ws://") + uri.getRawAuthority();
    }

    public String url(String path) { return baseUrl + path; }

    public String webSocketOrigin() { return webSocketOrigin; }

    public byte[] png(String path) {
        try (var bytes = new ByteArrayOutputStream()) {
            var matrix = new QRCodeWriter().encode(url(path), BarcodeFormat.QR_CODE, PRINT_SIZE, PRINT_SIZE);
            var image = new BufferedImage(matrix.getWidth(), matrix.getHeight(), BufferedImage.TYPE_BYTE_BINARY);
            var raster = image.getRaster();
            for (int y = 0; y < matrix.getHeight(); y++) {
                for (int x = 0; x < matrix.getWidth(); x++) {
                    raster.setSample(x, y, 0, matrix.get(x, y) ? 0 : 1);
                }
            }
            ImageIO.write(image, "PNG", bytes);
            return bytes.toByteArray();
        } catch (IOException | com.google.zxing.WriterException failure) {
            throw new IllegalStateException("Could not generate QR image.", failure);
        }
    }
}
