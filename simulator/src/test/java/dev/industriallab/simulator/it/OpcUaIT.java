package dev.industriallab.simulator.it;

import static org.assertj.core.api.Assertions.assertThat;

import dev.industriallab.simulator.plant.Tag;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.eclipse.milo.opcua.sdk.client.OpcUaClient;
import org.eclipse.milo.opcua.sdk.client.subscriptions.OpcUaMonitoredItem;
import org.eclipse.milo.opcua.sdk.client.subscriptions.OpcUaSubscription;
import org.eclipse.milo.opcua.stack.core.StatusCodes;
import org.eclipse.milo.opcua.stack.core.types.builtin.DataValue;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.eclipse.milo.opcua.stack.core.types.builtin.StatusCode;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;
import org.eclipse.milo.opcua.stack.core.types.enumerated.TimestampsToReturn;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OpcUaIT extends SimulatorIT {

  private OpcUaClient client;
  private int namespace;

  @BeforeEach
  void connect() throws Exception {
    client = OpcUaClient.create("opc.tcp://127.0.0.1:" + OPCUA_PORT);
    client.connect();
    namespace = client.getNamespaceTable().getIndex("urn:industrial-lab:plant").intValue();
  }

  @AfterEach
  void disconnect() throws Exception {
    client.disconnect();
  }

  private NodeId node(Tag tag) {
    return new NodeId(namespace, tag.id());
  }

  private DataValue read(Tag tag) throws Exception {
    return client.readValue(0, TimestampsToReturn.Both, node(tag));
  }

  private StatusCode write(Tag tag, Object value) throws Exception {
    return client
        .writeValues(List.of(node(tag)), List.of(DataValue.valueOnly(new Variant(value))))
        .getFirst();
  }

  /** Values received for each tag, oldest first. */
  private Map<Tag, List<DataValue>> subscribe(Tag... tags) throws Exception {
    var received = new ConcurrentHashMap<Tag, List<DataValue>>();
    var subscription = new OpcUaSubscription(client);
    subscription.setPublishingInterval(100.0);
    subscription.create();
    for (Tag tag : tags) {
      received.put(tag, new CopyOnWriteArrayList<>());
      var item = OpcUaMonitoredItem.newDataItem(node(tag));
      item.setSamplingInterval(50.0);
      item.setDataValueListener((i, value) -> received.get(tag).add(value));
      subscription.addMonitoredItem(item);
    }
    subscription.synchronizeMonitoredItems();
    return received;
  }

  private static DataValue last(List<DataValue> values) {
    return values.isEmpty() ? null : values.getLast();
  }

  private static boolean isLast(List<DataValue> values, Object expected) {
    DataValue last = last(values);
    return last != null && expected.equals(last.value().value());
  }

  @Test
  void everyTagIsReadableWithItsTypeQualityAndTimestamps() throws Exception {
    List<NodeId> nodes = Arrays.stream(Tag.values()).map(this::node).toList();
    List<DataValue> values = client.readValues(0, TimestampsToReturn.Both, nodes);
    for (int i = 0; i < nodes.size(); i++) {
      Tag tag = Tag.values()[i];
      DataValue value = values.get(i);
      assertThat(tag.type().accepts(value.value().value())).as(tag.id()).isTrue();
      assertThat(value.statusCode().isGood()).as(tag.id()).isTrue();
      assertThat(value.sourceTime()).isNotNull();
      assertThat(value.serverTime()).isNotNull();
    }
  }

  @Test
  void theTreeCanBeBrowsedFromTheObjectsFolder() throws Exception {
    var plant = client.getAddressSpace().getNode(new NodeId(namespace, "PumpStation1"));
    assertThat(client.getAddressSpace().browseNodes(plant))
        .extracting(n -> n.getBrowseName().name())
        .containsExactlyInAnyOrder(
            "Tank", "Pump1", "Pump2", "Inflow", "Outflow", "Pressure", "AutoMode");
  }

  @Test
  void subscriptionFollowsThePlant() throws Exception {
    List<DataValue> levels = subscribe(Tag.TANK_LEVEL).get(Tag.TANK_LEVEL);
    await().until(() -> levels.stream().map(v -> v.value().value()).distinct().count() >= 5);
    assertThat(levels).allMatch(v -> v.statusCode().isGood());
  }

  @Test
  void writingACommandStartsAndStopsThePump() throws Exception {
    assertThat(write(Tag.AUTO_MODE, false).isGood()).isTrue();
    var received = subscribe(Tag.PUMP1_RUNNING);

    assertThat(write(Tag.PUMP1_COMMAND, true).isGood()).isTrue();
    assertThat(read(Tag.PUMP1_COMMAND).value().value()).isEqualTo(true);
    await().until(() -> isLast(received.get(Tag.PUMP1_RUNNING), true));
    await().until(() -> (Double) read(Tag.OUTFLOW).value().value() > 10);

    assertThat(write(Tag.PUMP1_COMMAND, false).isGood()).isTrue();
    await().until(() -> isLast(received.get(Tag.PUMP1_RUNNING), false));
  }

  @Test
  void invalidWritesAreRejected() throws Exception {
    assertThat(write(Tag.TANK_LEVEL, 10.0).value()).isEqualTo(StatusCodes.Bad_NotWritable);
    assertThat(write(Tag.PUMP1_COMMAND, 1).value()).isEqualTo(StatusCodes.Bad_TypeMismatch);
    assertThat(write(Tag.PUMP1_COMMAND, null).value()).isEqualTo(StatusCodes.Bad_TypeMismatch);
    assertThat(read(Tag.PUMP1_COMMAND).value().value()).isEqualTo(false);
  }

  @Test
  void badQualityReachesReadersAndSubscribersAndGoesAway() throws Exception {
    var received = subscribe(Tag.PRESSURE);
    List<DataValue> pressures = received.get(Tag.PRESSURE);
    await().until(() -> last(pressures) != null && last(pressures).statusCode().isGood());

    String fault = addFault("{\"type\":\"BAD_QUALITY\",\"target\":\"PumpStation1.Pressure\"}");
    assertThat(read(Tag.PRESSURE).statusCode()).isEqualTo(StatusCode.BAD);
    assertThat(read(Tag.PRESSURE).value().value()).isNull();
    assertThat(read(Tag.TANK_LEVEL).statusCode().isGood()).isTrue();
    await().until(() -> last(pressures).statusCode().isBad());

    removeFault(fault);
    await().until(() -> last(pressures).statusCode().isGood());
  }

  @Test
  void delayedValuesKeepTheirSourceTimestamp() throws Exception {
    addFault(
        """
        {"type":"DELAY","target":"PumpStation1.Tank.Level","parameters":{"delayMs":500}}""");
    await()
        .untilAsserted(
            () -> {
              DataValue value = read(Tag.TANK_LEVEL);
              long age =
                  value.serverTime().getJavaTime() - value.sourceTime().getJavaTime();
              assertThat(age).isBetween(500L, 1500L);
            });
  }

  @Test
  void aReplayReachesSubscribersAndRefusesWrites() throws Exception {
    String recording =
        recordWithFault("{\"type\":\"BAD_QUALITY\",\"target\":\"PumpStation1.Pressure\"}");
    List<DataValue> pressures = subscribe(Tag.PRESSURE).get(Tag.PRESSURE);
    await().until(() -> last(pressures) != null && last(pressures).statusCode().isGood());

    startSlowReplay(recording);
    await().until(() -> last(pressures).statusCode().isBad());
    assertThat(write(Tag.PUMP1_COMMAND, true).value()).isEqualTo(StatusCodes.Bad_InvalidState);

    stopReplay();
    await().until(() -> last(pressures).statusCode().isGood());
    assertThat(write(Tag.PUMP1_COMMAND, true).isGood()).isTrue();
  }

  @Test
  void connectionDropCutsTheClientWhichThenResumesItsSubscription() throws Exception {
    List<DataValue> levels = subscribe(Tag.TANK_LEVEL).get(Tag.TANK_LEVEL);
    await().until(() -> !levels.isEmpty());

    String fault = addFault("{\"type\":\"CONNECTION_DROP\",\"target\":\"OPCUA\"}");
    await().until(() -> linkStatus("OPCUA").equals("DOWN"));
    assertThat(linkStatus("MODBUS")).isEqualTo("UP");
    assertRefused(OPCUA_PORT);
    int beforeRecovery = levels.size();

    removeFault(fault);
    await().until(() -> linkStatus("OPCUA").equals("UP"));
    await().until(() -> levels.size() > beforeRecovery + 3);
    await().ignoreExceptions().until(() -> read(Tag.TANK_LEVEL).statusCode().isGood());
  }

  private String linkStatus(String protocol) {
    return http("GET", "/api/state", null).body().path("links").path(protocol).asString();
  }
}
