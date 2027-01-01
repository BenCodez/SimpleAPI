package com.bencodez.simpleapi.tests.servercomm.http;

import static org.junit.jupiter.api.Assertions.*;

import com.bencodez.simpleapi.servercomm.http.HttpInboundRecovery;
import com.bencodez.simpleapi.servercomm.http.HttpInboundRecovery.Resolution;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HttpInboundRecoveryTest {
	@TempDir Path root;

	@Test
	void onlyProvenRunningDeliveriesChange() throws IOException {
		String retry = UUID.randomUUID().toString();
		String done = UUID.randomUUID().toString();
		String unknown = UUID.randomUUID().toString();
		String reserved = UUID.randomUUID().toString();
		var journal = new HttpInboundStoreAccess(root);
		try {
			journal.reserve(reserved);
			for (String id : Set.of(retry, done, unknown)) {
				journal.reserve(id);
				journal.markRunning(id);
			}
		} finally {
			journal.seal();
		}

		assertThrows(IOException.class, () -> HttpInboundRecovery.recover(root, ids -> {
			throw new IOException("evidence unavailable");
		}));
		assertThrows(IOException.class, () -> HttpInboundRecovery.recover(root,
				ids -> Map.of(reserved, Resolution.REDELIVER, done, Resolution.COMPLETED)));
		HttpInboundRecovery.recover(root, ids -> {
			assertEquals(Set.of(retry, done, unknown), ids);
			assertThrows(UnsupportedOperationException.class, ids::clear);
			assertThrows(IOException.class, () -> HttpInboundRecovery.recover(root, other -> Map.of()));
			return Map.of(retry, Resolution.REDELIVER, done, Resolution.COMPLETED);
		});

		var reopened = new HttpInboundStoreAccess(root);
		try {
			assertNull(reopened.state(retry));
			assertEquals(HttpInboundStoreAccess.State.COMPLETED, reopened.state(done));
			assertEquals(HttpInboundStoreAccess.State.RUNNING, reopened.state(unknown));
			assertEquals(HttpInboundStoreAccess.State.RESERVED, reopened.state(reserved));
		} finally {
			reopened.seal();
		}
	}

	@Test
	void emptyJournalDoesNotRequestEvidence() throws IOException {
		HttpInboundRecovery.recover(root, ids -> fail("unexpected recovery"));
	}
}
