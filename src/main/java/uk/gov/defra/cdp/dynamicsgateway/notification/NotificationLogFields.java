package uk.gov.defra.cdp.dynamicsgateway.notification;

import org.slf4j.spi.LoggingEventBuilder;
import uk.gov.defra.cdp.dynamicsgateway.logging.LogFields;

/** The log fields a line about one notification carries. */
public final class NotificationLogFields {

  public static final String ASB_MESSAGE_ID = "asbMessageId";
  public static final String SQS_MESSAGE_ID = "sqsMessageId";

  private NotificationLogFields() {}

  /**
   * Adds the notification reference the aggregate ID names to the line.
   *
   * @param line the line to add the field to
   * @param aggregateId the aggregate ID, or null
   * @return the line
   */
  public static LoggingEventBuilder withNotification(LoggingEventBuilder line, String aggregateId) {
    return LogFields.withReference(line, NotificationReference.fromAggregateId(aggregateId));
  }
}
