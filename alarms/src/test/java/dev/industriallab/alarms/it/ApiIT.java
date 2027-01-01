package dev.industriallab.alarms.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.Socket;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ApiIT extends Scenario {

  private long raise() {
    plant.set("Level", 95.0);
    awaitState("level-high", "ACTIVE_UNACKED");
    return alarm("level-high").path("id").asLong();
  }

  private void assertProblem(HttpResponse<String> response, int status, String detail) {
    assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
    assertThat(response.headers().firstValue("Content-Type").orElse(""))
        .startsWith("application/problem+json");
    assertThat(JSON.readTree(response.body()).path("detail").asString()).contains(detail);
  }

  @Test
  void errorsSayWhatToFix() {
    startAlarms();
    awaitConnected();
    long id = raise();
    String acknowledge = "/api/alarms/" + id + "/acknowledge";
    assertProblem(post("/api/alarms/999/acknowledge", "{\"by\":\"Ana\"}"), 404, "no alarm 999");
    assertProblem(post(acknowledge, "{}"), 400, "by is required");
    assertProblem(post(acknowledge, "{\"by\":\"Ana\",\"coment\":\"x\"}"), 400, "Unknown field 'coment'");
    assertProblem(post(acknowledge, "{"), 400, "not valid JSON");
    assertProblem(post("/api/silences", "{\"ruleId\":\"level-high\",\"reason\":\"x\",\"by\":\"Ana\"}"),
        400, "durationMinutes is required");
    assertProblem(
        post("/api/silences", "{\"ruleId\":\"x\",\"durationMinutes\":5,\"reason\":\"x\",\"by\":\"Ana\"}"),
        404, "no rule 'x'");
    assertProblem(send(request("/api/alarms/999")), 404, "no alarm 999");
    assertProblem(send(request("/api/history?size=1000")), 400, "size between 1 and 200");
    assertProblem(send(request("/api/history?state=OPEN")), 400, "state");
    assertProblem(send(request("/api/history?from=yesterday")), 400, "from");
    assertProblem(send(request("/api/nothing")), 404, "");

    assertThat(post(acknowledge, "{\"by\":\"Ana\"}").statusCode()).isEqualTo(200);
    HttpResponse<String> again = post(acknowledge, "{\"by\":\"Luis\"}");
    assertThat(again.statusCode()).isEqualTo(200);
    assertThat(JSON.readTree(again.body()).path("acknowledgedBy").asString()).isEqualTo("Ana");
    plant.set("Level", 50.0);
    awaitState("level-high", "NONE");
    assertProblem(post(acknowledge, "{\"by\":\"Ana\"}"), 409, "already closed");
  }

  @Test
  void anActionThatCannotBeWrittenIsNotDone() throws Exception {
    startAlarms();
    awaitConnected();
    String path = "/api/alarms/" + raise() + "/acknowledge";
    // Recording the delivery of the notice is a write that goes well: after the broken one, it
    // would clear the error that is looked for.
    await().until(() -> get("/api/notices?status=PENDING&status=HELD").path("total").asInt() == 0);
    try (var connection =
            DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("alarms.db"));
        var statement = connection.createStatement()) {
      statement.execute("PRAGMA busy_timeout = 5000");
      statement.execute(
          "CREATE TRIGGER broken BEFORE UPDATE ON alarms BEGIN SELECT RAISE(ABORT, 'full'); END");
      assertProblem(post(path, "{\"by\":\"Ana\"}"), 503, "nothing has changed");
      assertThat(state("level-high")).isEqualTo("ACTIVE_UNACKED");
      assertThat(status().path("databaseError").path("message").asString()).contains("full");
      assertThat(send(request("/actuator/health")).statusCode()).isEqualTo(503);
      statement.execute("DROP TRIGGER broken");
    }
    assertThat(post(path, "{\"by\":\"Ana\"}").statusCode()).isEqualTo(200);
    assertThat(send(request("/actuator/health")).statusCode()).isEqualTo(200);
  }

  @Test
  void anotherWebSiteCannotActNorRead() throws Exception {
    startAlarms();
    awaitConnected();
    long id = raise();
    String path = "/api/alarms/" + id + "/acknowledge";
    String body = "{\"by\":\"intruder\"}";
    // What a form or a simple request can send without asking for permission.
    for (String type :
        List.of("application/x-www-form-urlencoded", "text/plain", "multipart/form-data; boundary=x")) {
      for (String action : List.of(path, "/api/silences", "/api/silences/1/end")) {
        assertProblem(
            send(request(action).header("Content-Type", type).POST(BodyPublishers.ofString(body))),
            415, "");
      }
    }
    for (String origin :
        List.of("http://evil.example", "http://127.0.0.1:1", "null", "http://127.0.0.1:" + httpPort + ".evil.example")) {
      assertProblem(
          send(
              request(path)
                  .header("Content-Type", "application/json")
                  .header("Origin", origin)
                  .POST(BodyPublishers.ofString(body))),
          403, "other web sites");
    }
    assertThat(state("level-high")).isEqualTo("ACTIVE_UNACKED");
    // The name of another site made to resolve to this machine.
    assertThat(rawGet("/api/status", "evil.example:" + httpPort)).startsWith("HTTP/1.1 403");
    assertThat(rawGet("/api/stream", "evil.example")).startsWith("HTTP/1.1 403");
    assertThat(rawGet("/api/status", "localhost:" + httpPort)).startsWith("HTTP/1.1 200");
    assertThat(rawGet("/api/status", "[::1]:" + httpPort)).startsWith("HTTP/1.1 200");

    HttpResponse<String> own =
        send(
            request(path)
                .header("Content-Type", "application/json")
                .header("Origin", "http://127.0.0.1:" + httpPort)
                .POST(BodyPublishers.ofString("{\"by\":\"Ana\"}")));
    assertThat(own.statusCode()).isEqualTo(200);
    assertThat(own.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
  }

  /** The client of Java does not let the host be changed. */
  private String rawGet(String path, String host) throws Exception {
    try (var socket = new Socket("127.0.0.1", httpPort)) {
      socket
          .getOutputStream()
          .write(
              ("GET " + path + " HTTP/1.1\r\nHost: " + host + "\r\nConnection: close\r\n\r\n")
                  .getBytes(StandardCharsets.US_ASCII));
      return new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
          .readLine();
    }
  }

  @Test
  void theHistoryIsFilteredAndPaged() {
    startAlarms();
    awaitConnected();
    for (int i = 0; i < 3; i++) {
      long id = raise();
      post("/api/alarms/" + id + "/acknowledge", "{\"by\":\"Ana\"}");
      plant.set("Level", 50.0);
      awaitState("level-high", "NONE");
    }
    plant.set("Running", false);
    awaitState("pump-stopped", "ACTIVE_UNACKED");

    JsonNode all = get("/api/history");
    assertThat(all.path("total").asInt()).isEqualTo(4);
    assertThat(all.path("items").path(0).path("ruleId").asString()).as("the last one first").isEqualTo("pump-stopped");
    JsonNode page = get("/api/history?ruleId=level-high&state=CLOSED&state=ACTIVE_ACKED&priority=HIGH&tag=Level&page=1&size=2");
    assertThat(page.path("total").asInt()).isEqualTo(3);
    assertThat(page.path("items")).hasSize(1);
    assertThat(page.path("page").asInt()).isEqualTo(1);
    String last = all.path("items").path(0).path("raisedAt").asString();
    assertThat(get("/api/history?from=" + last).path("total").asInt()).isEqualTo(1);
    assertThat(get("/api/history?to=" + last).path("total").asInt()).isEqualTo(3);
    assertThat(get("/api/history?priority=LOW").path("items")).isEmpty();
  }

  @Test
  void aSilenceStopsNoticesButNotTheRecord() {
    startAlarms();
    awaitConnected();
    HttpResponse<String> created =
        post(
            "/api/silences",
            "{\"ruleId\":\"level-high\",\"durationMinutes\":5,\"reason\":\"prueba\",\"by\":\"Ana\"}");
    assertThat(created.statusCode()).isEqualTo(201);
    JsonNode silence = JSON.readTree(created.body());
    raise();
    assertThat(alarm("level-high").path("live").path("silencedUntil"))
        .isEqualTo(silence.path("expiresAt"));
    assertThat(status().path("silences")).hasSize(1);
    plant.set("Running", false);
    await().until(() -> !received(webhook, "pump-stopped").isEmpty());
    assertThat(received(webhook, "level-high")).isEmpty();

    String end = "/api/silences/" + silence.path("id").asLong() + "/end";
    assertThat(post(end, "{\"by\":\"Luis\"}").statusCode()).isEqualTo(200);
    await().until(() -> !received(webhook, "level-high").isEmpty());
    assertProblem(post(end, "{\"by\":\"Luis\"}"), 409, "already ended");
    assertThat(get("/api/silences").path("items").path(0).path("endedBy").asString())
        .isEqualTo("Luis");
  }

  @Test
  void rulesSayHowTheyAre() {
    startAlarms();
    awaitConnected();
    long id = raise();
    JsonNode rule = get("/api/rules").path(0);
    assertThat(rule.path("id").asString()).isEqualTo("level-high");
    assertThat(rule.path("condition").asString()).isEqualTo("MET");
    assertThat(rule.path("alarmId").asLong()).isEqualTo(id);
    assertThat(rule.path("hysteresis").asDouble()).isEqualTo(3);
    assertThat(rule.path("escalateAfterMs").asLong()).isEqualTo(600_000);
    assertThat(get("/api/rules").path(3).path("onlyWhile").path("tag").asString()).isEqualTo("Command");
  }

  @Test
  void theStreamSendsTheWholeStateWithoutEventNames() throws Exception {
    startAlarms();
    awaitConnected();
    HttpResponse<InputStream> response =
        HTTP.send(request("/api/stream").build(), HttpResponse.BodyHandlers.ofInputStream());
    assertThat(response.headers().firstValue("Content-Type").orElse(""))
        .startsWith("text/event-stream");
    try (var lines =
        new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
      JsonNode state = JSON.missingNode();
      plant.set("Level", 95.0);
      while (state.path("counts").path("ACTIVE_UNACKED").asInt(0) == 0) {
        String line = lines.readLine();
        assertThat(line).satisfiesAnyOf(
            l -> assertThat(l).startsWith("data:"), l -> assertThat(l).isEmpty());
        if (!line.isEmpty()) {
          state = JSON.readTree(line.substring("data:".length()));
        }
      }
      assertThat(state.propertyNames()).isEqualTo(status().propertyNames());
      assertThat(state.path("alarms").path(0).path("ruleId").asString()).isEqualTo("level-high");
    }
  }

  @Test
  void thePanelIsServedAtTheRoot() {
    startAlarms();
    HttpResponse<String> file = send(request("/probe.txt"));
    assertThat(file.statusCode()).isEqualTo(200);
    assertThat(send(request("/actuator/env")).statusCode()).isEqualTo(404);
  }
}
