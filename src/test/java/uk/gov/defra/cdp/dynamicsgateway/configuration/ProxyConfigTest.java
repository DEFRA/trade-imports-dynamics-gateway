package uk.gov.defra.cdp.dynamicsgateway.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertLogsStandInFor;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertOneLine;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertOneLineWithFields;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.asWrittenByEcsEncoder;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.keyValues;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.loggedBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import java.net.ProxySelector;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import uk.gov.defra.cdp.dynamicsgateway.logging.LogFields;

class ProxyConfigTest {

    private final ProxyConfig proxyConfig = new ProxyConfig();

    @AfterEach
    void tearDown() {
        System.clearProperty("http.proxyHost");
        System.clearProperty("http.proxyPort");
        System.clearProperty("https.proxyHost");
        System.clearProperty("https.proxyPort");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"file:path", "http://proxy.example.com", "not a valid uri"})
    void configureProxy_shouldNotSetProperties_forInvalidOrAbsentProxyUrl(String proxyUrl) {
        ReflectionTestUtils.setField(proxyConfig, "httpProxy", proxyUrl);

        proxyConfig.configureProxy();

        assertThat(System.getProperty("http.proxyHost")).isNull();
    }

    @Test
    void configureProxy_shouldSetAllSystemProperties_whenValidProxyProvided() {
        ReflectionTestUtils.setField(proxyConfig, "httpProxy", "http://proxy.example.com:3128");

        proxyConfig.configureProxy();

        assertThat(System.getProperty("http.proxyHost")).isEqualTo("proxy.example.com");
        assertThat(System.getProperty("http.proxyPort")).isEqualTo("3128");
        assertThat(System.getProperty("https.proxyHost")).isEqualTo("proxy.example.com");
        assertThat(System.getProperty("https.proxyPort")).isEqualTo("3128");
    }

    @Test
    void configureProxy_shouldConfigureProxySelector_whenValidProxyProvided() {
        ReflectionTestUtils.setField(proxyConfig, "httpProxy", "http://proxy.example.com:3128");

        proxyConfig.configureProxy();

        assertThat(ProxySelector.getDefault()).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "http://proxy-user:s3cret-password@proxy example:3128",
        "proxy-user:s3cret-password@proxy.example:3128",
        "http://proxy-user:s3cret@password@proxy.example:3128"
    })
    void configureProxy_unusableUrlWithCredentials_logsRedactedUrlWithNoPartOfTheUserInfoInTheLine(String proxyUrl) {
        ReflectionTestUtils.setField(proxyConfig, "httpProxy", proxyUrl);

        List<ILoggingEvent> events = loggedBy(ProxyConfig.class, proxyConfig::configureProxy);

        assertThat(System.getProperty("http.proxyHost")).isNull();
        assertThat(events).hasSize(1).allSatisfy(event -> {
            assertThat(keyValues(event).get("tenant.message").toString()).contains("***@");
            assertThat(asWrittenByEcsEncoder(event).toString())
                .doesNotContain("proxy-user")
                .doesNotContain("password")
                .doesNotContain("s3cret");
        });
    }

    @Test
    void configureProxy_unparseableUrl_setsNoProxyAndLogsOneErrorLineWithTheRedactedUrlAndTheParseReasonAndTheStandInAsItsCause() {
        ReflectionTestUtils.setField(proxyConfig, "httpProxy", "http://proxy-user:s3cret-password@proxy example:3128");

        List<ILoggingEvent> events = loggedBy(ProxyConfig.class, proxyConfig::configureProxy);

        assertThat(System.getProperty("http.proxyHost")).isNull();
        ILoggingEvent line = assertOneLine(events, Level.ERROR, "Failed to parse HTTP_PROXY");
        assertThat(keyValues(line))
            .isEqualTo(Map.of(
                LogFields.EVENT_REASON, "Illegal character in authority",
                LogFields.TENANT_MESSAGE, "proxy http://***@proxy example:3128"));
        assertLogsStandInFor(line, IllegalArgumentException.class);
    }

    @Test
    void configureProxy_portOutOfRange_logsOneErrorLineWithTheUrlAndNoEventReason() {
        ReflectionTestUtils.setField(proxyConfig, "httpProxy", "http://proxy.example:99999");

        List<ILoggingEvent> events = loggedBy(ProxyConfig.class, proxyConfig::configureProxy);

        ILoggingEvent event = assertOneLine(events, Level.ERROR, "Failed to parse HTTP_PROXY");
        assertThat(keyValues(event))
            .isEqualTo(Map.of(LogFields.TENANT_MESSAGE, "proxy http://proxy.example:99999"));
        assertLogsStandInFor(event, IllegalArgumentException.class);
    }

    @Test
    void configureProxy_urlWithoutPort_logsWarningAndLeavesConnectionsDirect() {
        ReflectionTestUtils.setField(proxyConfig, "httpProxy", "http://proxy.example");

        List<ILoggingEvent> events = loggedBy(ProxyConfig.class, proxyConfig::configureProxy);

        assertThat(System.getProperty("http.proxyHost")).isNull();
        assertOneLineWithFields(
            events,
            Level.WARN,
            "Invalid HTTP_PROXY format, expected http://host:port",
            Map.of("tenant.message", "proxy http://proxy.example"));
    }

    @Test
    void configureProxy_validUrl_setsHttpProxyHostAndHttpsProxyPortAndLogsHostAndPort() {
        ProxySelector originalSelector = ProxySelector.getDefault();
        ReflectionTestUtils.setField(proxyConfig, "httpProxy", "http://proxy.example:3128");

        try {
            List<ILoggingEvent> events = loggedBy(ProxyConfig.class, proxyConfig::configureProxy);

            assertThat(System.getProperty("http.proxyHost")).isEqualTo("proxy.example");
            assertThat(System.getProperty("https.proxyPort")).isEqualTo("3128");
            assertOneLineWithFields(
                events,
                Level.INFO,
                "HTTP proxy configured",
                Map.of("tenant.message", "host proxy.example, port 3128"));
        } finally {
            ProxySelector.setDefault(originalSelector);
        }
    }

    @Test
    void redactCredentials_replacesUserInfoAndKeepsSchemeHostAndPort() {
        assertThat(ProxyConfig.redactCredentials("http://user:secret@proxy.example:3128"))
            .isEqualTo("http://***@proxy.example:3128");
    }

    @Test
    void redactCredentials_leavesUrlWithoutCredentialsUnchanged() {
        assertThat(ProxyConfig.redactCredentials("http://proxy.example:3128"))
            .isEqualTo("http://proxy.example:3128");
    }
}
