package com.bencodez.simpleapi.tests.servercomm.sockets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.DataOutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import com.bencodez.simpleapi.servercomm.codec.JsonEnvelope;
import com.bencodez.simpleapi.servercomm.codec.JsonEnvelopeCodec;
import com.bencodez.simpleapi.servercomm.sockets.SocketServer;

class SocketServerShutdownTest {
	private static final String HOST = "127.0.0.1";

	private static final class RecordingServer extends SocketServer {
		// Static because SocketServer starts its thread before subclass fields are initialized.
		private static final List<String> LOGS = new CopyOnWriteArrayList<>();
		private static volatile CountDownLatch received = new CountDownLatch(1);

		private RecordingServer(int port) {
			super("socket-shutdown-test", HOST, port, null, false);
		}

		@Override
		public void logger(String message) {
			LOGS.add(message);
		}

		@Override
		public void onReceive(JsonEnvelope envelope) {
			received.countDown();
		}
	}

	private static int freePort() throws Exception {
		try (ServerSocket probe = new ServerSocket(0)) {
			return probe.getLocalPort();
		}
	}

	private static void reset() {
		RecordingServer.LOGS.clear();
		RecordingServer.received = new CountDownLatch(1);
	}

	private static void send(int port, String raw) throws Exception {
		try (Socket client = new Socket(HOST, port);
				DataOutputStream output = new DataOutputStream(client.getOutputStream())) {
			output.writeUTF(raw);
		}
	}

	@Test
	void closingAnIdleServerIsQuietAndReleasesThePort() throws Exception {
		for (int attempt = 0; attempt < 10; attempt++) {
			reset();
			int port = freePort();
			RecordingServer server = new RecordingServer(port);
			// A completed exchange proves the thread reached its accept loop.
			send(port, JsonEnvelopeCodec.encode(JsonEnvelope.builder("test").build()));
			assertTrue(RecordingServer.received.await(5, TimeUnit.SECONDS));

			server.close();
			server.join(5000);

			assertFalse(server.isAlive());
			assertEquals(List.of(), RecordingServer.LOGS, "an intended close must not be reported as an error");
			try (ServerSocket next = new ServerSocket()) {
				next.bind(new InetSocketAddress(HOST, port));
			}
		}
	}

	@Test
	void closingDropsAConnectionThatWasAlreadyAccepted() throws Exception {
		reset();
		int port = freePort();
		RecordingServer server = new RecordingServer(port);
		try (Socket client = new Socket(HOST, port)) {
			client.setSoTimeout(2000);
			DataOutputStream output = new DataOutputStream(client.getOutputStream());
			// Half a message keeps the server inside its read.
			output.writeByte(0);
			output.flush();
			long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
			while (!isReading(server) && System.nanoTime() < deadline) Thread.sleep(5);
			assertTrue(isReading(server), "the connection must be accepted before the close");

			server.close();
			server.join(2000);

			assertFalse(server.isAlive(), "close must not wait for the read timeout");
			assertEquals(1, RecordingServer.received.getCount());
			assertEquals(List.of(), RecordingServer.LOGS);
			try {
				assertEquals(-1, client.getInputStream().read(), "the client connection must be closed");
			} catch (java.net.SocketException reset) {
				// A reset also means that the server dropped the connection.
			}
		} finally {
			server.close();
			server.join(6000);
		}
	}

	private static boolean isReading(Thread server) {
		for (StackTraceElement frame : server.getStackTrace()) {
			if (frame.getMethodName().equals("readUTF")) return true;
		}
		return false;
	}

	@Test
	void unreadableMessageIsStillReportedAndTheServerRecovers() throws Exception {
		reset();
		int port = freePort();
		RecordingServer server = new RecordingServer(port);
		try {
			send(port, "not an envelope");
			long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
			while (RecordingServer.received.getCount() != 0 && System.nanoTime() < deadline) {
				try {
					send(port, JsonEnvelopeCodec.encode(JsonEnvelope.builder("test").build()));
				} catch (java.io.IOException rebinding) {
					// The listener is briefly closed while it restarts.
				}
				RecordingServer.received.await(50, TimeUnit.MILLISECONDS);
			}
			assertEquals(0, RecordingServer.received.getCount(), "the server must keep receiving after a bad message");
			assertTrue(RecordingServer.LOGS.stream()
					.anyMatch(line -> line.startsWith("Error occurred while receiving socket message")));
		} finally {
			server.close();
			server.join(5000);
		}
		assertFalse(server.isAlive());
	}

	@Test
	void manyBadMessagesNeverCloseTheListener() throws Exception {
		reset();
		int port = freePort();
		RecordingServer server = new RecordingServer(port);
		try {
			// More than the restart limit. Every connect must succeed, so the listener is never rebound either.
			for (int i = 0; i < 20; i++) {
				send(port, "not an envelope");
			}
			send(port, JsonEnvelopeCodec.encode(JsonEnvelope.builder("test").build()));

			assertTrue(RecordingServer.received.await(10, TimeUnit.SECONDS), "a good message must still arrive");
			assertTrue(server.isAlive());
			assertEquals(20, RecordingServer.LOGS.size(), "every bad message is reported once: " + RecordingServer.LOGS);
		} finally {
			server.close();
			server.join(5000);
		}
		assertFalse(server.isAlive());
	}
}
