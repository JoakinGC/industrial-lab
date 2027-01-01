package dev.industriallab.alarms.it;

import static org.assertj.core.api.Assertions.assertThat;

import dev.industriallab.alarms.FakeHttp;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class AlarmFlowIT extends Scenario {

  @Test
  void fromThePlantToThePeopleAndBack() {
    startAlarms();
    awaitConnected();
    assertThat(get("/api/alarms")).isEmpty();

    plant.set("Level", 95.5);
    awaitState("level-high", "ACTIVE_UNACKED");
    long id = alarm("level-high").path("id").asLong();
    await().until(() -> !webhook.requests().isEmpty() && !telegram.requests().isEmpty());
    JsonNode notice = webhook.requests(HOOK).getFirst().body();
    assertThat(notice.path("kind").asString()).isEqualTo("RAISED");
    assertThat(notice.path("alarm").path("id").asLong()).isEqualTo(id);
    assertThat(notice.path("alarm").path("value").asDouble()).isEqualTo(95.5);
    FakeHttp.Request message = telegram.requests().getFirst();
    assertThat(message.path()).isEqualTo("/bot" + TOKEN + "/sendMessage");
    assertThat(message.body().path("text").asString()).contains("Mensaje de level-high", "95.50 %");

    post("/api/alarms/" + id + "/acknowledge", "{\"by\":\"Ana\",\"comment\":\"voy\"}");
    assertThat(alarm("level-high").path("acknowledgedBy").asString()).isEqualTo("Ana");
    plant.setBad("Level");
    awaitState("level-bad", "ACTIVE_UNACKED");
    JsonNode live = alarm("level-high").path("live");
    assertThat(state("level-high")).as("a bad value does not end it").isEqualTo("ACTIVE_ACKED");
    assertThat(live.path("condition").asString()).isEqualTo("UNKNOWN");
    assertThat(live.path("quality").asString()).isEqualTo("BAD");
    plant.set("Level", 50.0);
    awaitState("level-high", "NONE");
    awaitState("level-bad", "NORMAL_UNACKED");
    JsonNode closed = get("/api/alarms/" + id);
    assertThat(closed.path("alarm").path("state").asString()).isEqualTo("CLOSED");
    assertThat(closed.path("events").valueStream().map(e -> e.path("type").asString()))
        .containsExactly("RAISED", "NOTIFIED", "ACKNOWLEDGED", "NORMALIZED");
    assertThat(received(webhook, "level-high")).hasSize(1);
  }

  @Test
  void aPumpOrderedToRunThatStops() {
    startAlarms();
    awaitConnected();
    plant.set("Running", false);
    awaitState("pump-stopped", "ACTIVE_UNACKED");
    plant.set("Command", false);
    awaitState("pump-stopped", "NORMAL_UNACKED");
  }

  @Test
  void aCutIsOneAlarmAndTheServerIsFollowedWhenItComesBackDifferent() throws Exception {
    startAlarms(FAST_LINK_ALARM);
    awaitConnected();
    plant.set("Level", 95.0);
    awaitState("level-high", "ACTIVE_UNACKED");
    int index = plant.namespaceIndex();
    plant.close();
    awaitState("link", "ACTIVE_UNACKED");
    assertThat(get("/api/alarms")).hasSize(2);
    assertThat(state("level-high")).isEqualTo("ACTIVE_UNACKED");
    assertThat(send(request("/actuator/health")).statusCode())
        .as("the plant is not our health")
        .isEqualTo(200);

    try (var restarted = new TestPlant(plantPort, 3)) {
      assertThat(restarted.namespaceIndex()).isEqualTo(index + 3);
      awaitState("link", "NORMAL_UNACKED");
      awaitState("level-high", "NORMAL_UNACKED");
      await().until(() -> !received(webhook, "link").isEmpty());
      assertThat(status().path("links").path("OPCUA").path("reconnections").asInt()).isPositive();
      assertThat(state("level-bad")).isEqualTo("NONE");
    }
  }

  @Test
  void aServerThatGoesSilentWithoutClosingIsALostCommunication() throws Exception {
    startAlarms(FAST_LINK_ALARM);
    awaitConnected();
    plantProxy.silence();
    awaitState("link", "ACTIVE_UNACKED");
    plantProxy.cut();
    plantProxy.open();
    awaitState("link", "NORMAL_UNACKED");
  }

  @Test
  void itStartsWithoutThePlantAndSaysSo() throws Exception {
    plantProxy.cut();
    startAlarms(FAST_LINK_ALARM);
    awaitState("link", "ACTIVE_UNACKED");
    JsonNode link = status().path("links").path("OPCUA");
    assertThat(link.path("status").asString()).isEqualTo("DOWN");
    assertThat(link.path("lastError").path("message").asString()).contains("refused");
    plantProxy.open();
    awaitState("link", "NORMAL_UNACKED");
  }

  @Test
  void aBrokenChannelDelaysNobodyAndCatchesUpLater() {
    webhook.behave(FakeHttp.silence());
    startAlarms("alarms.notices.timeout=1s");
    awaitConnected();
    long start = System.nanoTime();
    plant.set("Level", 95.0);
    await().until(() -> !webhook.requests().isEmpty());
    plant.set("Running", false);
    await().until(() -> telegram.requests().size() == 2);
    assertThat(System.nanoTime() - start)
        .as("less than one time limit of the webhook")
        .isLessThan(1_000_000_000L);
    await()
        .until(() -> channel("WEBHOOK").path("lastError").path("message").asString("").contains("No answer"));
    assertThat(channel("WEBHOOK").path("waiting").asInt()).isEqualTo(2);
    assertThat(channel("TELEGRAM").path("waiting").asInt()).isZero();
    assertThat(send(request("/actuator/health")).statusCode()).isEqualTo(200);

    webhook.behave(FakeHttp.status(500));
    await().until(() -> channel("WEBHOOK").path("lastError").path("message").asString().contains("500"));
    webhook.behave(FakeHttp.status(204));
    await().until(() -> channel("WEBHOOK").path("waiting").asInt() == 0);
    JsonNode notices = get("/api/notices?channel=WEBHOOK&status=DELIVERED").path("items");
    assertThat(notices).hasSize(2).allMatch(notice -> notice.path("attempts").asInt() > 1);
    // Every attempt says the same, so that the other side can tell it is repeated.
    assertThat(received(webhook, "level-high").stream().distinct()).hasSize(1);
    assertThat(webhook.requests().stream().map(FakeHttp.Request::key).distinct()).hasSize(2);
  }

  private JsonNode channel(String name) {
    return status().path("channels").valueStream()
        .filter(channel -> channel.path("name").asString().equals(name))
        .findFirst()
        .orElseThrow();
  }

  @Test
  void aFloodIsSummarizedAndACriticalAlarmStandsOut() {
    var more = new ArrayList<>(List.of("alarms.notices.group.window=2s"));
    IntStream.range(4, 60)
        .forEach(i -> more.addAll(rule(i, "flood-" + i, "HIGH", "MEDIUM", "tag=Level", "threshold=80")));
    more.addAll(rule(60, "critical", "HIGH", "CRITICAL", "tag=Level", "threshold=98"));
    startAlarms(more.toArray(String[]::new));
    awaitConnected();
    plant.set("Level", 85.0);
    await().until(() -> get("/api/alarms").size() == 56);
    plant.set("Level", 99.0);
    await().until(() -> !received(webhook, "critical").isEmpty());
    assertThat(kinds()).as("it did not wait for the summary").doesNotContain("SUMMARY");
    await().until(() -> kinds().contains("SUMMARY"));

    List<JsonNode> summaries =
        webhook.requests().stream()
            .map(FakeHttp.Request::body)
            .filter(body -> body.path("kind").asString().equals("SUMMARY"))
            .toList();
    // 5 alone, the critical one, and the rest of the 56 and of the first rules in a summary.
    assertThat(webhook.requests()).hasSize(5 + 1 + 1);
    assertThat(summaries.getFirst().path("summary").path("total").asInt()).isEqualTo(56 + 1 - 5);
    assertThat(get("/api/notices?channel=WEBHOOK&status=GROUPED").path("total").asInt())
        .isEqualTo(52);
    assertThat(get("/api/history?size=1").path("total").asInt())
        .as("all of them are recorded")
        .isEqualTo(58);
  }

  private List<String> kinds() {
    return webhook.requests().stream().map(r -> r.body().path("kind").asString()).toList();
  }
}
