package dev.industriallab.gateway.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.eclipse.milo.opcua.stack.core.types.builtin.StatusCode;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class DataFlowIT extends Scenario {

  @Test
  void aValueArrivesWithItsTimestampQualityAndUnit() throws Exception {
    var measured = Instant.parse("2026-01-02T03:04:05.678901200Z");
    plant.setLevel(71.25, StatusCode.GOOD, measured);
    startGateway();
    await().until(() -> consumer.lastQualityIs("Level", "GOOD"));
    assertThat(consumer.last("Level").body())
        .isEqualTo(
            JSON.readTree(
                """
                {"value":71.25,"quality":"GOOD","sourceTimestamp":"2026-01-02T03:04:05.678901200Z",
                 "unit":"%"}"""));
    assertThat(consumer.last("Counter").body().path("unit").isNull()).isTrue();

    Instant failed = measured.plusSeconds(1);
    plant.setLevel(99.0, StatusCode.BAD, failed);
    await().until(() -> consumer.lastQualityIs("Level", "BAD"));
    assertThat(consumer.last("Level").body().path("value").isNull()).isTrue();
    assertThat(consumer.last("Level").body().path("sourceTimestamp").asString())
        .isEqualTo(failed.toString());

    plant.setLevel(12.5, StatusCode.UNCERTAIN, failed);
    await().until(() -> consumer.lastQualityIs("Level", "UNCERTAIN"));
    assertThat(consumer.last("Level").body().path("value").asDouble()).isEqualTo(12.5);

    // Somebody who arrives now gets the last value and the status without waiting.
    try (var late = new Consumer(TestBroker.shared(), site)) {
      await().until(() -> late.last("Level") != null && late.last("$status") != null);
      assertThat(late.of("Level").getFirst().retained()).isTrue();
      assertThat(late.of("Level").getFirst().quality()).isEqualTo("UNCERTAIN");
      assertThat(late.statusIs("ONLINE", "UP")).isTrue();
    }
  }

  @Test
  void theApiTellsTheWholeState() throws Exception {
    startGateway();
    awaitLinks("UP", "UP");
    awaitMoreCounter(5);
    JsonNode status = status();
    assertThat(status.path("site").asString()).isEqualTo(site);
    assertThat(status.path("messages").path("published").asLong()).isPositive();
    assertThat(status.path("messages").path("discarded").asLong()).isZero();
    assertThat(status.path("buffer").path("maxBytes").asLong()).isPositive();
    assertThat(status.path("links").path("OPCUA").path("reconnections").asLong()).isZero();
    assertThat(status.path("lastError").isNull()).isTrue();
    assertThat(tag(status, "Level").properties().stream().map(Map.Entry::getKey))
        .containsExactly(
            "tag", "label", "topic", "nodeId", "namespaceUri", "unit", "samplingIntervalMs", "value",
            "quality", "sourceTimestamp", "error");
    assertThat(tag(status, "Level").path("value").asDouble()).isEqualTo(50.0);
    assertThat(tag(status, "Level").path("topic").asString()).isEqualTo("lab/" + site + "/Level");

    assertThat(get("/actuator/health").statusCode()).isEqualTo(200);
    assertThat(get("/probe.txt").body()).contains("static content");
    assertThat(get("/api/nope").statusCode()).isEqualTo(404);

    HttpResponse<Stream<String>> stream =
        HTTP.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + httpPort + "/api/stream"))
                .build(),
            HttpResponse.BodyHandlers.ofLines());
    try (Stream<String> lines = stream.body()) {
      List<String> received = lines.filter(line -> !line.isEmpty()).limit(3).toList();
      assertThat(received).allMatch(line -> line.startsWith("data:"));
      assertThat(received.stream().map(line -> JSON.readTree(line.substring(5)))
              .map(event -> event.path("timestamp").asString()).distinct())
          .hasSize(3);
      assertThat(JSON.readTree(received.getFirst().substring(5)).propertyNames())
          .containsExactlyElementsOf(status.propertyNames());
    }
  }

  @Test
  void aTagThatDoesNotExistIsReportedAndDoesNotStopTheRest() {
    startGateway(
        "--gateway.tags[2].node-id=s=Missing",
        "--gateway.tags[2].topic=Line/Missing",
        "--gateway.tags[2].label=Nivel",
        "--gateway.tags[3].node-id=s=Level",
        "--gateway.tags[3].topic=Elsewhere",
        "--gateway.tags[3].namespace-uri=urn:industrial-lab:nowhere");
    await().until(() -> consumer.lastQualityIs("Counter", "GOOD"));
    await().until(() -> consumer.last("Line/Missing") != null && consumer.last("Elsewhere") != null);
    assertThat(consumer.last("Line/Missing").quality()).isEqualTo("BAD");
    JsonNode status = status();
    assertThat(tag(status, "Line.Missing").path("label").asString()).isEqualTo("Nivel");
    assertThat(tag(status, "Elsewhere").path("label").isNull()).isTrue();
    assertThat(tag(status, "Line.Missing").path("error").asString()).contains("Bad_NodeIdUnknown");
    assertThat(tag(status, "Elsewhere").path("error").asString()).contains("nowhere");
    assertThat(link(status, "OPCUA")).isEqualTo("UP");
  }
}
