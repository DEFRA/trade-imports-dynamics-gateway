package uk.gov.defra.cdp.dynamicsgateway.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;
import org.springframework.test.json.JsonAssert;
import org.springframework.test.json.JsonCompareMode;
import uk.gov.defra.cdp.dynamicsgateway.notification.outbox.OutboxEvent;

@JsonTest
class PimsPayloadContractTest {

    @Autowired
    private ObjectMapper bootObjectMapper;

    private PimsPayloadMapper mapper;

    @BeforeEach
    void setUp() {
        mapper = PimsPayloadMappers.real(bootObjectMapper);
    }

    @Test
    void mapToV1_shouldWriteTheCommittedV010PayloadForTheBackendFixture() throws Exception {
        assertPayloadMatches(mapper::mapToV1, "/gbn-ag/pims-v0.1.0-from-backend.json");
    }

    @Test
    void mapToV2_shouldWriteTheCommittedV020PayloadForTheBackendFixture() throws Exception {
        assertPayloadMatches(mapper::mapToV2, "/gbn-ag/pims-v0.2.0-from-backend.json");
    }

    @Test
    void mapToV3_shouldWriteTheCommittedV030PayloadForTheBackendFixture() throws Exception {
        assertPayloadMatches(mapper::mapToV3, "/gbn-ag/pims-v0.3.0-from-backend.json");
    }

    @Test
    void mapToV4_shouldWriteTheCommittedV040PayloadForTheBackendFixture() throws Exception {
        assertPayloadMatches(mapper::mapToV4, "/gbn-ag/pims-v0.4.0-from-backend.json");
    }

    private void assertPayloadMatches(Function<OutboxEvent, String> mapToPayload, String expectedPath)
            throws IOException {
        OutboxEvent event = mapper.parse(
            bootObjectMapper.readTree(PimsFixtures.read(PimsFixtures.BACKEND_NOTIFICATION)));

        JsonAssert.comparator(JsonCompareMode.STRICT)
            .assertIsMatch(PimsFixtures.read(expectedPath), mapToPayload.apply(event));
    }
}
