package uk.gov.defra.cdp.dynamicsgateway.integration;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class UnknownPathIT extends IntegrationBase {

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    void unknownPath_shouldAnswerNotFoundWithNoBody() {
        ResponseEntity<String> response = restTemplate.getForEntity("/no-such-path", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isNull();
    }
}
