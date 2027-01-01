package dev.industriallab.gateway.config;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * Settings under {@code gateway}; the defaults are in application.yml. An unknown name, or any
 * value that does not make sense, stops the application with the whole list of problems.
 *
 * @param site second level of every topic.
 * @param streamInterval time between two events of the SSE stream.
 * @param allowedHosts names by which the HTTP API may be called, without port.
 * @param reconnect wait between two attempts to connect, the same for both sides.
 */
@ConfigurationProperties(prefix = "gateway", ignoreUnknownFields = false)
public record GatewayProperties(
    String site,
    Duration streamInterval,
    List<String> allowedHosts,
    Reconnect reconnect,
    OpcUa opcua,
    Mqtt mqtt,
    Buffer buffer,
    List<Tag> tags) {

  /** The wait doubles from the first to the second after each failed attempt. */
  public record Reconnect(Duration minDelay, Duration maxDelay) {}

  /**
   * @param endpoint URL of the server; its host and port are used even if the server announces
   *     others.
   * @param namespaceUri namespace of the tags that do not give their own.
   * @param samplingInterval for the tags that do not give their own.
   * @param publishingInterval how often the server sends what it has sampled.
   * @param keepAlive how often an idle connection is checked.
   */
  public record OpcUa(
      String endpoint,
      String namespaceUri,
      Duration samplingInterval,
      Duration publishingInterval,
      Duration keepAlive) {}

  /**
   * @param clientId unique in the broker; {@code industrial-lab-gateway-<site>} if empty.
   * @param qos 1 or 2.
   */
  public record Mqtt(
      String host,
      int port,
      String clientId,
      int qos,
      boolean retain,
      Duration keepAlive,
      String username,
      Secret password,
      Tls tls) {}

  /**
   * @param caFile PEM file with the authorities to trust; those of the Java runtime if empty.
   */
  public record Tls(boolean enabled, Path caFile) {}

  /**
   * @param maxSize limit of the files on disk.
   */
  public record Buffer(Path directory, DataSize maxSize) {}

  /**
   * @param nodeId OPC UA identifier without the namespace, such as {@code s=Tank.Level}.
   * @param namespaceUri overrides {@link OpcUa#namespaceUri()}.
   * @param topic what follows {@code lab/<site>/}, such as {@code Tank/Level}.
   * @param label name for people, or null.
   * @param unit engineering unit, or null.
   * @param samplingInterval overrides {@link OpcUa#samplingInterval()}.
   */
  public record Tag(
      String nodeId,
      String namespaceUri,
      String topic,
      String label,
      String unit,
      Duration samplingInterval) {

    /** Identifies the tag in the API: its topic with the dots of the plant, {@code Tank.Level}. */
    public String name() {
      return topic.replace('/', '.');
    }
  }

  private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");
  private static final int MAX_TOPIC_BYTES = 1024;

  public GatewayProperties {
    var problems = new Problems();

    problems.check(isTopicPart(site) && !site.contains("/"),
        "site must be one topic level: not empty and without '/', '+', '#' or a leading '$'");
    problems.between("stream-interval", streamInterval, Duration.ofMillis(100), Duration.ofMinutes(1));

    allowedHosts = allowedHosts == null ? List.of() : List.copyOf(allowedHosts);
    problems.check(!allowedHosts.isEmpty(), "allowed-hosts needs at least one name");

    if (problems.present("reconnect", reconnect)) {
      problems.between("reconnect.min-delay", reconnect.minDelay(), Duration.ofMillis(10), Duration.ofMinutes(10));
      problems.between("reconnect.max-delay", reconnect.maxDelay(), Duration.ofMillis(10), Duration.ofMinutes(10));
      problems.check(reconnect.minDelay() == null || reconnect.maxDelay() == null
              || reconnect.minDelay().compareTo(reconnect.maxDelay()) <= 0,
          "reconnect.min-delay must not be greater than reconnect.max-delay");
    }

    if (problems.present("opcua", opcua)) {
      problems.endpoint(opcua.endpoint());
      problems.sampling("opcua.sampling-interval", opcua.samplingInterval());
      problems.sampling("opcua.publishing-interval", opcua.publishingInterval());
      problems.between("opcua.keep-alive", opcua.keepAlive(), Duration.ofMillis(100), Duration.ofMinutes(5));
    }

    if (problems.present("mqtt", mqtt)) {
      problems.check(!isBlank(mqtt.host()) && mqtt.host().matches("[A-Za-z0-9._:-]+"),
          "mqtt.host must be a host name or address, without scheme, port or user");
      problems.check(mqtt.port() >= 1 && mqtt.port() <= 65535, "mqtt.port must be between 1 and 65535");
      problems.check(mqtt.qos() == 1 || mqtt.qos() == 2,
          "mqtt.qos must be 1 or 2: with 0 the broker confirms nothing and messages could be lost");
      problems.between("mqtt.keep-alive", mqtt.keepAlive(), Duration.ofSeconds(1), Duration.ofHours(1));
      boolean password = mqtt.password() != null && !isBlank(mqtt.password().value());
      problems.check(!password || !isBlank(mqtt.username()), "mqtt.password is set but mqtt.username is not");
      if (problems.present("mqtt.tls", mqtt.tls()) && hasPath(mqtt.tls().caFile())) {
        problems.check(mqtt.tls().enabled(), "mqtt.tls.ca-file is set but mqtt.tls.enabled is not true");
        problems.check(Files.isReadable(mqtt.tls().caFile()),
            "mqtt.tls.ca-file cannot be read: " + mqtt.tls().caFile());
      }
    }

    if (problems.present("buffer", buffer)) {
      problems.check(hasPath(buffer.directory()), "buffer.directory is required");
      problems.check(buffer.maxSize() != null
              && buffer.maxSize().compareTo(DataSize.ofKilobytes(64)) >= 0
              && buffer.maxSize().compareTo(DataSize.ofTerabytes(1)) <= 0,
          "buffer.max-size must be between 64KB and 1TB");
    }

    tags = tags == null ? List.of() : List.copyOf(tags);
    problems.check(!tags.isEmpty(), "tags needs at least one tag");
    Set<String> names = new HashSet<>();
    for (int i = 0; i < tags.size(); i++) {
      Tag tag = tags.get(i);
      String name = "tags[" + i + "]";
      problems.nodeId(name, tag.nodeId());
      problems.check(!isBlank(tag.namespaceUri()) || opcua != null && !isBlank(opcua.namespaceUri()),
          name + ".namespace-uri is required, because opcua.namespace-uri is not set");
      boolean validTopic = isTopicPart(tag.topic());
      problems.check(validTopic,
          name + ".topic must be a topic name: not empty, without '+', '#', empty levels or a leading '$'");
      problems.check(!validTopic || names.add(tag.name()),
          name + ".topic '" + tag.topic() + "' is already used by another tag ('/' and '.' count as equal)");
      if (tag.samplingInterval() != null) {
        problems.sampling(name + ".sampling-interval", tag.samplingInterval());
      }
    }

    problems.throwIfAny();
  }

  /** Namespace of the tag, its own or the common one. */
  public String namespaceUri(Tag tag) {
    return isBlank(tag.namespaceUri()) ? opcua.namespaceUri() : tag.namespaceUri();
  }

  public Duration samplingInterval(Tag tag) {
    return tag.samplingInterval() == null ? opcua.samplingInterval() : tag.samplingInterval();
  }

  public String topic(String name) {
    return "lab/" + site + "/" + name;
  }

  public String clientId() {
    return isBlank(mqtt.clientId()) ? "industrial-lab-gateway-" + site : mqtt.clientId();
  }

  public static boolean isBlank(String text) {
    return text == null || text.isBlank();
  }

  /** Whether a path was given; an empty property becomes an empty path. */
  public static boolean hasPath(Path path) {
    return path != null && !path.toString().isEmpty();
  }

  private static boolean isTopicPart(String text) {
    return !isBlank(text)
        && !text.startsWith("$")
        && !text.contains("+")
        && !text.contains("#")
        && !("/" + text + "/").contains("//")
        && !CONTROL.matcher(text).find()
        && text.getBytes(StandardCharsets.UTF_8).length <= MAX_TOPIC_BYTES;
  }

  /** Everything that is wrong, to tell it all at once. */
  private static final class Problems {
    private final List<String> found = new ArrayList<>();

    void check(boolean ok, String problem) {
      if (!ok) {
        found.add("gateway." + problem);
      }
    }

    boolean present(String name, Object value) {
      check(value != null, name + " is required");
      return value != null;
    }

    void between(String name, Duration value, Duration min, Duration max) {
      check(value != null && value.compareTo(min) >= 0 && value.compareTo(max) <= 0,
          "%s must be between %s and %s".formatted(name, text(min), text(max)));
    }

    void sampling(String name, Duration value) {
      between(name, value, Duration.ofMillis(10), Duration.ofHours(1));
    }

    void endpoint(String endpoint) {
      try {
        URI uri = new URI(endpoint == null ? "" : endpoint);
        check("opc.tcp".equals(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null,
            "opcua.endpoint must look like opc.tcp://host:4840, without a user");
      } catch (URISyntaxException e) {
        // The message of the exception would repeat the text, which might carry a password.
        check(false, "opcua.endpoint is not a valid URL");
      }
    }

    void nodeId(String name, String nodeId) {
      if (nodeId != null && nodeId.startsWith("ns=")) {
        check(false, name + ".node-id must not carry a namespace index, which can change when the"
            + " server restarts; use namespace-uri");
      } else {
        check(nodeId != null && NodeId.parseSafe(nodeId).isPresent(),
            name + ".node-id must look like s=Tank.Level or i=1234, but is '" + nodeId + "'");
      }
    }

    void throwIfAny() {
      if (!found.isEmpty()) {
        throw new IllegalArgumentException("Invalid configuration: " + String.join("; ", found));
      }
    }

    private static String text(Duration duration) {
      long ms = duration.toMillis();
      return ms % 1000 == 0 ? ms / 1000 + "s" : ms + "ms";
    }
  }
}
