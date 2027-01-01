package dev.industriallab.simulator.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Set;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;

class HttpApiIT extends SimulatorIT {

  private static final String LEVEL = "PumpStation1.Tank.Level";

  private JsonNode state() {
    Response response = http("GET", "/api/state", null);
    assertThat(response.status()).isEqualTo(200);
    return response.body();
  }

  private static JsonNode tag(JsonNode state, String id) {
    return StreamSupport.stream(state.path("tags").spliterator(), false)
        .filter(t -> t.path("tag").asString().equals(id))
        .findFirst()
        .orElseThrow();
  }

  @Test
  void stateHasEveryTagWithUnitQualityAndTimestamp() {
    JsonNode state = state();
    assertThat(state.path("mode").asString()).isEqualTo("LIVE");
    assertThat(state.path("tags").size()).isEqualTo(12);
    assertThat(state.path("faults").isEmpty()).isTrue();
    JsonNode level = tag(state, LEVEL);
    assertThat(level.path("value").isNumber()).isTrue();
    assertThat(level.path("unit").asString()).isEqualTo("%");
    assertThat(level.path("quality").asString()).isEqualTo("GOOD");
    assertThat(level.path("sourceTimestamp").asString()).matches("\\d{4}-.*Z");
  }

  @Test
  void faultsAreListedAppliedAndRemoved() {
    String id = addFault("{\"type\":\"BAD_QUALITY\",\"target\":\"" + LEVEL + "\"}");
    JsonNode state = state();
    assertThat(state.path("faults").path(0).path("id").asString()).isEqualTo(id);
    assertThat(tag(state, LEVEL).path("quality").asString()).isEqualTo("BAD");
    assertThat(tag(state, LEVEL).path("value").isNull()).isTrue();
    assertThat(tag(state, LEVEL).path("actualValue").isNumber()).isTrue();
    assertThat(http("GET", "/api/faults", null).body()).isEqualTo(state.path("faults"));

    removeFault(id);
    assertThat(tag(state(), LEVEL).path("quality").asString()).isEqualTo("GOOD");

    addFault("{\"type\":\"PUMP_TRIP\",\"target\":\"PumpStation1.Pump1\"}");
    addFault("{\"type\":\"SENSOR_NOISE\",\"target\":\"*\"}");
    assertThat(http("DELETE", "/api/faults", null).status()).isEqualTo(204);
    assertThat(http("GET", "/api/faults", null).body().isEmpty()).isTrue();
  }

  @Test
  void writableTagsCanBeWritten() {
    Response response = http("POST", "/api/tags/PumpStation1.AutoMode", "{\"value\":false}");
    assertThat(response.status()).isEqualTo(200);
    assertThat(response.body().path("value").asBoolean(true)).isFalse();
    assertThat(tag(state(), "PumpStation1.AutoMode").path("value").asBoolean(true)).isFalse();
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      quoteCharacter = '`',
      value = {
        "POST | /api/tags/PumpStation1.Nope | {\"value\":true} | 404 | There is no tag",
        "POST | /api/tags/PumpStation1.Inflow | {\"value\":1.5} | 403 | read-only",
        "POST | /api/tags/PumpStation1.AutoMode | {\"value\":\"on\"} | 400 | needs a Boolean",
        "POST | /api/tags/PumpStation1.AutoMode | {} | 400 | 'value' is required",
        "POST | /api/tags/PumpStation1.AutoMode | {\"value\" | 400 | not valid JSON",
        "POST | /api/faults | {\"type\":\"NOPE\"} | 400 | Unknown fault type",
        "POST | /api/faults | {\"kind\":\"DELAY\"} | 400 | Unknown field 'kind'",
        "POST | /api/faults | {\"type\":\"DELAY\",\"durationSeconds\":\"x\"} | 400 | 'durationSeconds'",
        "DELETE | /api/faults/nope | | 404 | no active fault",
        "PUT | /api/faults | | 405 | not supported",
        "POST | /api/recordings/stop | | 409 | no recording in progress",
        "POST | /api/recordings/replay/stop | | 409 | no replay in progress",
        "POST | /api/recordings/nope/replay | | 404 | no recording 'nope'",
        "POST | /api/recordings/nope/replay?speed=0 | | 400 | 'speed'",
        "POST | /api/recordings/nope/replay?speed=x | | 400 | speed",
        "GET | /api/nope | | 404 | api/nope",
      })
  void errorsHaveAClientStatusAndAnExplanation(
      String method, String path, String body, int status, String detail) {
    Response response = http(method, path, body);
    assertThat(response.status()).isEqualTo(status);
    assertThat(response.body().path("status").asInt()).isEqualTo(status);
    assertThat(response.body().path("detail").asString()).contains(detail);
  }

  @Test
  void streamSendsTheStatePeriodically() throws Exception {
    HttpResponse<java.util.stream.Stream<String>> response =
        HTTP.send(
            HttpRequest.newBuilder(uri("/api/stream")).build(),
            HttpResponse.BodyHandlers.ofLines());
    assertThat(response.headers().firstValue("Content-Type").orElse(""))
        .startsWith("text/event-stream");
    try (var lines = response.body()) {
      List<JsonNode> events =
          lines
              .filter(line -> line.startsWith("data:"))
              .limit(3)
              .map(line -> json(line.substring(5)))
              .toList();
      assertThat(events).allMatch(e -> e.path("tags").size() == 12);
      assertThat(Set.copyOf(events.stream().map(e -> e.path("timestamp").asString()).toList()))
          .hasSize(3);
    }
  }

  @Test
  void recordAndReplay() {
    addFault("{\"type\":\"BAD_QUALITY\",\"target\":\"PumpStation1.Inflow\"}");
    Response started = http("POST", "/api/recordings/start", null);
    assertThat(started.status()).isEqualTo(201);
    String id = started.body().path("id").asString();
    assertThat(state().path("recordingId").asString()).isEqualTo(id);
    await()
        .until(() -> recording(id).path("durationMs").asLong() >= 500);

    JsonNode stopped = http("POST", "/api/recordings/stop", null).body();
    assertThat(stopped.path("active").asBoolean(true)).isFalse();
    http("DELETE", "/api/faults", null);
    assertThat(tag(state(), "PumpStation1.Inflow").path("quality").asString()).isEqualTo("GOOD");

    Response replay = http("POST", "/api/recordings/" + id + "/replay", null);
    assertThat(replay.status()).isEqualTo(200);
    assertThat(replay.body().path("durationMs")).isEqualTo(stopped.path("durationMs"));
    JsonNode during = state();
    assertThat(during.path("mode").asString()).isEqualTo("REPLAY");
    assertThat(during.path("replay").path("id").asString()).isEqualTo(id);
    assertThat(tag(during, "PumpStation1.Inflow").path("quality").asString()).isEqualTo("BAD");
    assertThat(http("POST", "/api/tags/PumpStation1.AutoMode", "{\"value\":true}").status())
        .isEqualTo(409);

    await().until(() -> state().path("mode").asString().equals("LIVE"));
    assertThat(tag(state(), "PumpStation1.Inflow").path("quality").asString()).isEqualTo("GOOD");
  }

  private JsonNode recording(String id) {
    return StreamSupport.stream(
            http("GET", "/api/recordings", null).body().spliterator(), false)
        .filter(r -> r.path("id").asString().equals(id))
        .findFirst()
        .orElseThrow();
  }

  @Test
  void healthIsUpEvenWithTheLinksCutOnPurpose() {
    assertThat(http("GET", "/actuator/health", null).body().path("status").asString())
        .isEqualTo("UP");
    addFault("{\"type\":\"CONNECTION_DROP\"}");
    await()
        .untilAsserted(
            () -> {
              Response health = http("GET", "/actuator/health", null);
              assertThat(health.status()).isEqualTo(200);
              JsonNode links =
                  health.body().path("components").path("plant").path("details").path("links");
              assertThat(links.path("OPCUA").asBoolean(true)).isFalse();
              assertThat(links.path("MODBUS").asBoolean(true)).isFalse();
            });
  }

  @Test
  void staticResourcesAreServed() throws Exception {
    HttpResponse<String> response =
        HTTP.send(
            HttpRequest.newBuilder(uri("/probe.txt")).build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.body()).contains("static content");
  }
}
