package uk.gov.defra.cdp.dynamicsgateway.notification;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

final class PimsFixtures {

    static final String BACKEND_NOTIFICATION = "/gbn-ag/notification-submitted-from-backend.json";

    private PimsFixtures() {}

    static String read(String path) throws IOException {
        try (InputStream in = PimsFixtures.class.getResourceAsStream(path)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
