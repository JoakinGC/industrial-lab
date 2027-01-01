package dev.industriallab.alarms.config;

import static org.assertj.core.api.Assertions.assertThat;

import dev.industriallab.alarms.core.Tag;
import dev.industriallab.alarms.rule.Rule;
import dev.industriallab.alarms.rule.RuleType;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class AlarmsPropertiesTest {

  @EnableConfigurationProperties(AlarmsProperties.class)
  static class Configuration {}

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withInitializer(new ConfigDataApplicationContextInitializer())
          .withUserConfiguration(Configuration.class);

  private static String rootMessage(Throwable error) {
    Throwable root = error;
    while (root.getCause() != null) {
      root = root.getCause();
    }
    return root.getMessage();
  }

  @Test
  void theDefaultRulesWatchTheWholeStation() {
    runner.run(
        context -> {
          var properties = context.getBean(AlarmsProperties.class);
          assertThat(properties.resolvedTags()).hasSize(12);
          assertThat(properties.resolvedTags().getFirst())
              .isEqualTo(
                  new Tag(
                      "PumpStation1.Tank.Level", "urn:industrial-lab:plant",
                      "s=PumpStation1.Tank.Level", "%", Duration.ofMillis(500)));
          List<Rule> rules = properties.resolvedRules();
          assertThat(rules).extracting(Rule::type).contains(RuleType.values());
          assertThat(rules)
              .filteredOn(rule -> rule.id().equals("pump1-not-running"))
              .singleElement()
              .satisfies(
                  rule -> {
                    assertThat(rule.activeWhen()).isFalse();
                    assertThat(rule.onlyWhile())
                        .isEqualTo(new Rule.Guard("PumpStation1.Pump1.Command", true));
                    assertThat(rule.escalateAfter()).isEqualTo(Duration.ofMinutes(10));
                  });
          assertThat(properties.notices().telegram().missing()).isNotNull();
        });
  }

  /** The rule is a good one of type HIGH, apart from what each case changes or, with "-", omits. */
  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "rules[0].id=High level | rules[0].id must have only lower case letters",
        "rules[0].type=HIGHEST | rules[level].type must be one of [HIGH, LOW, BOOLEAN, BAD_QUALITY, NO_COMMUNICATION]",
        "rules[0].priority=URGENT | rules[level].priority must be one of [LOW, MEDIUM, HIGH, CRITICAL]",
        "rules[0].tag=Levle | rules[level].tag 'Levle' is not in alarms.tags",
        "rules[0].tag=- | rules[level].tag is required",
        "rules[0].threshold=- | rules[level].threshold is required",
        "rules[0].threshold=NaN | rules[level].threshold is required",
        "rules[0].hysteresis=-1 | rules[level].hysteresis must be zero or more",
        "rules[0].activation-delay=-1s | rules[level].activation-delay must be between 0s and 1d",
        "rules[0].normalization-delay=48h | rules[level].normalization-delay must be between 0s and 1d",
        "rules[0].message=- | rules[level].message is required",
        "rules[0].active-when=true | rules[level].active-when is not for HIGH",
        "rules[0].type=BOOLEAN | rules[level].active-when is required",
        "rules[0].type=BOOLEAN | rules[level].threshold is not for BOOLEAN",
        "rules[0].type=BAD_QUALITY | rules[level].threshold is not for BAD_QUALITY",
        "rules[0].type=NO_COMMUNICATION | rules[level].tag is not for NO_COMMUNICATION",
        "rules[0].only-while.tag=Level | rules[level].only-while.value is required",
        "rules[0].only-while.value=true | rules[level].only-while.tag is required",
        "rules[0].thresold=3 | alarms.rules[0].thresold",
        "rules[1].id=level | rules[level].id is used by more than one rule",
        "tags[1].node-id=s=Level | tags[1].name 'Level' is already used",
        "tags[1].node-id=i=7 | tags[1].name is required",
        "tags[1].node-id=ns=2;s=A | must not carry a namespace index",
        "escalate-after=-1s | escalate-after must be between",
        "max-silence=0s | max-silence must be between",
        "retention=1s | retention must be between",
        "opcua.endpoint=opc.tcp://user:pw@host:4840 | without a user",
        "notices.attempts=0 | notices.attempts must be between 1 and 100",
        "notices.retry.min-delay=30m | notices.retry.min-delay must not be greater",
        "notices.timeout=0s | notices.timeout must be between 100ms and 60s",
        "notices.group.max-single=0 | notices.group.max-single must be between",
        "notices.telegram.api-url=ftp://x | notices.telegram.api-url must be",
        "notices.webhook.token=x | notices.webhook.url is not",
      })
  void anInvalidValueStopsTheStartWithAnExplanation(String property, String message) {
    String name = property.substring(0, property.indexOf('='));
    var values = new ArrayList<String>();
    for (String good :
        List.of(
            "tags[0].node-id=s=Level", "rules[0].id=level", "rules[0].type=HIGH",
            "rules[0].tag=Level", "rules[0].threshold=90", "rules[0].priority=HIGH",
            "rules[0].message=m")) {
      if (!good.startsWith(name + "=")) {
        values.add("alarms." + good);
      }
    }
    if (!property.endsWith("=-")) {
      values.add("alarms." + property);
    }
    runner
        .withPropertyValues(values.toArray(String[]::new))
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(rootMessage(context.getStartupFailure())).contains(message);
            });
  }

  @Test
  void everyProblemIsToldAtOnce() {
    runner
        .withPropertyValues(
            "alarms.tags[0].node-id=s=Level",
            "alarms.rules[0].id=one",
            "alarms.rules[0].type=HIGH",
            "alarms.rules[0].tag=Nothing",
            "alarms.rules[1].id=two")
        .run(
            context ->
                assertThat(rootMessage(context.getStartupFailure()))
                    .contains("rules[one].tag 'Nothing'")
                    .contains("rules[one].threshold is required")
                    .contains("rules[two].type must be one of"));
  }

  @ParameterizedTest
  @CsvSource({
    "webhook.url, ftp://host/hidden-word",
    "webhook.url, https://user:hidden-word@host/",
    "webhook.url, http://bad host/hidden-word",
    "webhook.token, hidden-word with spaces",
    "telegram.token, hidden-word",
    "telegram.token, 123:hidden-word/../x",
  })
  void aWrongSecretIsNotShown(String property, String value) {
    runner
        .withPropertyValues(
            "alarms.notices.webhook.url=http://host/", "alarms.notices." + property + "=" + value)
        .run(
            context -> {
              assertThat(context).hasFailed();
              for (Throwable e = context.getStartupFailure(); e != null; e = e.getCause()) {
                assertThat(e.toString()).doesNotContain("hidden-word");
              }
              assertThat(rootMessage(context.getStartupFailure())).contains(property);
            });
  }

  @Test
  void secretsAreNotPrintedAndHalfATelegramIsNotEnabled() {
    runner
        .withPropertyValues("ALARMS_TELEGRAM_TOKEN=123:hidden-word")
        .run(
            context -> {
              var properties = context.getBean(AlarmsProperties.class);
              assertThat(properties.notices().telegram().token().value()).isEqualTo("123:hidden-word");
              assertThat(properties.notices().telegram().missing()).isEqualTo("The chat is missing");
              assertThat(properties.toString()).doesNotContain("hidden-word");
            });
  }
}
