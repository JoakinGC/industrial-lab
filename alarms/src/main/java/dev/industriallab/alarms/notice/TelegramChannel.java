package dev.industriallab.alarms.notice;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Sends notices with a Telegram bot. The address of its API contains the token. */
public final class TelegramChannel implements Channel {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  /** Of the API, in characters. */
  private static final int MAX_TEXT = 4096;
  private static final int MAX_DESCRIPTION = 200;

  private final URI api;
  private final String token;
  private final String chatId;
  private final HttpSender http;

  public TelegramChannel(URI api, String token, String chatId, Duration timeout) {
    this.api = api;
    this.token = token;
    this.chatId = chatId;
    this.http = new HttpSender(timeout);
  }

  @Override
  public String name() {
    return "TELEGRAM";
  }

  @Override
  public String target() {
    return api.getScheme() + "://" + api.getRawAuthority();
  }

  @Override
  public void send(long id, Notice notice) throws DeliveryException, InterruptedException {
    String text = NoticeText.of(notice);
    if (text.length() > MAX_TEXT) {
      text = text.substring(0, MAX_TEXT - 1) + "…";
    }
    HttpSender.Answer answer =
        http.post(
            URI.create(target() + "/bot" + token + "/sendMessage"),
            Map.of(),
            JSON.writeValueAsBytes(Map.of("chat_id", chatId, "text", text)));
    if (!answer.isOk()) {
      throw failure(answer);
    }
  }

  private DeliveryException failure(HttpSender.Answer answer) {
    JsonNode body;
    try {
      body = JSON.readTree(answer.body());
    } catch (JacksonException e) {
      body = JSON.missingNode();
    }
    // Whatever is on the other side could repeat what it was sent.
    String description =
        body.path("description").asString("").replace(token, "***").replace(chatId, "***");
    String shown = description.substring(0, Math.min(description.length(), MAX_DESCRIPTION));
    long wait = body.path("parameters").path("retry_after").asLong(0);
    return new DeliveryException(
        "Telegram answered " + answer.status() + (shown.isEmpty() ? "" : ": " + shown),
        wait > 0 ? Duration.ofSeconds(wait) : null);
  }
}
