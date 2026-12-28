package fr.litopia.services.gametest;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** Vrai client HTTP du flux, comme le fera le site. */
final class EventSubscriber {

	record Event(String name, JsonObject data) {
	}

	final List<Event> events = new CopyOnWriteArrayList<>();
	volatile String failure;
	volatile boolean endedCleanly;
	private final Thread reader;

	EventSubscriber(int port, String token) {
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/events"))
				.header("Authorization", "Bearer " + token)
				.build();
		reader = Thread.ofVirtual().start(() -> read(request));
	}

	Event event(int index) {
		return index < events.size() ? events.get(index) : null;
	}

	void awaitEnd() throws InterruptedException {
		reader.join(5_000);
	}

	private void read(HttpRequest request) {
		try {
			HttpResponse<InputStream> response = HttpClient.newHttpClient().send(request, BodyHandlers.ofInputStream());
			BufferedReader lines = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8));
			String name = null;

			for (String line = lines.readLine(); line != null; line = lines.readLine()) {
				if (line.startsWith("event: ")) {
					name = line.substring("event: ".length());
				} else if (line.startsWith("data: ")) {
					String json = line.substring("data: ".length());
					events.add(new Event(name, JsonParser.parseString(json).getAsJsonObject()));
				}
			}

			endedCleanly = true;
		} catch (IOException | InterruptedException exception) {
			failure = exception.toString();
		}
	}
}
