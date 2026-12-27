package com.bencodez.simpleapi.tests.servercomm.mqtt;

import com.bencodez.simpleapi.servercomm.mqtt.MqttServerComm;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Loopback broker restart regression. Run with -Dsimpleapi.mqtt.broker=/path/to/mosquitto (2.x or later). */
class MqttServerCommRecoveryTest {
	@TempDir Path directory;

	@Test
	void brokerRestartRestoresBidirectionalSubscriptions() throws Exception {
		String executable = System.getProperty("simpleapi.mqtt.broker");
		Assumptions.assumeTrue(executable != null && !executable.isBlank(), "ephemeral mosquitto not configured");
		requireLoopbackBrokerVersion(executable);
		int port = freePort();
		Process broker = startBroker(executable, port);
		try {
			awaitPort(broker, port, Duration.ofSeconds(5));
			try (MqttServerComm first = new MqttServerComm("recovery-first", "tcp://127.0.0.1:" + port, null, null);
					MqttServerComm second = new MqttServerComm("recovery-second", "tcp://127.0.0.1:" + port, null, null)) {
				CountDownLatch firstReceived = new CountDownLatch(1);
				CountDownLatch secondReceived = new CountDownLatch(1);
				CountDownLatch firstAfter = new CountDownLatch(1);
				CountDownLatch secondAfter = new CountDownLatch(1);
				first.subscribe("recovery/second", 1, (topic, message) -> {
					String payload = new String(message.getPayload(), StandardCharsets.UTF_8);
					if ("after".equals(payload)) firstAfter.countDown();
					else if ("before".equals(payload)) firstReceived.countDown();
				});
				second.subscribe("recovery/first", 1, (topic, message) -> {
					String payload = new String(message.getPayload(), StandardCharsets.UTF_8);
					if ("after".equals(payload)) secondAfter.countDown();
					else if ("before".equals(payload)) secondReceived.countDown();
				});
				awaitExchange(first, second, "before", firstReceived, secondReceived, Duration.ofSeconds(5));
				broker.destroy();
				assertTrue(broker.waitFor(5, TimeUnit.SECONDS));
				awaitDisconnected(first, Duration.ofSeconds(5));
				awaitDisconnected(second, Duration.ofSeconds(5));
				broker = startBroker(executable, port);
				awaitPort(broker, port, Duration.ofSeconds(5));
				awaitConnected(first, Duration.ofSeconds(10));
				awaitConnected(second, Duration.ofSeconds(10));
				awaitExchange(first, second, "after", firstAfter, secondAfter, Duration.ofSeconds(10));
			}
		} finally {
			if (broker.isAlive()) {
				broker.destroyForcibly();
				assertTrue(broker.waitFor(5, TimeUnit.SECONDS), "MQTT broker did not exit");
			}
		}
	}

	// Mosquitto 2+ binds the command-line listener to loopback only without a config file.
	// Verify the version first: older Mosquitto versions bind all interfaces in this mode.
	private void requireLoopbackBrokerVersion(String executable) throws Exception {
		Path outputFile = directory.resolve("mosquitto-version.log");
		Process version = new ProcessBuilder(executable, "-h").redirectErrorStream(true)
				.redirectOutput(outputFile.toFile()).start();
		try {
			assertTrue(version.waitFor(5, TimeUnit.SECONDS), "MQTT broker version command did not finish");
			Matcher match = Pattern.compile("(?m)^mosquitto version (\\d+)\\.").matcher(Files.readString(outputFile));
			assertTrue(match.find() && Integer.parseInt(match.group(1)) >= 2,
					"MQTT recovery test requires Mosquitto 2 or later for loopback-only operation");
		} finally {
			if (version.isAlive()) {
				version.destroyForcibly();
				assertTrue(version.waitFor(5, TimeUnit.SECONDS), "MQTT broker version command did not exit");
			}
		}
	}

	private Process startBroker(String executable, int port) throws IOException {
		return new ProcessBuilder(executable, "-p", Integer.toString(port))
				.redirectErrorStream(true)
				.redirectOutput(ProcessBuilder.Redirect.appendTo(directory.resolve("mosquitto.log").toFile()))
				.start();
	}

	// SUBACK is asynchronous. Repeated non-retained messages exercise delivery to the other
	// connected client without depending on a retained message or a fixed subscription delay.
	private static void awaitExchange(MqttServerComm first, MqttServerComm second, String payload,
			CountDownLatch firstReceived, CountDownLatch secondReceived, Duration timeout) throws Exception {
		long deadline = System.nanoTime() + timeout.toNanos();
		while ((firstReceived.getCount() != 0 || secondReceived.getCount() != 0)
				&& System.nanoTime() < deadline) {
			if (secondReceived.getCount() != 0) first.publish("recovery/first", payload, 1, false);
			if (firstReceived.getCount() != 0) second.publish("recovery/second", payload, 1, false);
			firstReceived.await(100, TimeUnit.MILLISECONDS);
			secondReceived.await(100, TimeUnit.MILLISECONDS);
		}
		assertTrue(firstReceived.getCount() == 0, "First client did not receive " + payload + " from second");
		assertTrue(secondReceived.getCount() == 0, "Second client did not receive " + payload + " from first");
	}

	private static void awaitDisconnected(MqttServerComm client, Duration timeout) throws InterruptedException {
		long deadline = System.nanoTime() + timeout.toNanos();
		while (client.isConnected() && System.nanoTime() < deadline) Thread.sleep(25);
		assertTrue(!client.isConnected(), "MQTT disconnect was not observed");
	}

	private static void awaitConnected(MqttServerComm client, Duration timeout) throws InterruptedException {
		long deadline = System.nanoTime() + timeout.toNanos();
		while (!client.isConnected() && System.nanoTime() < deadline) Thread.sleep(25);
		assertTrue(client.isConnected(), "MQTT client did not reconnect");
	}

	private static int freePort() throws IOException {
		try (ServerSocket socket = new ServerSocket(0)) { return socket.getLocalPort(); }
	}

	private void awaitPort(Process broker, int port, Duration timeout) throws Exception {
		long deadline = System.nanoTime() + timeout.toNanos();
		while (System.nanoTime() < deadline) {
			if (!broker.isAlive()) {
				throw new IOException("MQTT broker exited with status " + broker.exitValue() + ": " + brokerOutput());
			}
			try (java.net.Socket socket = new java.net.Socket("127.0.0.1", port)) { return; }
			catch (IOException ignored) { Thread.sleep(25); }
		}
		throw new IOException("broker did not open loopback port " + port + ": " + brokerOutput());
	}

	private String brokerOutput() throws IOException {
		Path log = directory.resolve("mosquitto.log");
		if (!Files.exists(log)) return "no broker output";
		String output = Files.readString(log);
		return output.substring(Math.max(0, output.length() - 4096));
	}
}
