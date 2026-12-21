package uk.gov.defra.cdp.dynamicsgateway.testsupport;

import com.azure.core.amqp.exception.AmqpException;
import com.azure.messaging.servicebus.ServiceBusErrorSource;
import com.azure.messaging.servicebus.ServiceBusException;

public final class ServiceBusFailures {

  private ServiceBusFailures() {}

  public static ServiceBusException transientSendFailure() {
    return sendFailure(true);
  }

  public static ServiceBusException nonTransientSendFailure() {
    return sendFailure(false);
  }

  private static ServiceBusException sendFailure(boolean transientFailure) {
    return new ServiceBusException(
        new AmqpException(transientFailure, "failure", null, null), ServiceBusErrorSource.SEND);
  }
}
