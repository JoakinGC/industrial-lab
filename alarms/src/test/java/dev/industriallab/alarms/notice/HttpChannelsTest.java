package dev.industriallab.alarms.notice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import dev.industriallab.alarms.FakeHttp;
import dev.industriallab.alarms.alarm.Alarm;
import dev.industriallab.alarms.it.Ports;
import dev.industriallab.alarms.notice.Channel.DeliveryException;
import dev.industriallab.alarms.rule.Rules;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HttpChannelsTest {

  private static final Instant NOW = Instant.parse("2026-01-02T03:04:05Z");
  private static final String TOKEN = "123456:FAKE-token_for-tests";
  private static final String CHAT = "-100987654321";
  private static final String PATH = "/hooks/secret-path-0a1b2c";
  private static final Duration TIMEOUT = Duration.ofSeconds(5);

  private FakeHttp server;
  private Channel webhook;
  private Channel telegram;
  private final Notice notice =
      Notice.of(
          Notice.Kind.RAISED,
          Alarm.raise(Rules.high("level", "Level", 90, 0), 95.5, NOW).withId(7),
          NOW);

  @BeforeEach
  void open() throws Exception {
    server = new FakeHttp(Ports.free());
    webhook = webhook(server.url(), TIMEOUT);
    telegram = telegram(server.url(), TIMEOUT);
  }

  @AfterEach
  void close() {
    server.close();
  }

  private static Channel webhook(String url, Duration timeout) {
    return new WebhookChannel(URI.create(url + PATH), "bearer-secret", timeout);
  }

  private static Channel telegram(String url, Duration timeout) {
    return new TelegramChannel(URI.create(url), TOKEN, CHAT, timeout);
  }

  private DeliveryException failure(Channel channel) {
    DeliveryException e =
        catchThrowableOfType(DeliveryException.class, () -> channel.send(1, notice));
    var trace = new StringWriter();
    e.printStackTrace(new PrintWriter(trace));
    assertThat(trace.toString() + channel.target())
        .doesNotContain(TOKEN, "FAKE-token", CHAT, "secret-path", "bearer-secret");
    return e;
  }

  @Test
  void theWebhookGetsTheWholeAlarm() throws Exception {
    webhook.send(42, notice);
    FakeHttp.Request request = server.requests().getFirst();
    assertThat(request.method()).isEqualTo("POST");
    assertThat(request.path()).isEqualTo(PATH);
    assertThat(request.key()).isEqualTo("industrial-lab-notice-42");
    assertThat(request.authorization()).isEqualTo("Bearer bearer-secret");
    assertThat(request.body().path("id").asInt()).isEqualTo(42);
    assertThat(request.body().path("kind").asString()).isEqualTo("RAISED");
    assertThat(request.body().path("summary").isNull()).isTrue();
    assertThat(request.body().path("alarm").path("id").asInt()).isEqualTo(7);
    assertThat(request.body().path("alarm").path("value").asDouble()).isEqualTo(95.5);
    assertThat(request.body().path("alarm").path("raisedAt").asString())
        .isEqualTo("2026-01-02T03:04:05Z");
  }

  @Test
  void telegramGetsAMessageForPeople() throws Exception {
    server.behave(FakeHttp.json(200, "{\"ok\":true,\"result\":{}}"));
    telegram.send(1, notice);
    FakeHttp.Request request = server.requests().getFirst();
    assertThat(request.path()).isEqualTo("/bot" + TOKEN + "/sendMessage");
    assertThat(request.body().path("chat_id").asString()).isEqualTo(CHAT);
    assertThat(request.body().path("text").asString())
        .isEqualTo(
            """
            ALARMA ALTA: Mensaje de level
            Etiqueta: Level = 95.50 %
            Desde: 02/01/2026 03:04:05 UTC
            Alarma n.º 7""");
  }

  @Test
  void aRedirectIsAFailureAndIsNotFollowed() {
    server.behave(
        exchange -> {
          exchange.getResponseHeaders().add("Location", server.url() + "/elsewhere");
          exchange.sendResponseHeaders(302, -1);
          exchange.close();
        });
    assertThat(failure(webhook)).hasMessageContaining("302").hasMessageContaining("redirects");
    assertThat(failure(telegram)).hasMessageContaining("302");
    assertThat(server.requests()).hasSize(2).noneMatch(r -> r.path().equals("/elsewhere"));
  }

  @Test
  void anErrorOfTheServerIsAFailure() {
    server.behave(FakeHttp.status(500));
    assertThat(failure(webhook)).hasMessage("The server answered 500");
  }

  @Test
  void aServerThatDoesNotAnswerIsGivenUp() {
    server.behave(FakeHttp.silence());
    assertThat(failure(webhook(server.url(), Duration.ofMillis(200))))
        .hasMessage("No answer within 200 ms");
  }

  @Test
  void anAnswerThatNeverEndsIsGivenUpToo() {
    server.behave(
        exchange -> {
          exchange.sendResponseHeaders(400, 0);
          while (true) {
            exchange.getResponseBody().write('x');
            exchange.getResponseBody().flush();
            Thread.sleep(20);
          }
        });
    assertThat(failure(telegram(server.url(), Duration.ofMillis(300))))
        .hasMessage("No answer within 300 ms");
  }

  @Test
  void theBodyOfAGoodAnswerIsNotWaitedFor() throws Exception {
    server.behave(
        exchange -> {
          exchange.sendResponseHeaders(200, 0);
          exchange.getResponseBody().flush();
          Thread.sleep(Long.MAX_VALUE);
        });
    webhook.send(1, notice);
  }

  @Test
  void aHugeAnswerIsNotRead() {
    server.behave(FakeHttp.json(500, "x".repeat(5_000_000)));
    assertThat(failure(telegram)).hasMessage("Telegram answered 500");
  }

  @Test
  void nobodyThere() {
    server.close();
    assertThat(failure(webhook)).hasMessage("Cannot connect");
    assertThat(failure(telegram)).hasMessage("Cannot connect");
    assertThat(failure(webhook("http://name-that-does-not-resolve.invalid", TIMEOUT)))
        .hasMessageContaining("does not resolve");
  }

  @Test
  void telegramExplainsItsErrorsWithoutSecrets() {
    server.behave(
        FakeHttp.json(
            400,
            "{\"ok\":false,\"error_code\":400,\"description\":\"Bad Request: chat "
                + CHAT + " not found for " + TOKEN + "\"}"));
    assertThat(failure(telegram))
        .hasMessage("Telegram answered 400: Bad Request: chat *** not found for ***");
  }

  @Test
  void telegramSaysHowLongToWait() {
    server.behave(
        FakeHttp.json(
            429,
            "{\"ok\":false,\"error_code\":429,\"description\":\"Too Many Requests: retry after 7\","
                + "\"parameters\":{\"retry_after\":7}}"));
    assertThat(failure(telegram).retryAfter()).isEqualTo(Duration.ofSeconds(7));
  }
}
