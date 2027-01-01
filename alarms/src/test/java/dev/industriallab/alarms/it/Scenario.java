package dev.industriallab.alarms.it;

import static org.assertj.core.api.Assertions.assertThat;

import dev.industriallab.alarms.AlarmsApplication;
import dev.industriallab.alarms.FakeHttp;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;
import org.awaitility.Awaitility;
import org.awaitility.core.ConditionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.Banner;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Base of the integration tests: the whole application between a real OPC UA server, behind a proxy,
 * and a local HTTP server that plays the webhook and Telegram.
 */
abstract class Scenario {

  static final String TOKEN = "123456:FAKE-token_for-tests";
  static final String CHAT = "-100987654321";
  static final String HOOK = "/hook-secret-0a1b2c";
  static final JsonMapper JSON = JsonMapper.builder().build();
  static final HttpClient HTTP = HttpClient.newHttpClient();

  @TempDir Path directory;

  final int plantPort = Ports.free();
  final int httpPort = Ports.free();
  TestPlant plant;
  TcpProxy plantProxy;
  FakeHttp webhook;
  FakeHttp telegram;

  private final Deque<AutoCloseable> resources = new ArrayDeque<>();

  @BeforeEach
  void surroundings() throws Exception {
    plant = closeAfterwards(new TestPlant(plantPort, 0));
    plantProxy = closeAfterwards(new TcpProxy(plantPort));
    webhook = closeAfterwards(new FakeHttp(Ports.free()));
    telegram = closeAfterwards(new FakeHttp(Ports.free()));
  }

  @AfterEach
  void close() throws Exception {
    while (!resources.isEmpty()) {
      resources.pop().close();
    }
  }

  /** Closed after the test, the last one first. */
  <T extends AutoCloseable> T closeAfterwards(T resource) {
    resources.push(resource);
    return resource;
  }

  /** To be told of a cut at once, and not only if the application cannot connect in a minute. */
  static final String FAST_LINK_ALARM = "alarms.rules[2].activation-delay=200ms";

  /** Settings: fast intervals, no delays, and a rule of each type. */
  List<String> arguments(String... more) {
    var arguments =
        new ArrayList<>(
            List.of(
                "server.port=" + httpPort,
                "alarms.database=" + directory.resolve("alarms.db"),
                "alarms.stream-interval=100ms",
                "alarms.reconnect.min-delay=50ms",
                "alarms.reconnect.max-delay=200ms",
                "alarms.opcua.endpoint=opc.tcp://127.0.0.1:" + plantProxy.port(),
                "alarms.opcua.namespace-uri=" + TestPlant.NAMESPACE,
                "alarms.opcua.sampling-interval=20ms",
                "alarms.opcua.publishing-interval=50ms",
                "alarms.opcua.keep-alive=300ms",
                "alarms.notices.retry.min-delay=100ms",
                "alarms.notices.retry.max-delay=200ms",
                "alarms.notices.attempts=100",
                "alarms.notices.timeout=2s",
                "alarms.notices.telegram.api-url=" + telegram.url(),
                "alarms.notices.telegram.min-priority=LOW",
                "alarms.tags[0].node-id=s=Level",
                "alarms.tags[0].unit=%",
                "alarms.tags[1].node-id=s=Running",
                "alarms.tags[2].node-id=s=Command"));
    arguments.addAll(rule(0, "level-high", "HIGH", "HIGH", "tag=Level", "threshold=90", "hysteresis=3"));
    arguments.addAll(rule(1, "level-bad", "BAD_QUALITY", "MEDIUM", "tag=Level"));
    arguments.addAll(rule(2, "link", "NO_COMMUNICATION", "CRITICAL", "activation-delay=1m"));
    arguments.addAll(
        rule(
            3, "pump-stopped", "BOOLEAN", "HIGH", "tag=Running", "active-when=false",
            "only-while.tag=Command", "only-while.value=true"));
    arguments.addAll(List.of(more));
    // The last value wins; Spring would join both.
    var last = new LinkedHashMap<String, String>();
    arguments.forEach(a -> last.put(a.substring(0, a.indexOf('=')), "--" + a));
    return List.copyOf(last.values());
  }

  static List<String> rule(int index, String id, String type, String priority, String... more) {
    String prefix = "alarms.rules[" + index + "].";
    var rule = new ArrayList<String>();
    rule.add(prefix + "id=" + id);
    rule.add(prefix + "type=" + type);
    rule.add(prefix + "priority=" + priority);
    rule.add(prefix + "message=Mensaje de " + id);
    for (String property : more) {
      rule.add(prefix + property);
    }
    return rule;
  }

  /** What a user gives through the environment. */
  Map<String, String> secrets() {
    return Map.of(
        "ALARMS_WEBHOOK_URL", webhook.url() + HOOK,
        "ALARMS_TELEGRAM_TOKEN", TOKEN,
        "ALARMS_TELEGRAM_CHAT_ID", CHAT);
  }

  /** Runs the application inside the test, until the test ends or the result is closed. */
  ConfigurableApplicationContext startAlarms(String... more) {
    var arguments = new ArrayList<>(arguments(more));
    secrets().forEach((name, value) -> arguments.add("--" + name + "=" + value));
    return closeAfterwards(
        new SpringApplicationBuilder(AlarmsApplication.class)
            .registerShutdownHook(false)
            .bannerMode(Banner.Mode.OFF)
            .run(arguments.toArray(String[]::new)));
  }

  /** Runs it in another process, to be able to kill it. */
  AlarmsProcess startProcess(String... more) throws IOException {
    return closeAfterwards(
        new AlarmsProcess(directory.resolve("output.log"), secrets(), arguments(more)));
  }

  static ConditionFactory await() {
    return Awaitility.await()
        .pollDelay(Duration.ZERO)
        .pollInterval(Duration.ofMillis(20))
        .ignoreExceptionsInstanceOf(UncheckedIOException.class)
        .atMost(Duration.ofSeconds(30));
  }

  void awaitConnected() {
    await()
        .until(
            () -> {
              JsonNode status = status();
              return status.path("links").path("OPCUA").path("status").asString().equals("UP")
                  && !status.path("tags").path(0).path("quality").isNull();
            });
  }

  HttpResponse<String> send(HttpRequest.Builder request) {
    try {
      return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (InterruptedException e) {
      throw new IllegalStateException(e);
    }
  }

  HttpRequest.Builder request(String path) {
    return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + httpPort + path));
  }

  JsonNode get(String path) {
    HttpResponse<String> response = send(request(path));
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    return JSON.readTree(response.body());
  }

  HttpResponse<String> post(String path, String json) {
    return send(
        request(path)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json)));
  }

  JsonNode status() {
    return get("/api/status");
  }

  /** The open alarm of a rule, or a missing node. */
  JsonNode alarm(String rule) {
    return StreamSupport.stream(get("/api/alarms").spliterator(), false)
        .filter(alarm -> alarm.path("ruleId").asString().equals(rule))
        .findFirst()
        .orElse(JSON.missingNode());
  }

  /** State of the open alarm of a rule, or NONE. */
  String state(String rule) {
    return alarm(rule).path("state").asString("NONE");
  }

  void awaitState(String rule, String state) {
    await().until(() -> state(rule).equals(state));
  }

  /** Whatever the kind, the notices of an alarm that the webhook has received. */
  List<JsonNode> received(FakeHttp server, String rule) {
    return server.requests().stream()
        .map(FakeHttp.Request::body)
        .filter(body -> body.path("alarm").path("ruleId").asString("").equals(rule))
        .toList();
  }
}
