package uk.gov.defra.cdp.dynamicsgateway.configuration.tls;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertOneLine;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertOneLineWithFields;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.loggedBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class CertificateLoaderTest {

    private static final String VALID_CERT_PEM = """
-----BEGIN CERTIFICATE-----
MIIDXTCCAkWgAwIBAgIJAKL0UG+mRKKzMA0GCSqGSIb3DQEBCwUAMEUxCzAJBgNV
BAYTAkdCMRMwEQYDVQQIDApTb21lLVN0YXRlMSEwHwYDVQQKDBhJbnRlcm5ldCBX
aWRnaXRzIFB0eSBMdGQwHhcNMjQwMTAxMTIwMDAwWhcNMjUwMTAxMTIwMDAwWjBF
MQswCQYDVQQGEwJHQjETMBEGA1UECAwKU29tZS1TdGF0ZTEhMB8GA1UECgwYSW50
ZXJuZXQgV2lkZ2l0cyBQdHkgTHRkMIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIB
CgKCAQEAy8Dbv8prpJ/0kKhlGeJYozo2t60EG8eOLYKqZCNb1NVQFGe5Omwpe+6j
4aCq2TqXWquc+oudPkJBDwW6VO3GqNQiVQzmA0p6f9JG0m2/kXiE4E9PkWoHDXyY
hwcZQseN81ISlnC6PX7F5sI8KJmR3YJbCq4m+RqIPzHq2f8Fmh3L1lKbAhqT7Fmz
dTxlCQ7Z5fAK4pE7nJBqCKwkXbPyT9xVGkfLvvTxLLzLNMW5CJF8xqPGMrFQFBFF
OBSEqLJTGGMbXhGMmFVWnD1kLlNyYbH8xmNjfcJyDPqF6KFJmXA6d1k5JKxGJqBf
Gz0q6gv+2TgCXnvyKSqQgM/t5vRUqQIDAQABo1AwTjAdBgNVHQ4EFgQUElRjSoVg
KjUqY6+5QxR2mL8M8gQwHwYDVR0jBBgwFoAUElRjSoVgKjUqY6+5QxR2mL8M8gQw
DAYDVR0TBAUwAwEB/zANBgkqhkiG9w0BAQsFAAOCAQEAQ7H9pNFLpJ5MF1hLk1Mm
FMWdPNkv8ysB0f9Z5nWQPnHOoFLMeNRLPJnI5K7xBdPvUhKzLXqLpPkdqf9hCxrv
tS8MZQNx3nNjbMqh7PLKDhPfxp2nCcHh0jBVnMNRAJNPPxkJRo8cHMfZLxgx8p9B
NzqG3xGfCpmYNVLMAMGcA7OGJjGMKZJy4Qkj2VRLtHx1H9Z0H3dPfqDCNEQPfD3l
IxFMR0LKI8J1xGMW5jQRLWb7PcG7+PG3NlJ5nNqPDJ2qh9nFKNKMYPnPgDxoJTLF
TvBCqLlXHMnPLWLZJKLAVMj4qRKH7PpZNvUjP4GjGQTQJmJIx6EWBkNZhMuFxqKZ
fA==
-----END CERTIFICATE-----
""".trim();

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"invalid"})
    void loadCustomCertificate_shouldReturnNull_whenTheCertificateIsAbsentOrUnparseable(String cert) {
        assertNull(new CertificateLoader(cert).loadCustomCertificate());
    }

    @Test
    void loadCustomCertificate_shouldReturnTheCertificate_whenItIsValid() {
        assertNotNull(validCertificateLoader().loadCustomCertificate());
    }

    @Test
    void loadCustomCertificate_shouldLogTheSubjectUnderAFixedMessage() {
        CertificateLoader certificateLoader = validCertificateLoader();
        List<X509Certificate> loaded = new ArrayList<>();

        List<ILoggingEvent> lines = loggedBy(CertificateLoader.class,
            () -> loaded.add(certificateLoader.loadCustomCertificate()));

        assertOneLineWithFields(
            lines,
            Level.INFO,
            "Successfully loaded certificate",
            Map.of(
                "tenant.message",
                "subject " + loaded.getFirst().getSubjectX500Principal().getName()));
    }

    @Test
    void loadCustomCertificate_shouldLogAFixedMessage_whenTheCertificateCannotBeParsed() {
        CertificateLoader certificateLoader = new CertificateLoader("invalid");

        List<ILoggingEvent> lines =
            loggedBy(CertificateLoader.class, certificateLoader::loadCustomCertificate);

        assertOneLine(lines, Level.ERROR, "Failed to parse the custom certificate; continuing without it");
    }

    @Test
    void loadCustomCertificate_shouldLogAFixedMessage_whenNoCertificateIsSet() {
        CertificateLoader certificateLoader = new CertificateLoader("");

        List<ILoggingEvent> lines =
            loggedBy(CertificateLoader.class, certificateLoader::loadCustomCertificate);

        assertOneLine(lines, Level.INFO, "No custom certificates to load");
    }

    private static CertificateLoader validCertificateLoader() {
        byte[] encoded = Base64.getEncoder().encode(VALID_CERT_PEM.getBytes());
        return new CertificateLoader(new String(encoded));
    }
}
