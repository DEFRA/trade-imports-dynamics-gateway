package uk.gov.defra.cdp.dynamicsgateway.metrics;

import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.function.LongSupplier;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.event.Level;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import uk.gov.defra.cdp.dynamicsgateway.logging.LogFields;

/**
 * Records each call to a dependency as the timer {@code external.call.duration} and the
 * distribution summary {@code external.call.failure} (1 for a failure, 0 for a success), both
 * tagged {@code dependency} and {@code operation}, logs it with the ECS {@code event.*} fields, and
 * records its outcome as the dependency's last call outcome. A failure's line also carries the
 * throwable.
 */
@Slf4j
@Component
public class ExternalCallRecorder {

  static final String DEPENDENCY_TAG = "dependency";

  private final MeterRegistry meterRegistry;
  private final LastCallOutcomes lastCallOutcomes;
  private final LongSupplier nanoTime;

  @Autowired
  public ExternalCallRecorder(MeterRegistry meterRegistry, LastCallOutcomes lastCallOutcomes) {
    this(meterRegistry, lastCallOutcomes, System::nanoTime);
  }

  /**
   * Creates a recorder that times calls by the given clock.
   *
   * @param nanoTime the current time in nanoseconds, as {@link System#nanoTime()} gives it
   */
  public ExternalCallRecorder(
      MeterRegistry meterRegistry, LastCallOutcomes lastCallOutcomes, LongSupplier nanoTime) {
    this.meterRegistry = meterRegistry;
    this.lastCallOutcomes = lastCallOutcomes;
    this.nanoTime = nanoTime;
  }

  /**
   * Runs the call and records it: a success when it returns, a failure when it throws, which is
   * then rethrown.
   *
   * @param call the call made
   * @param action makes the call
   */
  public void measure(ExternalCall call, Runnable action) {
    long startedAt = callStartedAt();
    try {
      action.run();
    } catch (RuntimeException e) {
      recordFailure(call, elapsedSince(startedAt), e);
      throw e;
    }
    recordSuccess(call, elapsedSince(startedAt));
  }

  /**
   * The time a call starts, for {@link #elapsedSince(long)} once it ends. For a call made where
   * {@link #measure} cannot wrap it.
   *
   * @return the current time in nanoseconds
   */
  public long callStartedAt() {
    return nanoTime.getAsLong();
  }

  /**
   * How long a call has taken.
   *
   * @param callStartedAt when the call started, from {@link #callStartedAt()}
   * @return the time since then
   */
  public Duration elapsedSince(long callStartedAt) {
    return Duration.ofNanos(nanoTime.getAsLong() - callStartedAt);
  }

  /**
   * Records a call that succeeded.
   *
   * @param call the call made
   * @param elapsed how long the call took
   */
  public void recordSuccess(ExternalCall call, Duration elapsed) {
    recordMeters(call, elapsed, 0);
    logCall(Level.INFO, call, "success", elapsed, null, "External call succeeded");
    lastCallOutcomes.recordSuccess(call.dependency());
  }

  /**
   * Records a call that failed.
   *
   * @param call the call made
   * @param elapsed how long the call took
   * @param cause why it failed
   */
  public void recordFailure(ExternalCall call, Duration elapsed, Throwable cause) {
    recordMeters(call, elapsed, 1);
    logCall(Level.WARN, call, "failure", elapsed, cause, "External call failed");
    lastCallOutcomes.recordFailure(call.dependency());
  }

  private void recordMeters(ExternalCall call, Duration elapsed, int failure) {
    Tags tags =
        Tags.of(DEPENDENCY_TAG, call.dependency().tagValue(), "operation", call.operation());
    Timer.builder("external.call.duration").tags(tags).register(meterRegistry).record(elapsed);
    DistributionSummary.builder("external.call.failure")
        .tags(tags)
        .register(meterRegistry)
        .record(failure);
  }

  private static void logCall(
      Level level,
      ExternalCall call,
      String outcome,
      Duration elapsed,
      Throwable cause,
      String message) {
    String action = call.dependency().tagValue() + "/" + call.operation();
    LoggingEventBuilder line =
        log.atLevel(level)
            .addKeyValue(LogFields.EVENT_CATEGORY, "external-call")
            .addKeyValue(LogFields.EVENT_ACTION, action)
            .addKeyValue(LogFields.EVENT_OUTCOME, outcome)
            .addKeyValue(LogFields.EVENT_DURATION, elapsed.toNanos());
    if (cause != null) {
      line.addKeyValue(LogFields.ERROR_TYPE, cause.getClass().getName());
      if (cause.getMessage() != null) {
        line.addKeyValue(LogFields.ERROR_MESSAGE, cause.getMessage());
      }
    }
    line.log(message);
  }
}
