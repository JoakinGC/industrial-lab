package dev.industriallab.alarms.notice;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/** Posts each notice as JSON to an address, which may be a secret in itself. */
public final class WebhookChannel implements Channel {

  /** What is posted; described in docs/SPEC.md. */
  private record Body(
      long id,
      Notice.Kind kind,
      Instant createdAt,
      String text,
      Notice.Item alarm,
      Notice.Summary summary) {}

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final URI address;
  private final String token;
  private final HttpSender http;

  /**
   * @param token sent as a bearer token, or null.
   */
  public WebhookChannel(URI address, String token, Duration timeout) {
    this.address = address;
    this.token = token;
    this.http = new HttpSender(timeout);
  }

  @Override
  public String name() {
    return "WEBHOOK";
  }

  /** Only the host: the path of many webhooks is what gives access to them. */
  @Override
  public String target() {
    return address.getScheme() + "://" + address.getRawAuthority();
  }

  @Override
  public void send(long id, Notice notice) throws DeliveryException, InterruptedException {
    var headers = new HashMap<String, String>();
    headers.put("Idempotency-Key", "industrial-lab-notice-" + id);
    if (token != null) {
      headers.put("Authorization", "Bearer " + token);
    }
    var body =
        new Body(
            id, notice.kind(), notice.createdAt(), NoticeText.of(notice), notice.alarm(),
            notice.summary());
    HttpSender.Answer answer = http.post(address, Map.copyOf(headers), JSON.writeValueAsBytes(body));
    if (!answer.isOk()) {
      throw new DeliveryException(
          "The server answered "
              + answer.status()
              + (answer.status() / 100 == 3 ? "; redirects are not followed" : ""));
    }
  }
}
