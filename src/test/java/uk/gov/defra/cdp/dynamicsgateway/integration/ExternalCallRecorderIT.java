package uk.gov.defra.cdp.dynamicsgateway.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;

import com.azure.messaging.servicebus.ServiceBusMessage;
import com.azure.messaging.servicebus.ServiceBusSenderClient;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedConsole;

class ExternalCallRecorderIT extends IntegrationBase {

  private static final String SEND_ACTION = "azure-service-bus/send-message";

  @MockitoSpyBean private ServiceBusSenderClient senderClient;

  @Test
  void theConsoleWritesTheSendLineWithTheRequestContextAndEventFieldsNested() {
    doNothing().when(senderClient).sendMessage(any(ServiceBusMessage.class));

    CapturedConsole console = consoleWhilePosting("call-line-session", "trace-from-the-caller");

    JsonNode send = sendLine(console);

    assertPostedEventRequestFieldsNested(send, "trace-from-the-caller");
    assertThat(send.has("event.category")).isFalse();
    assertThat(send.path("event").path("category").asString()).isEqualTo("external-call");
    assertThat(send.path("event").path("outcome").asString()).isEqualTo("success");
    assertThat(send.path("event").path("duration").isIntegralNumber()).isTrue();
  }

  @Test
  void theConsoleWritesAFailedSendLineWithTheCauseAsErrorTypeAndMessage() {
    doThrow(new IllegalStateException("sender disposed"))
        .when(senderClient)
        .sendMessage(any(ServiceBusMessage.class));

    CapturedConsole console = consoleWhilePosting("call-line-session", "trace-of-a-failed-send");

    JsonNode failedSend = sendLine(console);

    assertThat(failedSend.path("event").path("outcome").asString()).isEqualTo("failure");
    assertThat(failedSend.path("error.type").asString()).isEqualTo("java.lang.IllegalStateException");
    assertThat(failedSend.path("error.message").asString()).isEqualTo("sender disposed");
    assertThat(failedSend.has("error.stack_trace")).isFalse();
    assertThat(failedSend.has("event.category")).isFalse();
  }

  private static JsonNode sendLine(CapturedConsole console) {
    return console
        .firstJsonLine(line -> SEND_ACTION.equals(line.path("event").path("action").asString()))
        .orElseThrow(() -> new AssertionError("No console line has event.action " + SEND_ACTION));
  }
}
