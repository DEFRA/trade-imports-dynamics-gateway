package uk.gov.defra.cdp.dynamicsgateway.filter;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.core.spi.FilterReply;
import java.util.Map;
import org.junit.jupiter.api.Test;

class HealthCheckFilterTest {

    private final HealthCheckFilter filter = new HealthCheckFilter();

    @Test
    void decide_shouldReturnNeutral_whenUrlPathIsAbsentFromMdc() {
        assertThat(filter.decide(eventWithMdc(Map.of()))).isEqualTo(FilterReply.NEUTRAL);
    }

    @Test
    void decide_shouldReturnDeny_whenUrlPathIsHealth() {
        LoggingEvent event = eventWithMdc(Map.of("url.path", "/health"));

        assertThat(filter.decide(event)).isEqualTo(FilterReply.DENY);
    }

    @Test
    void decide_shouldReturnNeutral_whenOnlyUrlFullNamesHealth() {
        LoggingEvent event = eventWithMdc(Map.of("url.full", "http://localhost:8080/health"));

        assertThat(filter.decide(event)).isEqualTo(FilterReply.NEUTRAL);
    }

    @Test
    void decide_shouldReturnNeutral_whenUrlPathIsAnotherPath() {
        LoggingEvent event = eventWithMdc(Map.of("url.path", "/notifications"));

        assertThat(filter.decide(event)).isEqualTo(FilterReply.NEUTRAL);
    }

    private static LoggingEvent eventWithMdc(Map<String, String> mdc) {
        LoggerContext context = new LoggerContext();
        Logger logger = context.getLogger(HealthCheckFilterTest.class);
        LoggingEvent event =
            new LoggingEvent(Logger.class.getName(), logger, Level.INFO, "Request", null, null);
        event.setMDCPropertyMap(mdc);
        return event;
    }
}
