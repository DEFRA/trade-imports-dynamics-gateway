package uk.gov.defra.cdp.dynamicsgateway.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedConsole.captureSystemOutWhileLoggerAt;

import ch.qos.logback.classic.Level;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import uk.gov.defra.cdp.dynamicsgateway.testsupport.CapturedConsole;
import uk.gov.defra.cdp.dynamicsgateway.testsupport.FailingHealthCheckConfig;

class HealthCheckConfigIT extends IntegrationBase {

    @Autowired private TestRestTemplate restTemplate;

    @Test
    void healthEndpoint_isAccessible() {
        ResponseEntity<String> response = restTemplate.getForEntity("/health", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getContentType()).isNotNull();
        assertThat(response.getHeaders().getContentType().toString())
            .containsAnyOf("application/json", "application/vnd.spring-boot.actuator.v3+json");
        assertThat(response.getBody()).contains("\"status\":\"UP\"");
    }

    @Test
    void healthEndpoint_respondsQuickly() {
        long startTime = System.currentTimeMillis();

        ResponseEntity<String> response = restTemplate.getForEntity("/health", String.class);

        long duration = System.currentTimeMillis() - startTime;

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(duration)
            .as("Health check should respond quickly without database connectivity checks")
            .isLessThan(1000L);
    }

    @Test
    void healthEndpoint_noDetailsExposed() {
        ResponseEntity<String> response = restTemplate.getForEntity("/health", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).doesNotContain("components").doesNotContain("details");
    }

    @Test
    void healthEndpoint_atRootPath() {
        ResponseEntity<String> response = restTemplate.getForEntity("/health", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> oldPath = restTemplate.getForEntity("/actuator/health", String.class);
        assertThat(oldPath.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/info", "/metrics", "/env", "/actuator"})
    void endpoint_notAccessible(String path) {
        ResponseEntity<String> response = restTemplate.getForEntity(path, String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Nested
    @AutoConfigureMockMvc
    @Import(FailingHealthCheckConfig.class)
    class WithAFailingHealthCheck {

        @Autowired private MockMvc mockMvcWithFailingHealthCheck;

        @Test
        void healthEndpoint_shouldWriteOnlyTheHealthCheckWarning_whenAHealthCheckFails()
                throws Exception {
            CapturedConsole console =
                captureSystemOutWhileLoggerAt(
                    "org.springframework.web",
                    Level.DEBUG,
                    () -> {
                        mockMvcWithFailingHealthCheck
                            .perform(get("/health"))
                            .andExpect(status().isServiceUnavailable());
                        mockMvcWithFailingHealthCheck
                            .perform(get("/actuator/info"))
                            .andExpect(status().isNotFound());
                    });

            assertThat(console.jsonLines())
                .extracting(line -> line.path("url").path("path").asString())
                .contains("/actuator/info");
            assertThat(console.jsonLines())
                .filteredOn(line -> line.path("url").path("path").asString().equals("/health"))
                .extracting(
                    line -> line.path("log.level").asString(), line -> line.path("message").asString())
                .containsExactly(tuple("WARN", "Health check failed"));
        }
    }
}
