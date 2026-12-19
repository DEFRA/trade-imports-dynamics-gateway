package uk.gov.defra.cdp.dynamicsgateway.configuration.tls;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertOneLine;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertOneLineWithFields;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.loggedBy;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.TestCertificates.validCertificateLoader;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class CertificateLoaderTest {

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
}
