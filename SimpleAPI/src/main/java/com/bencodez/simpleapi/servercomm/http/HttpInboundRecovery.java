package com.bencodez.simpleapi.servercomm.http;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Application evidence for interrupted HTTP backend callbacks. */
@FunctionalInterface
public interface HttpInboundRecovery {
	enum Resolution {
		/** Permit normal redelivery only when replay is safe. No acknowledgment is sent. */
		REDELIVER,
		/** Durable evidence proves the effect happened. Acknowledge on retry without invoking the callback. */
		COMPLETED
	}

	/**
	 * Called under the journal writer lock with an immutable, nonempty set of running IDs.
	 * Omit any ID whose outcome is unknown. Do not start the connector inside this callback.
	 */
	Map<String, Resolution> resolve(Set<String> running) throws IOException;

	/**
	 * Reconcile the backend journal before opening the connector. Only running deliveries
	 * can be resolved. Each change is durable independently, so evidence must survive retries.
	 */
	static void recover(Path credentialDirectory, HttpInboundRecovery recovery) throws IOException {
		var journal = new HttpInboundDeliveryStore(credentialDirectory);
		try {
			var running = new HashSet<String>();
			journal.snapshot().forEach((id, state) -> {
				if (state == HttpInboundDeliveryStore.State.RUNNING) running.add(id);
			});
			if (running.isEmpty()) return;

			var decisions = Map.copyOf(recovery.resolve(Set.copyOf(running)));
			if (!running.containsAll(decisions.keySet())) {
				throw new IOException("Recovery may only resolve running HTTP deliveries");
			}
			for (var decision : decisions.entrySet()) {
				switch (decision.getValue()) {
				case REDELIVER -> journal.remove(decision.getKey());
				case COMPLETED -> journal.markCompleted(decision.getKey());
				}
			}
		} finally {
			journal.seal();
		}
	}
}
