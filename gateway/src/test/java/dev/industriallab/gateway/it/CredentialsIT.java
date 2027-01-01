package dev.industriallab.gateway.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class CredentialsIT extends Scenario {

  private static final String[] EVERYTHING = {"--logging.level.root=DEBUG"};

  @Test
  void credentialsAreUsedAndNeverShown() throws Exception {
    var gateway =
        closeAfterwards(
            new GatewayProcess(
                directory.resolve("gateway.log"),
                Map.of(
                    "GATEWAY_MQTT_USERNAME", TestBroker.USER,
                    "GATEWAY_MQTT_PASSWORD", TestBroker.PASSWORD),
                arguments(EVERYTHING)));
    await().until(() -> consumer.lastQualityIs("Level", "GOOD"));
    assertHidden(gateway.output());
    assertThat(gateway.output()).as("it does log in detail").contains("DEBUG");
    assertHidden(get("/api/status").body());
    assertHidden(get("/actuator/health").body());
    assertThat(get("/actuator/env").statusCode()).isEqualTo(404);
  }

  @Test
  void aRejectedPasswordIsAnUnderstandableErrorThatDoesNotShowIt() throws Exception {
    var gateway =
        closeAfterwards(
            new GatewayProcess(
                directory.resolve("gateway.log"),
                Map.of(
                    "GATEWAY_MQTT_USERNAME", TestBroker.USER,
                    "GATEWAY_MQTT_PASSWORD", TestBroker.PASSWORD + "-wrong"),
                arguments(EVERYTHING)));
    await()
        .ignoreExceptions()
        .until(() -> !status().path("links").path("MQTT").path("lastError").isNull());
    assertThat(status().path("links").path("MQTT").path("lastError").path("message").asString())
        .containsAnyOf("NOT_AUTHORIZED", "BAD_USER_NAME_OR_PASSWORD");
    assertHidden(gateway.output());
    assertHidden(get("/api/status").body());
  }

  private static void assertHidden(String text) {
    assertThat(text).isNotEmpty();
    assertThat(text.contains(TestBroker.PASSWORD)).as("the password is shown").isFalse();
    assertThat(text.contains(TestBroker.USER)).as("the user is shown").isFalse();
  }
}
