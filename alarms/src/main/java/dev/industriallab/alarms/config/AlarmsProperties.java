package dev.industriallab.alarms.config;

import dev.industriallab.alarms.core.Tag;
import dev.industriallab.alarms.rule.Priority;
import dev.industriallab.alarms.rule.Rule;
import dev.industriallab.alarms.rule.RuleType;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under {@code alarms}; the defaults are in application.yml. An unknown name, or any
 * value that does not make sense, stops the application with the whole list of problems.
 *
 * @param database file, created if it is missing.
 * @param streamInterval time between two events of the SSE stream.
 * @param allowedHosts names by which the API may be called, without port.
 * @param escalateAfter for the rules that do not give their own; zero to never escalate.
 * @param maxSilence the longest a silence can last.
 * @param retention how long closed alarms are kept.
 * @param reconnect wait between two attempts to connect.
 */
@ConfigurationProperties(prefix = "alarms", ignoreUnknownFields = false)
public record AlarmsProperties(
    Path database,
    Duration streamInterval,
    List<String> allowedHosts,
    Duration escalateAfter,
    Duration maxSilence,
    Duration retention,
    Backoff reconnect,
    OpcUa opcua,
    Notices notices,
    List<TagSettings> tags,
    List<RuleSettings> rules) {

  /** The wait doubles from the first to the second after each failed attempt. */
  public record Backoff(Duration minDelay, Duration maxDelay) {}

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
   * @param attempts how many times a notice is tried before giving it up.
   * @param timeout for the whole exchange with a server.
   */
  public record Notices(
      int attempts,
      Backoff retry,
      Duration timeout,
      Group group,
      Log log,
      Webhook webhook,
      Telegram telegram) {}

  /**
   * @param window how long notices are held to make a summary.
   * @param maxSingle how many go out one by one within a window.
   */
  public record Group(Duration window, int maxSingle) {}

  public record Log(boolean enabled, Priority minPriority) {}

  /** Enabled if it has a URL. */
  public record Webhook(Secret url, Secret token, Priority minPriority) {}

  /** Enabled if it has a token and a chat. */
  public record Telegram(Secret token, Secret chatId, String apiUrl, Priority minPriority) {

    /** What is missing, or null. */
    public String missing() {
      if (hasText(token) && hasText(chatId)) {
        return null;
      }
      return hasText(token)
          ? "The chat is missing"
          : hasText(chatId) ? "The token is missing" : "It has no token and chat";
    }
  }

  /**
   * @param nodeId OPC UA identifier without the namespace, such as {@code s=Tank.Level}.
   * @param name for the rules and the API; the text of the identifier if it is not given.
   * @param namespaceUri overrides {@link OpcUa#namespaceUri()}.
   * @param unit engineering unit, or null.
   * @param samplingInterval overrides {@link OpcUa#samplingInterval()}.
   */
  public record TagSettings(
      String nodeId, String name, String namespaceUri, String unit, Duration samplingInterval) {

    String nameOrId() {
      return isBlank(name) && nodeId != null && nodeId.startsWith("s=") ? nodeId.substring(2) : name;
    }
  }

  /**
   * See {@link Rule}. Type and priority are texts so that a wrong one is told with the rest.
   *
   * @param escalateAfter overrides {@link AlarmsProperties#escalateAfter()}.
   */
  public record RuleSettings(
      String id,
      String type,
      String tag,
      Double threshold,
      Double hysteresis,
      Boolean activeWhen,
      GuardSettings onlyWhile,
      Duration activationDelay,
      Duration normalizationDelay,
      Duration escalateAfter,
      String priority,
      String message) {}

  /** A boolean tag that has to have a value too. */
  public record GuardSettings(String tag, Boolean value) {}

  private static final Pattern RULE_ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");
  private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");
  private static final Pattern TELEGRAM_TOKEN = Pattern.compile("[0-9]+:[A-Za-z0-9_-]+");
  private static final Pattern VISIBLE_ASCII = Pattern.compile("[!-~]+");
  private static final Duration SECOND = Duration.ofSeconds(1);
  private static final Duration DAY = Duration.ofDays(1);

  public AlarmsProperties {
    var problems = new Problems();

    problems.check(database != null && !database.toString().isEmpty(), "database is required");
    problems.between("stream-interval", streamInterval, Duration.ofMillis(100), Duration.ofMinutes(1));
    allowedHosts = allowedHosts == null ? List.of() : List.copyOf(allowedHosts);
    problems.check(!allowedHosts.isEmpty(), "allowed-hosts needs at least one name");
    problems.between("escalate-after", escalateAfter, Duration.ZERO, DAY.multipliedBy(30));
    problems.between("max-silence", maxSilence, Duration.ofMinutes(1), DAY.multipliedBy(30));
    problems.between("retention", retention, Duration.ofHours(1), DAY.multipliedBy(36_500));
    problems.backoff("reconnect", reconnect);

    if (problems.present("opcua", opcua)) {
      problems.endpoint(opcua.endpoint());
      problems.sampling("opcua.sampling-interval", opcua.samplingInterval());
      problems.sampling("opcua.publishing-interval", opcua.publishingInterval());
      problems.between("opcua.keep-alive", opcua.keepAlive(), Duration.ofMillis(100), Duration.ofMinutes(5));
    }
    if (problems.present("notices", notices)) {
      checkNotices(problems, notices);
    }

    tags = tags == null ? List.of() : List.copyOf(tags);
    rules = rules == null ? List.of() : List.copyOf(rules);
    Set<String> names = checkTags(problems, tags, opcua);
    problems.check(!rules.isEmpty(), "rules needs at least one rule");
    Set<String> ids = new LinkedHashSet<>();
    for (int i = 0; i < rules.size(); i++) {
      checkRule(problems, "rules[" + i + "]", rules.get(i), names, ids);
    }
    problems.throwIfAny();
  }

  private static void checkNotices(Problems problems, Notices notices) {
    problems.check(notices.attempts() >= 1 && notices.attempts() <= 100,
        "notices.attempts must be between 1 and 100");
    problems.backoff("notices.retry", notices.retry());
    problems.between("notices.timeout", notices.timeout(), Duration.ofMillis(100), Duration.ofMinutes(1));
    if (problems.present("notices.group", notices.group())) {
      problems.between("notices.group.window", notices.group().window(), SECOND, Duration.ofHours(1));
      problems.check(notices.group().maxSingle() >= 1 && notices.group().maxSingle() <= 100,
          "notices.group.max-single must be between 1 and 100");
    }
    if (problems.present("notices.log", notices.log())) {
      problems.present("notices.log.min-priority", notices.log().minPriority());
    }
    Webhook webhook = notices.webhook();
    if (problems.present("notices.webhook", webhook)) {
      problems.present("notices.webhook.min-priority", webhook.minPriority());
      // Never with the value: it may be a secret.
      problems.check(!hasText(webhook.url()) || isHttp(webhook.url().value()),
          "notices.webhook.url must be an http or https address without user or fragment (its value is"
              + " not shown)");
      problems.check(!hasText(webhook.token()) || VISIBLE_ASCII.matcher(webhook.token().value()).matches(),
          "notices.webhook.token has characters that cannot be sent (its value is not shown)");
      problems.check(!hasText(webhook.token()) || hasText(webhook.url()),
          "notices.webhook.token is set but notices.webhook.url is not");
    }
    Telegram telegram = notices.telegram();
    if (problems.present("notices.telegram", telegram)) {
      problems.present("notices.telegram.min-priority", telegram.minPriority());
      problems.check(isHttp(telegram.apiUrl()), "notices.telegram.api-url must be an http or https address");
      problems.check(!hasText(telegram.token()) || TELEGRAM_TOKEN.matcher(telegram.token().value()).matches(),
          "notices.telegram.token does not look like 123456:letters (its value is not shown)");
    }
  }

  private static Set<String> checkTags(Problems problems, List<TagSettings> tags, OpcUa opcua) {
    problems.check(!tags.isEmpty(), "tags needs at least one tag");
    Set<String> names = new LinkedHashSet<>();
    for (int i = 0; i < tags.size(); i++) {
      TagSettings tag = tags.get(i);
      String name = "tags[" + i + "]";
      problems.nodeId(name, tag.nodeId());
      problems.check(!isBlank(tag.namespaceUri()) || opcua != null && !isBlank(opcua.namespaceUri()),
          name + ".namespace-uri is required, because opcua.namespace-uri is not set");
      if (isBlank(tag.nameOrId())) {
        problems.check(false, name + ".name is required, because its node-id is not a text");
      } else {
        problems.check(names.add(tag.nameOrId()),
            name + ".name '" + tag.nameOrId() + "' is already used by another tag");
      }
      if (tag.samplingInterval() != null) {
        problems.sampling(name + ".sampling-interval", tag.samplingInterval());
      }
    }
    return names;
  }

  private static void checkRule(
      Problems problems, String position, RuleSettings rule, Set<String> tags, Set<String> ids) {
    boolean validId = rule.id() != null && RULE_ID.matcher(rule.id()).matches();
    problems.check(validId,
        position + ".id must have only lower case letters, digits and hyphens, 64 at most");
    // From here on, the name helps more than the position.
    String name = validId ? "rules[" + rule.id() + "]" : position;
    problems.check(!validId || ids.add(rule.id()), name + ".id is used by more than one rule");
    problems.check(parse(Priority.class, rule.priority()) != null,
        name + ".priority must be one of " + Arrays.toString(Priority.values()));
    problems.check(!isBlank(rule.message()) && rule.message().length() <= 200
            && !CONTROL.matcher(rule.message()).find(),
        name + ".message is required, in one line of up to 200 characters");
    problems.optionalDelay(name + ".activation-delay", rule.activationDelay());
    problems.optionalDelay(name + ".normalization-delay", rule.normalizationDelay());
    problems.optionalDelay(name + ".escalate-after", rule.escalateAfter());

    RuleType type = parse(RuleType.class, rule.type());
    if (type == null) {
      problems.check(false, name + ".type must be one of " + Arrays.toString(RuleType.values()));
      return;
    }
    if (type == RuleType.NO_COMMUNICATION) {
      problems.check(rule.tag() == null, name + ".tag is not for " + type + ", which watches the server");
    } else {
      problems.tag(name + ".tag", rule.tag(), tags);
    }
    if (type.hasThreshold()) {
      problems.check(rule.threshold() != null && Double.isFinite(rule.threshold()),
          name + ".threshold is required, and has to be a number");
      problems.check(rule.hysteresis() == null || rule.hysteresis() >= 0 && Double.isFinite(rule.hysteresis()),
          name + ".hysteresis must be zero or more");
    } else {
      problems.check(rule.threshold() == null, name + ".threshold is not for " + type);
      problems.check(rule.hysteresis() == null, name + ".hysteresis is not for " + type);
    }
    problems.check((type == RuleType.BOOLEAN) == (rule.activeWhen() != null),
        type == RuleType.BOOLEAN
            ? name + ".active-when is required: the value, true or false, that raises the alarm"
            : name + ".active-when is not for " + type);
    if (rule.onlyWhile() != null) {
      problems.check(type.isProcess(), name + ".only-while is not for " + type);
      problems.tag(name + ".only-while.tag", rule.onlyWhile().tag(), tags);
      problems.check(rule.onlyWhile().value() != null, name + ".only-while.value is required: true or false");
    }
  }

  /** The tags, ready to be read. */
  public List<Tag> resolvedTags() {
    return tags.stream()
        .map(
            tag ->
                new Tag(
                    tag.nameOrId(),
                    isBlank(tag.namespaceUri()) ? opcua.namespaceUri() : tag.namespaceUri(),
                    tag.nodeId(),
                    isBlank(tag.unit()) ? null : tag.unit(),
                    tag.samplingInterval() == null
                        ? opcua.samplingInterval()
                        : tag.samplingInterval()))
        .toList();
  }

  /** The rules, complete with the default values. */
  public List<Rule> resolvedRules() {
    Map<String, String> units = new LinkedHashMap<>();
    resolvedTags().forEach(tag -> units.put(tag.name(), tag.unit()));
    return rules.stream()
        .map(
            rule ->
                new Rule(
                    rule.id(),
                    RuleType.valueOf(rule.type()),
                    rule.tag(),
                    RuleType.valueOf(rule.type()).hasThreshold() ? units.get(rule.tag()) : null,
                    rule.threshold(),
                    rule.hysteresis() == null ? 0 : rule.hysteresis(),
                    rule.activeWhen(),
                    rule.onlyWhile() == null
                        ? null
                        : new Rule.Guard(rule.onlyWhile().tag(), rule.onlyWhile().value()),
                    orZero(rule.activationDelay()),
                    orZero(rule.normalizationDelay()),
                    rule.escalateAfter() == null ? escalateAfter : rule.escalateAfter(),
                    Priority.valueOf(rule.priority()),
                    rule.message().strip()))
        .toList();
  }

  private static Duration orZero(Duration duration) {
    return duration == null ? Duration.ZERO : duration;
  }

  public static boolean isBlank(String text) {
    return text == null || text.isBlank();
  }

  public static boolean hasText(Secret secret) {
    return secret != null && !isBlank(secret.value());
  }

  private static <E extends Enum<E>> E parse(Class<E> type, String name) {
    return Arrays.stream(type.getEnumConstants())
        .filter(value -> value.name().equals(name))
        .findFirst()
        .orElse(null);
  }

  private static boolean isHttp(String address) {
    try {
      URI uri = new URI(address == null ? "" : address);
      return ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
          && uri.getHost() != null
          && uri.getRawUserInfo() == null
          && uri.getRawFragment() == null;
    } catch (URISyntaxException e) {
      return false;
    }
  }

  /** Everything that is wrong, to tell it all at once. */
  private static final class Problems {
    private final List<String> found = new ArrayList<>();

    void check(boolean ok, String problem) {
      if (!ok) {
        found.add("alarms." + problem);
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

    void backoff(String name, Backoff backoff) {
      if (present(name, backoff)) {
        between(name + ".min-delay", backoff.minDelay(), Duration.ofMillis(10), Duration.ofHours(1));
        between(name + ".max-delay", backoff.maxDelay(), Duration.ofMillis(10), Duration.ofHours(1));
        check(backoff.minDelay() == null || backoff.maxDelay() == null
                || backoff.minDelay().compareTo(backoff.maxDelay()) <= 0,
            name + ".min-delay must not be greater than " + name + ".max-delay");
      }
    }

    void sampling(String name, Duration value) {
      between(name, value, Duration.ofMillis(10), Duration.ofHours(1));
    }

    void optionalDelay(String name, Duration value) {
      if (value != null) {
        between(name, value, Duration.ZERO, DAY);
      }
    }

    void tag(String name, String tag, Set<String> tags) {
      if (isBlank(tag)) {
        check(false, name + " is required");
      } else {
        check(tags.contains(tag), name + " '" + tag + "' is not in alarms.tags");
      }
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
      if (ms % 1000 != 0) {
        return ms + "ms";
      }
      return ms > 0 && ms % DAY.toMillis() == 0 ? ms / DAY.toMillis() + "d" : ms / 1000 + "s";
    }
  }
}
