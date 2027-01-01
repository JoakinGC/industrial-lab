package dev.industriallab.gateway.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.eclipse.milo.opcua.stack.core.types.builtin.StatusCode;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class OpcUaOutageIT extends Scenario {

  @Test
  void aRestartedServerWithAnotherNamespaceIndexIsFollowed() throws Exception {
    startGateway();
    await().until(() -> consumer.lastQualityIs("Level", "GOOD"));
    int index = plant.namespaceIndex();

    Instant cut = Instant.now();
    plant.close();
    await().until(() -> consumer.lastQualityIs("Level", "BAD"));
    await().until(() -> consumer.lastQualityIs("Counter", "BAD"));
    await().until(() -> consumer.statusIs("ONLINE", "DOWN"));
    JsonNode announced = consumer.last("Level").body();
    assertThat(announced.path("value").isNull()).isTrue();
    assertThat(Instant.parse(announced.path("sourceTimestamp").asString())).isAfter(cut);
    int messages = consumer.of("Level").size();
    JsonNode status = status();
    assertThat(link(status, "OPCUA")).isEqualTo("DOWN");
    assertThat(status.path("lastError").path("source").asString()).isEqualTo("OPCUA");
    assertThat(get("/actuator/health").statusCode()).isEqualTo(200);

    try (var restarted = new TestPlant(plantPort, 3)) {
      assertThat(restarted.namespaceIndex()).isEqualTo(index + 3);
      restarted.setLevel(33.0, StatusCode.GOOD, Instant.now());
      await().until(() -> consumer.last("Level").body().path("value").asDouble(0) == 33.0);
      await().until(() -> consumer.statusIs("ONLINE", "UP"));
      awaitMoreCounter(5);
      // Told once, however many attempts it took.
      assertThat(consumer.of("Level").subList(messages, consumer.of("Level").size()))
          .noneMatch(m -> m.quality().equals("BAD"));
      assertThat(status().path("links").path("OPCUA").path("reconnections").asLong())
          .isPositive();
    }
  }

  @Test
  void anExpiredSessionIsReplaced() {
    startGateway();
    awaitMoreCounter(5);
    plant.expireSessions();
    await()
        .until(() -> status().path("links").path("OPCUA").path("reconnections").asLong() >= 1);
    awaitMoreCounter(5);
    assertThat(consumer.lastQualityIs("Counter", "GOOD")).isTrue();
  }

  @Test
  void aServerThatGoesSilentWithoutClosingIsDetected() throws Exception {
    startGateway();
    awaitMoreCounter(5);
    plantProxy.silence();
    await().until(() -> consumer.lastQualityIs("Counter", "BAD"));
    plantProxy.cut();
    plantProxy.open();
    awaitMoreCounter(5);
  }

  @Test
  void itStartsWithoutServerOrBrokerAndTheApiSaysWhy() throws Exception {
    plantProxy.cut();
    brokerProxy.cut();
    startGateway();
    await()
        .until(
            () -> {
              JsonNode links = status().path("links");
              return !links.path("OPCUA").path("lastError").isNull()
                  && !links.path("MQTT").path("lastError").isNull();
            });
    JsonNode status = status();
    assertThat(link(status, "OPCUA")).isEqualTo("DOWN");
    assertThat(link(status, "MQTT")).isEqualTo("DOWN");
    assertThat(status.path("links").path("MQTT").path("lastError").path("message").asString())
        .contains("refused");
    assertThat(status.path("links").path("OPCUA").path("lastError").path("message").asString())
        .contains("refused");
    assertThat(status.path("links").path("OPCUA").path("since").isNull()).isTrue();
    assertThat(tag(status, "Level").path("quality").asString()).isEqualTo("BAD");
    assertThat(get("/actuator/health").statusCode()).isEqualTo(200);

    brokerProxy.open();
    // The good value that a previous run could have left retained is replaced.
    await().until(() -> consumer.lastQualityIs("Level", "BAD"));
    await().until(() -> consumer.statusIs("ONLINE", "DOWN"));
    plantProxy.open();
    await().until(() -> consumer.lastQualityIs("Level", "GOOD"));
    await().until(() -> consumer.statusIs("ONLINE", "UP"));
  }
}
