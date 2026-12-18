package uk.gov.defra.cdp.dynamicsgateway.configuration.tls;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertOneLineWithFields;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.eventsWithMessage;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.loggedBy;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.TestCertificates.validCertificateLoader;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import java.lang.reflect.Constructor;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;
import javax.net.ssl.X509TrustManager;
import org.junit.jupiter.api.Test;

class TrustStoreConfigurationTest {

    private static final String INITIALISED = "Custom SSL context initialized";

    @Test
    void customSslContext_shouldBuildATlsContextAndLogNoCustomCertificates_whenNoCertProvided() {
        TrustStoreConfiguration config = new TrustStoreConfiguration(new CertificateLoader(null));
        AtomicReference<SSLContext> sslContext = new AtomicReference<>();

        List<ILoggingEvent> events =
            loggedBy(TrustStoreConfiguration.class, () -> sslContext.set(config.customSslContext()));

        assertThat(sslContext.get().getProtocol()).isEqualTo("TLS");
        assertOneLineWithFields(
            eventsWithMessage(events, INITIALISED),
            Level.INFO,
            INITIALISED,
            Map.of("tenant.message", "customCertificates 0"));
    }

    @Test
    void customSslContext_shouldCreateCombinedTrustManager_whenCertIsProvided() {
        TrustStoreConfiguration config = configurationHoldingTheCertificate();

        SSLContext sslContext = config.customSslContext();

        assertThat(sslContext.getProtocol()).isEqualTo("TLS");
    }

    @Test
    void customSslContext_shouldLogOneCustomCertificate_whenCertIsProvided() {
        TrustStoreConfiguration config = configurationHoldingTheCertificate();

        List<ILoggingEvent> events =
            loggedBy(TrustStoreConfiguration.class, config::customSslContext);

        assertOneLineWithFields(
            eventsWithMessage(events, INITIALISED),
            Level.INFO,
            INITIALISED,
            Map.of("tenant.message", "customCertificates 1"));
    }

    @Test
    void combinedTrustManager_getAcceptedIssuers_shouldCombineFromBothManagers() throws Exception {
        X509TrustManager defaultTm = mock(X509TrustManager.class);
        X509TrustManager customTm = mock(X509TrustManager.class);
        X509Certificate cert1 = mock(X509Certificate.class);
        X509Certificate cert2 = mock(X509Certificate.class);
        when(defaultTm.getAcceptedIssuers()).thenReturn(new X509Certificate[]{cert1});
        when(customTm.getAcceptedIssuers()).thenReturn(new X509Certificate[]{cert2});

        X509TrustManager combined = newCombinedTrustManager(defaultTm, customTm);
        X509Certificate[] issuers = combined.getAcceptedIssuers();

        assertThat(issuers).containsExactly(cert1, cert2);
    }

    @Test
    void combinedTrustManager_checkClientTrusted_shouldSucceed_whenDefaultAccepts() throws Exception {
        X509TrustManager defaultTm = mock(X509TrustManager.class);
        X509TrustManager customTm = mock(X509TrustManager.class);
        X509Certificate[] chain = {mock(X509Certificate.class)};

        newCombinedTrustManager(defaultTm, customTm).checkClientTrusted(chain, "RSA");

        verify(defaultTm).checkClientTrusted(chain, "RSA");
        verifyNoInteractions(customTm);
    }

    @Test
    void combinedTrustManager_checkClientTrusted_shouldFallBackToCustom_whenDefaultRejects() throws Exception {
        X509TrustManager defaultTm = mock(X509TrustManager.class);
        X509TrustManager customTm = mock(X509TrustManager.class);
        X509Certificate[] chain = {mock(X509Certificate.class)};
        doThrow(new CertificateException("untrusted")).when(defaultTm).checkClientTrusted(chain, "RSA");

        newCombinedTrustManager(defaultTm, customTm).checkClientTrusted(chain, "RSA");

        verify(customTm).checkClientTrusted(chain, "RSA");
    }

    @Test
    void combinedTrustManager_checkServerTrusted_shouldSucceed_whenDefaultAccepts() throws Exception {
        X509TrustManager defaultTm = mock(X509TrustManager.class);
        X509TrustManager customTm = mock(X509TrustManager.class);
        X509Certificate[] chain = {mock(X509Certificate.class)};

        newCombinedTrustManager(defaultTm, customTm).checkServerTrusted(chain, "RSA");

        verify(defaultTm).checkServerTrusted(chain, "RSA");
        verifyNoInteractions(customTm);
    }

    @Test
    void combinedTrustManager_checkServerTrusted_shouldFallBackToCustom_whenDefaultRejects() throws Exception {
        X509TrustManager defaultTm = mock(X509TrustManager.class);
        X509TrustManager customTm = mock(X509TrustManager.class);
        X509Certificate[] chain = {mock(X509Certificate.class)};
        doThrow(new CertificateException("untrusted")).when(defaultTm).checkServerTrusted(chain, "RSA");

        newCombinedTrustManager(defaultTm, customTm).checkServerTrusted(chain, "RSA");

        verify(customTm).checkServerTrusted(chain, "RSA");
    }

    private TrustStoreConfiguration configurationHoldingTheCertificate() {
        return new TrustStoreConfiguration(validCertificateLoader());
    }

    private X509TrustManager newCombinedTrustManager(X509TrustManager defaultTm,
                                                      X509TrustManager customTm) throws Exception {
        Class<?> clazz = Class.forName(
            "uk.gov.defra.cdp.dynamicsgateway.configuration.tls.TrustStoreConfiguration$CombinedTrustManager");
        Constructor<?> ctor = clazz.getDeclaredConstructor(X509TrustManager.class, X509TrustManager.class);
        ctor.setAccessible(true);
        return (X509TrustManager) ctor.newInstance(defaultTm, customTm);
    }
}
