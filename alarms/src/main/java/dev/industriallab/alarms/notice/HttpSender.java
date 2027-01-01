package dev.industriallab.alarms.notice;

import dev.industriallab.alarms.notice.Channel.DeliveryException;
import java.io.ByteArrayOutputStream;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodySubscriber;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLException;

/**
 * Posts JSON with strict limits: redirects are not followed, the whole exchange has a time limit,
 * and only the beginning of the answer to a failed request is read.
 *
 * <p>Its errors never repeat the message of an exception, which could carry the address and, in it,
 * a secret.
 */
final class HttpSender {

  /**
   * @param body beginning of the answer; empty if it went well.
   */
  record Answer(int status, String body) {

    boolean isOk() {
      return status >= 200 && status < 300;
    }
  }

  private static final int MAX_BODY = 4096;

  private final HttpClient client;
  private final Duration timeout;

  HttpSender(Duration timeout) {
    this.timeout = timeout;
    this.client =
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(timeout)
            .build();
  }

  Answer post(URI address, Map<String, String> headers, byte[] json)
      throws DeliveryException, InterruptedException {
    var request =
        HttpRequest.newBuilder(address)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofByteArray(json));
    headers.forEach(request::header);
    // The limit of HttpRequest does not cover the body of the answer; this one covers everything.
    CompletableFuture<HttpResponse<String>> exchange =
        client.sendAsync(
            request.build(),
            info -> new Beginning(info.statusCode() / 100 == 2 ? 0 : MAX_BODY));
    try {
      HttpResponse<String> response = exchange.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
      return new Answer(response.statusCode(), response.body());
    } catch (TimeoutException e) {
      exchange.cancel(true);
      throw new DeliveryException(noAnswer());
    } catch (InterruptedException e) {
      exchange.cancel(true);
      throw e;
    } catch (ExecutionException e) {
      throw new DeliveryException(describe(e.getCause()));
    }
  }

  private String describe(Throwable error) {
    for (Throwable e = error; e != null; e = e.getCause()) {
      if (e instanceof UnresolvedAddressException) {
        return "The name of the host does not resolve";
      }
      if (e instanceof HttpTimeoutException) {
        return noAnswer();
      }
      if (e instanceof SSLException) {
        return "The secure connection failed: is its certificate valid?";
      }
    }
    return error instanceof ConnectException
        ? "Cannot connect"
        : "The connection failed (" + error.getClass().getSimpleName() + ")";
  }

  private String noAnswer() {
    return "No answer within " + timeout.toMillis() + " ms";
  }

  /** Keeps the first bytes and drops the connection when there are more. */
  private static final class Beginning implements BodySubscriber<String> {

    private final int limit;
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private final CompletableFuture<String> body = new CompletableFuture<>();
    private Flow.Subscription subscription;

    Beginning(int limit) {
      this.limit = limit;
    }

    @Override
    public CompletionStage<String> getBody() {
      return body;
    }

    @Override
    public void onSubscribe(Flow.Subscription newSubscription) {
      subscription = newSubscription;
      if (limit == 0) {
        finish();
      } else {
        subscription.request(1);
      }
    }

    @Override
    public void onNext(List<ByteBuffer> buffers) {
      for (ByteBuffer buffer : buffers) {
        var chunk = new byte[Math.min(buffer.remaining(), limit - bytes.size())];
        buffer.get(chunk);
        bytes.writeBytes(chunk);
      }
      if (bytes.size() >= limit) {
        finish();
      } else {
        subscription.request(1);
      }
    }

    private void finish() {
      subscription.cancel();
      onComplete();
    }

    @Override
    public void onError(Throwable error) {
      body.completeExceptionally(error);
    }

    @Override
    public void onComplete() {
      body.complete(bytes.toString(StandardCharsets.UTF_8));
    }
  }
}
