package com.example.zalo.client.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;

/** Immutable client settings loaded from {@code client.properties}. */
public record ClientConfig(
        String serverHost,
        int serverPort,
        int connectTimeoutMillis,
        Path trustCertificatePath,
        String[] tlsProtocols,
        String expectedHost,
        boolean cacheEnabled,
        Path cacheDirectory,
        int cacheMaxMessagesPerConversation,
        String windowTitle,
        Path downloadDirectory,
        int uploadChunkBytes,
        int heartbeatIntervalSeconds) {

    public static ClientConfig load() {
        try (InputStream input = ClientConfig.class.getClassLoader().getResourceAsStream("client.properties")) {
            if (input == null) {
                throw new IllegalStateException("Missing classpath resource: client.properties");
            }
            Properties properties = new Properties();
            properties.load(input);
            return from(properties, System.getenv());
        } catch (IOException exception) {
            throw new IllegalStateException("Could not load client.properties", exception);
        }
    }

    static ClientConfig from(Properties properties) {
        return from(properties, Map.of());
    }

    static ClientConfig from(Properties properties, Map<String, String> environment) {
        Objects.requireNonNull(properties, "properties must not be null");
        Properties effective = new Properties(properties);
        override(effective, "server.host", environment.get("ZALO_CLIENT_SERVER_HOST"));
        override(effective, "server.port", environment.get("ZALO_CLIENT_SERVER_PORT"));
        override(effective, "tls.expectedHost", environment.get("ZALO_CLIENT_TLS_EXPECTED_HOST"));
        return new ClientConfig(
                required(effective, "server.host"),
                positiveInt(effective, "server.port"),
                positiveInt(effective, "connect.timeoutMillis"),
                locateCertificate(Path.of(required(effective, "tls.truststore.path"))),
                required(effective, "tls.protocols").split(","),
                required(effective, "tls.expectedHost"),
                Boolean.parseBoolean(required(effective, "cache.enabled")),
                Path.of(required(effective, "cache.dir")),
                positiveInt(effective, "cache.maxMessagesPerConversation"),
                required(effective, "ui.title"),
                Path.of(effective.getProperty("download.dir", "downloads").trim()),
                Integer.parseInt(effective.getProperty("upload.chunkBytes", "32768").trim()),
                positiveInt(effective.getProperty("heartbeat.intervalSeconds", "30"), "heartbeat.intervalSeconds"));
    }

    private static void override(Properties properties, String key, String value) {
        if (value != null && !value.isBlank()) properties.setProperty(key, value.strip());
    }

    private static Path locateCertificate(Path configuredPath) {
        if (Files.isRegularFile(configuredPath)) {
            return configuredPath;
        }
        Path moduleRelative = Path.of("zalo-client").resolve(configuredPath);
        return Files.isRegularFile(moduleRelative) ? moduleRelative : configuredPath;
    }

    private static String required(Properties properties, String key) {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Missing required property: " + key);
        }
        return value.trim();
    }

    private static int positiveInt(Properties properties, String key) {
        return positiveInt(required(properties, key), key);
    }

    private static int positiveInt(String value, String key) {
        try {
            int parsed = Integer.parseInt(value.trim());
            if (parsed <= 0) {
                throw new IllegalArgumentException("Property must be positive: " + key);
            }
            return parsed;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Property must be an integer: " + key, exception);
        }
    }
}
