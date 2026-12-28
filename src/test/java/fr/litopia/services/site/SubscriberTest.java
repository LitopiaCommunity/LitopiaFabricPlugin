package fr.litopia.services.site;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

class SubscriberTest {

	@Test
	void keepsTheEventOnASingleDataLine() {
		JsonObject data = new JsonObject();
		data.addProperty("name", "a\nb é <");

		assertEquals("event: essai\ndata: {\"name\":\"a\\nb é <\"}\n\n", SseFormat.event("essai", data));
	}

	@Test
	void isCutWhenTooSlow() {
		Subscriber subscriber = new Subscriber(2, Duration.ofMinutes(1));

		assertTrue(subscriber.offer("a"));
		assertTrue(subscriber.offer("b"));
		assertFalse(subscriber.offer("c"));
		assertFalse(subscriber.isOpen());
	}

	@Test
	void pingsEvenBetweenRegularMessages() throws Exception {
		Subscriber subscriber = new Subscriber(1000, Duration.ofMillis(100));
		ByteArrayOutputStream output = new ByteArrayOutputStream();

		Thread producer = Thread.startVirtualThread(() -> {
			for (int i = 0; i < 25; i++) {
				subscriber.offer("m");
				sleep(20);
			}

			subscriber.finish();
		});
		subscriber.writeTo(output);
		producer.join();

		String text = output.toString(StandardCharsets.UTF_8);
		assertEquals(25, text.replace(SseFormat.PING, "").length());
		assertTrue(text.contains(SseFormat.PING));
	}

	@Test
	void cuttingStopsTheWriter() throws Exception {
		Subscriber subscriber = new Subscriber(10, Duration.ofMinutes(1));
		Thread cutter = Thread.startVirtualThread(() -> {
			sleep(100);
			subscriber.cut();
		});

		assertThrows(InterruptedException.class, () -> subscriber.writeTo(new ByteArrayOutputStream()));
		cutter.join();
		assertFalse(subscriber.offer("a"));
	}

	private static void sleep(long milliseconds) {
		try {
			Thread.sleep(milliseconds);
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
		}
	}
}
