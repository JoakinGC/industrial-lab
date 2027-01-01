package dev.industriallab.alarms.it;

import static org.assertj.core.api.Assertions.assertThat;

import dev.industriallab.alarms.FakeHttp;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** With the application in a process of its own that is killed without warning. */
class RestartIT extends Scenario {

  @Test
  void nothingIsLostNorRepeatedWhenTheProcessIsKilled() throws Exception {
    AlarmsProcess first = startProcess();
    awaitConnected();
    plant.set("Level", 95.0);
    awaitState("level-high", "ACTIVE_UNACKED");
    plant.set("Running", false);
    awaitState("pump-stopped", "ACTIVE_UNACKED");
    long acknowledged = alarm("pump-stopped").path("id").asLong();
    post("/api/alarms/" + acknowledged + "/acknowledge", "{\"by\":\"Ana\"}");
    await().until(() -> get("/api/notices?status=DELIVERED").path("total").asInt() == 6);
    JsonNode before = withoutLive(get("/api/alarms"));
    first.kill();

    startProcess();
    awaitConnected();
    // One more alarm shows that the rules are being judged and notices are going out.
    plant.setBad("Level");
    awaitState("level-bad", "ACTIVE_UNACKED");
    await().until(() -> !received(webhook, "level-bad").isEmpty());
    await().until(() -> telegram.requests().size() >= 3);
    assertThat(state("level-high")).isEqualTo("ACTIVE_UNACKED");
    assertThat(state("pump-stopped")).isEqualTo("ACTIVE_ACKED");
    for (JsonNode alarm : before) {
      assertThat(withoutLive(get("/api/alarms"))).contains(alarm);
    }
    assertThat(get("/api/history").path("total").asInt()).isEqualTo(3);
    assertThat(webhook.requests()).hasSize(3);
    assertThat(telegram.requests()).hasSize(3);
  }

  private static JsonNode withoutLive(JsonNode alarms) {
    alarms.forEach(alarm -> ((ObjectNode) alarm).remove("live"));
    return alarms;
  }

  @Test
  void aNoticeNotDeliveredBeforeTheDeathIsDeliveredAfter() throws Exception {
    webhook.behave(FakeHttp.status(503));
    AlarmsProcess first = startProcess();
    awaitConnected();
    plant.set("Level", 95.0);
    await().until(() -> !webhook.requests().isEmpty());
    first.kill();
    int attempts = webhook.requests().size();
    webhook.behave(FakeHttp.status(200));
    startProcess();
    await().until(() -> webhook.requests().size() > attempts);
    await().until(() -> get("/api/notices?channel=WEBHOOK&status=DELIVERED").path("total").asInt() == 1);
    assertThat(webhook.requests().stream().map(FakeHttp.Request::key).distinct()).hasSize(1);
  }

  @Test
  void secretsAreNowhere() throws Exception {
    telegram.behave(
        exchange -> {
          byte[] body =
              ("{\"ok\":false,\"description\":\"no such thing as " + exchange.getRequestURI() + "\"}")
                  .getBytes(StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(404, body.length);
          exchange.getResponseBody().write(body);
          exchange.close();
        });
    webhook.behave(FakeHttp.status(500));
    AlarmsProcess process = startProcess("logging.level.root=DEBUG");
    awaitConnected();
    plant.set("Level", 95.0);
    await().until(() -> !telegram.requests().isEmpty() && !webhook.requests().isEmpty());
    telegram.close();
    webhook.close();
    await()
        .until(
            () ->
                status().path("channels").valueStream()
                        .filter(c -> c.path("lastError").path("message").asString("").equals("Cannot connect"))
                        .count()
                    == 2);
    for (String path :
        new String[] {
          "/api/status", "/api/alarms", "/api/alarms/1", "/api/history", "/api/rules",
          "/api/silences", "/api/notices", "/actuator/health", "/actuator"
        }) {
      assertHidden(path, send(request(path)).body());
    }
    assertThat(get("/api/notices?channel=TELEGRAM").path("items").path(0).path("lastError").asString())
        .isEqualTo("Cannot connect");
    process.kill();
    assertThat(process.output()).as("it does log in detail").contains("DEBUG");
    assertHidden("the log", process.output());
    try (Stream<Path> files = Files.list(directory)) {
      for (Path file : files.filter(f -> f.getFileName().toString().startsWith("alarms.db")).toList()) {
        assertHidden(file.toString(), new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1));
      }
    }
  }

  private static void assertHidden(String where, String text) {
    for (String secret : new String[] {TOKEN, "FAKE-token", CHAT, HOOK}) {
      assertThat(text.contains(secret)).as(secret + " is shown in " + where).isFalse();
    }
  }
}
