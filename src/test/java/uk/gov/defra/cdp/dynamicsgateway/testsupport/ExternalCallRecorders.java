package uk.gov.defra.cdp.dynamicsgateway.testsupport;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import uk.gov.defra.cdp.dynamicsgateway.metrics.ExternalCallRecorder;
import uk.gov.defra.cdp.dynamicsgateway.metrics.LastCallOutcomes;

public final class ExternalCallRecorders {

  private ExternalCallRecorders() {}

  public static ExternalCallRecorder discarding() {
    return new ExternalCallRecorder(new SimpleMeterRegistry(), new LastCallOutcomes());
  }
}
