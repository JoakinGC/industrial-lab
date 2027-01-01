package dev.industriallab.simulator.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Socket;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What a page of another web site, open in the same machine, could try. */
class OtherWebSitesIT extends SimulatorIT {

  private static final String AUTO_MODE = "/api/tags/PumpStation1.AutoMode";
  private static final List<String> ACTIONS =
      List.of(
          "/api/faults",
          AUTO_MODE,
          "/api/recordings/start",
          "/api/recordings/stop",
          "/api/recordings/x/replay",
          "/api/recordings/replay/stop");

  @ParameterizedTest
  @ValueSource(
      strings = {
        "application/x-www-form-urlencoded",
        "text/plain",
        "multipart/form-data; boundary=x",
        "nonsense"
      })
  void aFormOrASimpleRequestCannotAct(String type) throws Exception {
    for (String action : ACTIONS) {
      HttpResponse<String> response =
          send(
              request(action)
                  .header("Content-Type", type)
                  .POST(BodyPublishers.ofString("{\"value\":false}")));
      assertThat(response.statusCode()).as(action).isEqualTo(415);
    }
    assertNothingHappened();
  }

  /** As {@code fetch(url, {method: 'POST', mode: 'no-cors'})} would send it. */
  @Test
  void aPostWithoutBodyNorTypeCannotAct() throws Exception {
    for (String action : ACTIONS) {
      HttpResponse<String> response = send(request(action).POST(BodyPublishers.noBody()));
      assertThat(response.statusCode()).as(action).isEqualTo(415);
      assertThat(json(response.body()).path("detail").asString()).contains("application/json");
    }
    assertNothingHappened();
  }

  @Test
  void anotherOriginCannotAct() throws Exception {
    for (String origin :
        List.of(
            "http://evil.example",
            "http://127.0.0.1:1",
            "null",
            "http://127.0.0.1:" + httpPort + ".evil.example")) {
      for (String action : ACTIONS) {
        HttpResponse<String> response =
            send(
                request(action)
                    .header("Content-Type", "application/json")
                    .header("Origin", origin)
                    .POST(BodyPublishers.ofString("{\"value\":false}")));
        assertThat(response.statusCode()).as("%s from %s", action, origin).isEqualTo(403);
      }
      assertThat(send(request("/api/faults").header("Origin", origin).DELETE()).statusCode())
          .isEqualTo(403);
    }
    assertNothingHappened();
  }

  /** The name of another site made to resolve to this machine ("DNS rebinding"). */
  @Test
  void anotherHostNameCannotEvenRead() throws Exception {
    for (String path :
        List.of("/api/state", "/api/stream", "/api/faults", "/actuator/health", "/probe.txt")) {
      assertThat(raw("GET", path, "evil.example:" + httpPort)).as(path).startsWith("HTTP/1.1 403");
    }
    assertThat(raw("POST", "/api/recordings/start", "evil.example")).startsWith("HTTP/1.1 403");
    assertThat(raw("GET", "/api/state", "localhost.evil.example")).startsWith("HTTP/1.1 403");
    assertThat(raw("GET", "/api/state", "LOCALHOST:" + httpPort)).startsWith("HTTP/1.1 200");
    assertThat(raw("GET", "/api/state", "[::1]:" + httpPort)).startsWith("HTTP/1.1 200");
    assertNothingHappened();
  }

  @Test
  void thePanelItselfCanAct() throws Exception {
    HttpResponse<String> own =
        send(
            request("/api/recordings/start")
                .header("Content-Type", "application/json")
                .header("Origin", "http://127.0.0.1:" + httpPort)
                .POST(BodyPublishers.noBody()));
    assertThat(own.statusCode()).isEqualTo(201);
    assertThat(own.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
  }

  private void assertNothingHappened() {
    var state = http("GET", "/api/state", null).body();
    assertThat(state.path("recordingId").isNull()).isTrue();
    assertThat(state.path("faults").isEmpty()).isTrue();
    assertThat(
            state
                .path("tags")
                .valueStream()
                .filter(t -> t.path("tag").asString().equals("PumpStation1.AutoMode"))
                .findFirst()
                .orElseThrow()
                .path("value")
                .asBoolean(false))
        .isTrue();
  }

  private HttpRequest.Builder request(String path) {
    return HttpRequest.newBuilder(uri(path));
  }

  private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
    return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  /** The client of Java does not let the host be changed. */
  private String raw(String method, String path, String host) throws IOException {
    try (var socket = new Socket("127.0.0.1", httpPort)) {
      socket
          .getOutputStream()
          .write(
              (method + " " + path + " HTTP/1.1\r\nHost: " + host
                      + "\r\nContent-Type: application/json\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                  .getBytes(StandardCharsets.US_ASCII));
      return new BufferedReader(
              new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
          .readLine();
    }
  }
}
