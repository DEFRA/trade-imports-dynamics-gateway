package uk.gov.defra.cdp.dynamicsgateway.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.EmfDocuments.dimensionSetsOf;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.EmfDocuments.namespaceOf;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.assertOneLineWithFieldsAndCause;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedLogs.loggedBy;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.EmfDocuments.unitOf;

import ch.qos.logback.classic.Level;
import com.fasterxml.jackson.databind.JsonNode;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.FunctionTimer;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.LongTaskTimer;
import io.micrometer.core.instrument.MockClock;
import io.micrometer.core.instrument.TimeGauge;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.binder.BaseUnits;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import software.amazon.cloudwatchlogs.emf.exception.InvalidDimensionException;
import uk.gov.defra.cdp.dynamicsgateway.logging.NamedValuesText;

class EmfMeterRegistryTest {

  private static final String NAMESPACE = "trade-imports-dynamics-gateway";
  private static final Duration STEP = Duration.ofMinutes(1);

  private final MockClock clock = new MockClock();
  private final CapturingEmfEnvironment emf = new CapturingEmfEnvironment();
  private final EmfMeterRegistry registry =
      new EmfMeterRegistry(NAMESPACE, STEP, clock, emf::metricsLogger);

  @Test
  void publish_writesEveryTimerValueInMillisecondsWithItsTagsAsTheOnlyDimensions() {
    Timer timer =
        Timer.builder("external.call.duration")
            .tags("dependency", "azure-service-bus", "operation", "send-message")
            .register(registry);
    timer.record(Duration.ofMillis(2));
    timer.record(Duration.ofMillis(5));

    registry.publish();

    JsonNode document = onlyDocumentFor("external.call.duration");
    assertThat(namespaceOf(document)).isEqualTo(NAMESPACE);
    assertThat(unitOf(document)).isEqualTo("Milliseconds");
    assertThat(dimensionSetsOf(document)).hasSize(1);
    assertThat(dimensionSetsOf(document).getFirst())
        .containsExactlyInAnyOrder("dependency", "operation");
    assertThat(document.path("dependency").asText()).isEqualTo("azure-service-bus");
    assertThat(document.path("operation").asText()).isEqualTo("send-message");
    assertThat(valuesOf(document, "external.call.duration")).containsExactly(2.0, 5.0);
  }

  @Test
  void publish_writesATimerOnlyWhenValuesWereRecordedSinceTheLastPublish() {
    Timer.builder("service.get.time").register(registry).record(Duration.ofMillis(1));
    registry.publish();

    registry.publish();

    assertThat(emf.documentsFor("service.get.time")).hasSize(1);
  }

  @Test
  void publish_writesEveryDistributionSummaryValueAsACount_whenItHasNoBaseUnit() {
    DistributionSummary summary =
        DistributionSummary.builder("external.call.failure")
            .tags("dependency", "sqs", "operation", "receive-message")
            .register(registry);
    summary.record(0);
    summary.record(1);

    registry.publish();

    JsonNode document = onlyDocumentFor("external.call.failure");
    assertThat(unitOf(document)).isEqualTo("Count");
    assertThat(valuesOf(document, "external.call.failure")).containsExactly(0.0, 1.0);
  }

  @Test
  void publish_writesACountersCountForTheLastMinute() {
    Counter counter = Counter.builder("notification.message").tag("outcome", "forwarded").register(registry);
    counter.increment();
    counter.increment();
    clock.add(STEP);

    registry.publish();

    JsonNode document = onlyDocumentFor("notification.message");
    assertThat(unitOf(document)).isEqualTo("Count");
    assertThat(valuesOf(document, "notification.message")).containsExactly(2.0);
  }

  @Test
  void publish_writesAFiniteGaugeAndSkipsANaNOne() {
    AtomicInteger available = new AtomicInteger(1);
    Gauge.builder("external.dependency.available", available, AtomicInteger::get)
        .tag("dependency", "azure-service-bus")
        .register(registry);
    Gauge.builder("unknown.gauge", () -> Double.NaN).register(registry);

    registry.publish();

    assertThat(valuesOf(onlyDocumentFor("external.dependency.available"), "external.dependency.available"))
        .containsExactly(1.0);
    assertThat(emf.documentsFor("unknown.gauge")).isEmpty();
  }

  @Test
  void publish_writesAGaugeInBytes_whenItsBaseUnitIsBytes() {
    Gauge.builder("jvm.memory.used", () -> 2048)
        .baseUnit(BaseUnits.BYTES)
        .tag("area", "heap")
        .register(registry);

    registry.publish();

    JsonNode document = onlyDocumentFor("jvm.memory.used");
    assertThat(unitOf(document)).isEqualTo("Bytes");
    assertThat(valuesOf(document, "jvm.memory.used")).containsExactly(2048.0);
  }

  @Test
  void publish_writesAGaugeWithNoUnit_whenItHasNoBaseUnit() {
    Gauge.builder("external.dependency.available", () -> 1).register(registry);

    registry.publish();

    assertThat(unitOf(onlyDocumentFor("external.dependency.available"))).isEqualTo("None");
  }

  @Test
  void publish_writesAMeterWithNoTagsUnderAnEmptyDimensionSet() {
    Timer.builder("service.list.time").register(registry).record(Duration.ofMillis(3));

    registry.publish();

    assertThat(dimensionSetsOf(onlyDocumentFor("service.list.time"))).containsExactly(List.of());
  }

  @Test
  void publish_splitsMoreThan100ValuesAcrossDocuments() {
    Timer timer = Timer.builder("external.call.duration").register(registry);
    IntStream.rangeClosed(1, 150).forEach(each -> timer.record(Duration.ofMillis(each)));

    registry.publish();

    List<JsonNode> documents = emf.documentsFor("external.call.duration");
    assertThat(documents).hasSize(2);
    List<Double> published = new ArrayList<>();
    documents.forEach(document -> published.addAll(valuesOf(document, "external.call.duration")));
    assertThat(published).hasSize(150);
  }

  @Test
  void publish_stillWritesTheOtherMeters_whenOneCannotBePublished() {
    Counter.builder("bad.dimension").tag("action", " ").register(registry).increment();
    Timer.builder("service.create.time").register(registry).record(Duration.ofMillis(4));
    clock.add(STEP);

    registry.publish();

    assertThat(emf.documentsFor("bad.dimension")).isEmpty();
    assertThat(emf.documentsFor("service.create.time")).hasSize(1);
  }

  @Test
  void publish_shouldLogTheMeterNameAndTheCause_whenItCannotBePublished() {
    Counter counter = Counter.builder("bad.dimension").tag("action", " ").register(registry);
    counter.increment();
    clock.add(STEP);

    assertOneLineWithFieldsAndCause(
        loggedBy(EmfMeterRegistry.class, registry::publish),
        Level.WARN,
        "Could not publish meter",
        Map.of("tenant.message", NamedValuesText.of("meter", counter.getId().getName())),
        InvalidDimensionException.class,
        "Dimension value cannot be empty");
  }

  @Test
  void publish_writesADistributionSummaryWithNoUnit_whenItsBaseUnitIsNotBytes() {
    DistributionSummary.builder("send.wait").baseUnit("seconds").register(registry).record(3);

    registry.publish();

    assertThat(unitOf(onlyDocumentFor("send.wait"))).isEqualTo("None");
  }

  @Test
  void publish_skipsLongTaskTimersFunctionCountersFunctionTimersAndTimeGauges() {
    LongTaskTimer.builder("long.task.timer").register(registry).start();
    FunctionCounter.builder("function.counter", new AtomicInteger(5), AtomicInteger::get)
        .register(registry);
    FunctionTimer.builder(
            "function.timer",
            new AtomicInteger(5),
            AtomicInteger::get,
            AtomicInteger::get,
            TimeUnit.MILLISECONDS)
        .register(registry);
    TimeGauge.builder("process.uptime", () -> 5, TimeUnit.SECONDS).register(registry);
    clock.add(STEP);

    registry.publish();

    assertThat(emf.documents()).isEmpty();
  }

  private JsonNode onlyDocumentFor(String metricName) {
    List<JsonNode> documents = emf.documentsFor(metricName);
    assertThat(documents).hasSize(1);
    return documents.getFirst();
  }

  private static List<Double> valuesOf(JsonNode document, String metricName) {
    JsonNode values = document.path(metricName);
    if (!values.isArray()) {
      return List.of(values.asDouble());
    }
    List<Double> doubles = new ArrayList<>();
    values.forEach(value -> doubles.add(value.asDouble()));
    return doubles;
  }
}
