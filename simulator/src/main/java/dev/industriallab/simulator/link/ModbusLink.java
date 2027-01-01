package dev.industriallab.simulator.link;

import com.digitalpetri.modbus.server.ModbusTcpServer;
import com.digitalpetri.modbus.tcp.server.NettyTcpServerTransport;
import dev.industriallab.simulator.Protocol;
import dev.industriallab.simulator.engine.SimulationEngine;

/** Modbus TCP server. */
final class ModbusLink implements PlantLink {

  private final ModbusTcpServer server;
  private volatile boolean open;

  ModbusLink(SimulationEngine engine, String bindAddress, int port) {
    var transport =
        NettyTcpServerTransport.create(
            config ->
                config
                    .setBindAddress(bindAddress)
                    .setPort(port)
                    // A connection accepted while the link was going down.
                    .setPipelineCustomizer(
                        pipeline -> {
                          if (!open) {
                            pipeline.channel().close();
                          }
                        }));
    server = ModbusTcpServer.create(transport, new PlantModbusServices(engine));
  }

  @Override
  public Protocol protocol() {
    return Protocol.MODBUS;
  }

  @Override
  public void open() throws Exception {
    open = true;
    try {
      server.start();
    } catch (Exception e) {
      open = false;
      throw e;
    }
  }

  @Override
  public void close() throws Exception {
    open = false;
    server.stop();
  }

  @Override
  public boolean isOpen() {
    return open;
  }

  @Override
  public void shutdown() throws Exception {
    close();
  }
}
