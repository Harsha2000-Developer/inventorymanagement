package com.ecommerce.inventorymanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ecommerce.inventorymanagement.event.KafkaTopics;
import com.ecommerce.inventorymanagement.event.outgoing.InventoryEvents;
import com.ecommerce.inventorymanagement.repository.ProductCopyRepository;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Inventory's part of the checkout saga against real Postgres and Kafka: product events build the
 * local catalog, reservation commands change stock and are answered on {@code inventory.v1},
 * duplicates are ignored and poison messages end up in the dead-letter topic.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class InventorySagaIntegrationTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private KafkaTemplate<String, String> kafka;
    @Autowired
    private KafkaAdmin kafkaAdmin;
    @Autowired
    private ProductCopyRepository productCopyRepository;
    @Autowired
    private JsonMapper json;
    @MockitoBean
    private JwtDecoder jwtDecoder;

    private final ConcurrentLinkedQueue<ConsumerRecord<String, String>> received = new ConcurrentLinkedQueue<>();
    private KafkaConsumer<String, String> consumer;
    private Thread poller;
    private volatile boolean polling = true;

    @BeforeAll
    void startReading() {
        consumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaAdmin.getConfigurationProperties().get("bootstrap.servers"),
                ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest"), new StringDeserializer(), new StringDeserializer());
        consumer.subscribe(List.of(KafkaTopics.INVENTORY,
                KafkaTopics.deadLetter(KafkaTopics.INVENTORY_COMMANDS, "inventorymanagement")));
        poller = Thread.ofVirtual().start(() -> {
            while (polling) {
                consumer.poll(Duration.ofMillis(200)).forEach(received::add);
            }
            consumer.close();
        });
    }

    @AfterAll
    void stopReading() throws InterruptedException {
        polling = false;
        poller.join(5000);
    }

    @Test
    void reservesCommitsAndRejectsThroughKafka() throws Exception {
        UUID lamp = UUID.randomUUID();
        publish(KafkaTopics.PRODUCTS, lamp, "com.ecommerce.products.ProductCreated",
                "{\"productId\":\"%s\",\"name\":\"Lamp\",\"price\":9.99,\"active\":true,\"revision\":0}".formatted(lamp));
        await().atMost(Duration.ofSeconds(20)).until(() -> productCopyRepository.existsById(lamp));

        mvc.perform(put("/api/v1/inventory/" + lamp).with(admin()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"available\":3}"))
                .andExpect(status().isOk());

        UUID first = UUID.randomUUID();
        String reserve = "{\"orderId\":\"%s\",\"items\":[{\"productId\":\"%s\",\"quantity\":2}]}";
        UUID commandId = publish(KafkaTopics.INVENTORY_COMMANDS, first, "com.ecommerce.inventory.ReserveStock",
                reserve.formatted(first, lamp));
        assertThat(reply(first, InventoryEvents.STOCK_RESERVED)).isNotNull();

        // The same command delivered again is skipped: stock stays at 1.
        publishWithId(commandId, KafkaTopics.INVENTORY_COMMANDS, first, "com.ecommerce.inventory.ReserveStock",
                reserve.formatted(first, lamp));

        UUID second = UUID.randomUUID();
        publish(KafkaTopics.INVENTORY_COMMANDS, second, "com.ecommerce.inventory.ReserveStock",
                reserve.formatted(second, lamp));
        JsonNode rejected = reply(second, InventoryEvents.STOCK_REJECTED);
        assertThat(rejected.get("data").get("reason").asString()).isEqualTo("OUT_OF_STOCK");

        publish(KafkaTopics.INVENTORY_COMMANDS, first, "com.ecommerce.inventory.CommitReservation",
                "{\"orderId\":\"%s\"}".formatted(first));
        assertThat(reply(first, InventoryEvents.RESERVATION_COMMITTED)).isNotNull();

        mvc.perform(get("/api/v1/inventory/" + lamp).with(admin()))
                .andExpect(jsonPath("$.available").value(1))
                .andExpect(jsonPath("$.reserved").value(0));
        mvc.perform(get("/api/v1/inventory/reservations/" + first).with(admin()))
                .andExpect(jsonPath("$.status").value("COMMITTED"));
        assertThat(received.stream().filter(record -> record.key().equals(first.toString())
                && record.topic().equals(KafkaTopics.INVENTORY)).count()).isEqualTo(2);
    }

    @Test
    void poisonMessagesGoToTheDeadLetterTopic() {
        UUID order = UUID.randomUUID();
        kafka.send(KafkaTopics.INVENTORY_COMMANDS, order.toString(), "this is not json");

        await().atMost(Duration.ofSeconds(30)).until(() -> received.stream().anyMatch(record ->
                record.topic().endsWith(".dlt") && order.toString().equals(record.key())));
    }

    private UUID publish(String topic, UUID key, String type, String data) {
        return publishWithId(UUID.randomUUID(), topic, key, type, data);
    }

    private UUID publishWithId(UUID id, String topic, UUID key, String type, String data) {
        String value = """
                {"id":"%s","type":"%s","source":"/test","subject":"%s","time":"2026-12-05T12:00:00Z",
                 "dataVersion":1,"data":%s}""".formatted(id, type, key, data);
        kafka.send(topic, key.toString(), value).join();
        return id;
    }

    private JsonNode reply(UUID order, String type) {
        return await().atMost(Duration.ofSeconds(30)).until(() -> received.stream()
                .filter(record -> record.topic().equals(KafkaTopics.INVENTORY) && order.toString().equals(record.key()))
                .map(record -> json.readTree(record.value()))
                .filter(event -> type.equals(event.get("type").asString()))
                .findFirst().orElse(null), java.util.Objects::nonNull);
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor admin() {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }
}
