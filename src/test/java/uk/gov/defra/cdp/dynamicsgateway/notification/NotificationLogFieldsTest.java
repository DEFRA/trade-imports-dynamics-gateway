package uk.gov.defra.cdp.dynamicsgateway.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.keyValues;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.loggedBy;

import ch.qos.logback.classic.spi.ILoggingEvent;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

class NotificationLogFieldsTest {

  private static final Logger LOG = LoggerFactory.getLogger(NotificationLogFieldsTest.class);

  @Test
  void withNotification_shouldPutTheBareReferenceInEventReference_andTheNamedValuesInTenantMessage() {
    ILoggingEvent line =
        loggedBy(
                NotificationLogFieldsTest.class,
                () ->
                    NotificationLogFields.withNotification(
                            LOG.atInfo(),
                            "Imports.Notification.GBN-AG.CHEDA.GB.2026.1234567",
                            "messageId",
                            "m-1",
                            "receiveCount",
                            2)
                        .log("Received"))
            .getFirst();

    assertThat(keyValues(line))
        .isEqualTo(
            Map.of(
                "event.reference", "CHEDA.GB.2026.1234567",
                "tenant.message", "messageId m-1, receiveCount 2"));
  }

  @Test
  void withNotification_shouldAddNoField_whenThereIsNoAggregateIdAndNoNamedValue() {
    ILoggingEvent line =
        loggedBy(
                NotificationLogFieldsTest.class,
                () -> NotificationLogFields.withNotification(LOG.atInfo(), null).log("Received"))
            .getFirst();

    assertThat(keyValues(line)).isEmpty();
  }
}
