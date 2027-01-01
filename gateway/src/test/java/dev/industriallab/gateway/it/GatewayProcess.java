package dev.industriallab.gateway.it;

import dev.industriallab.gateway.GatewayApplication;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The gateway in a process of its own, to kill it as a power cut or the system would. */
final class GatewayProcess implements AutoCloseable {

  private final Path output;
  private final Process process;

  GatewayProcess(Path output, Map<String, String> environment, List<String> arguments)
      throws IOException {
    this.output = output;
    var command = new ArrayList<String>();
    command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
    command.add("-Xmx128m");
    command.add("-XX:TieredStopAtLevel=1");
    command.add("-cp");
    command.add(System.getProperty("java.class.path"));
    command.add(GatewayApplication.class.getName());
    command.addAll(arguments);
    var builder =
        new ProcessBuilder(command)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.appendTo(output.toFile()));
    builder.environment().putAll(environment);
    process = builder.start();
  }

  String output() throws IOException {
    return Files.readString(output);
  }

  /** SIGKILL: no shutdown hook, no farewell to anybody. */
  void kill() throws InterruptedException {
    process.destroyForcibly().waitFor();
  }

  @Override
  public void close() throws InterruptedException {
    kill();
  }
}
