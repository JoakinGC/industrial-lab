package dev.industriallab.gateway.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class GatewayPropertiesTest {

  @EnableConfigurationProperties(GatewayProperties.class)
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
  void theDefaultsCoverEveryTagOfTheSimulator() {
    runner.run(
        context -> {
          var properties = context.getBean(GatewayProperties.class);
          // The table of docs/SPEC.md.
          List<String> tags =
              List.of(
                  "Tank.Level", "Tank.Temperature", "Inflow", "Outflow", "Pressure",
                  "Pump1.Running", "Pump2.Running", "Pump1.Command", "Pump2.Command",
                  "Pump1.Current", "Pump2.Current", "AutoMode");
          assertThat(properties.tags())
              .extracting(GatewayProperties.Tag::nodeId)
              .containsExactlyElementsOf(tags.stream().map(t -> "s=PumpStation1." + t).toList());
          assertThat(properties.tags())
              .extracting(GatewayProperties.Tag::topic)
              .containsExactlyElementsOf(tags.stream().map(t -> "PumpStation1/" + t.replace('.', '/')).toList());
          assertThat(properties.tags())
              .extracting(GatewayProperties.Tag::name)
              .containsExactlyElementsOf(tags.stream().map(t -> "PumpStation1." + t).toList());
          assertThat(properties.tags())
              .extracting(GatewayProperties.Tag::label)
              .doesNotContainNull()
              .doesNotHaveDuplicates();
          assertThat(properties.clientId()).isEqualTo("industrial-lab-gateway-demo");
          assertThat(properties.mqtt().qos()).isEqualTo(1);
        });
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "site= | site must be one topic level",
        "site=a/b | site must be one topic level",
        "allowed-hosts= | allowed-hosts needs at least one name",
        "stream-interval=1ms | stream-interval must be between 100ms and 60s",
        "reconnect.min-delay=1m | min-delay must not be greater",
        "opcua.endpoint=http://host:4840 | opcua.endpoint must look like opc.tcp://",
        "opcua.endpoint=opc.tcp://user:pw@host:4840 | without a user",
        "opcua.keep-alive=0s | opcua.keep-alive must be between",
        "mqtt.host=mqtt://broker | mqtt.host must be a host name",
        "mqtt.port=0 | mqtt.port must be between 1 and 65535",
        "mqtt.qos=0 | mqtt.qos must be 1 or 2",
        "mqtt.password=x | mqtt.username is not",
        "mqtt.tls.ca-file=/nope.pem | mqtt.tls.enabled is not true",
        "buffer.max-size=1KB | buffer.max-size must be between 64KB and 1TB",
        "tags[0].topic= | tags[0].topic must be a topic name",
        "tags[0].topic=$status | tags[0].topic must be a topic name",
        "tags[0].node-id=ns=2;s=A | must not carry a namespace index",
        "tags[0].node-id=Tank.Level | tags[0].node-id must look like s=Tank.Level",
        "tags[0].sampling-interval=1ms | tags[0].sampling-interval must be between",
        "sitee=x | gateway.sitee",
      })
  void anInvalidValueStopsTheStartWithAnExplanation(String property, String message) {
    var values = new ArrayList<>(List.of("gateway." + property));
    if (property.startsWith("tags[0]")) {
      for (String needed : List.of("topic=A", "node-id=s=A")) {
        if (!property.startsWith("tags[0]." + needed.substring(0, needed.indexOf('=')))) {
          values.add("gateway.tags[0]." + needed);
        }
      }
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
            "gateway.mqtt.qos=0",
            "gateway.tags[0].topic=A",
            "gateway.tags[0].node-id=s=A",
            "gateway.tags[1].topic=A",
            "gateway.tags[1].node-id=s=B",
            "gateway.tags[2].topic=B/C",
            "gateway.tags[2].node-id=s=C",
            "gateway.tags[3].topic=B.C",
            "gateway.tags[3].node-id=s=D")
        .run(
            context ->
                assertThat(rootMessage(context.getStartupFailure()))
                    .contains("mqtt.qos")
                    .contains("tags[1].topic 'A' is already used")
                    .contains("tags[3].topic 'B.C' is already used"));
  }

  @Test
  void thePasswordIsNotPrinted() {
    runner
        .withPropertyValues("gateway.mqtt.username=u", "gateway.mqtt.password=hidden-word")
        .run(
            context -> {
              var properties = context.getBean(GatewayProperties.class);
              assertThat(properties.mqtt().password().value()).isEqualTo("hidden-word");
              assertThat(properties.toString()).doesNotContain("hidden-word");
            });
  }
}
