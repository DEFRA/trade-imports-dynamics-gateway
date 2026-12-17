package uk.gov.defra.cdp.dynamicsgateway.testsupport;

import ch.qos.logback.classic.Level;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

public final class CapturedConsole implements AutoCloseable {

  private static final ObjectMapper JSON = new ObjectMapper();

  private final ByteArrayOutputStream captured = new ByteArrayOutputStream();
  private final PrintStream originalOut = System.out;

  private CapturedConsole() {
    System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
  }

  public static CapturedConsole captureSystemOut() {
    return new CapturedConsole();
  }

  public static CapturedConsole captureSystemOutWhileLoggerAt(
      String loggerName, Level level, CapturedLogs.ThrowingRunnable action) throws Exception {
    CapturedConsole console = captureSystemOut();
    try (console) {
      CapturedLogs.runWithLoggerAt(loggerName, level, action);
    }
    return console;
  }

  public String text() {
    return captured.toString(StandardCharsets.UTF_8);
  }

  public List<JsonNode> jsonLines() {
    return Arrays.stream(completeLinesWritten().split("\n"))
        .filter(line -> line.trim().startsWith("{"))
        .map(CapturedConsole::parsed)
        .toList();
  }

  public Optional<JsonNode> firstJsonLine(Predicate<JsonNode> matches) {
    return jsonLines().stream().filter(matches).findFirst();
  }

  public Optional<JsonNode> firstJsonLineWithMessage(String message) {
    return firstJsonLine(line -> line.path("message").asText().equals(message));
  }

  private String completeLinesWritten() {
    String text = text();
    return text.substring(0, text.lastIndexOf('\n') + 1);
  }

  @Override
  public void close() {
    System.setOut(originalOut);
  }

  private static JsonNode parsed(String line) {
    try {
      return JSON.readTree(line);
    } catch (JsonProcessingException e) {
      throw new UncheckedIOException(e);
    }
  }
}
