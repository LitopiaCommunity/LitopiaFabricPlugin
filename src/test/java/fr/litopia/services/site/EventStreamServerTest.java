package fr.litopia.services.site;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import fr.litopia.services.config.SiteSettings;
import fr.litopia.services.game.PlayerCount;
import fr.litopia.services.game.PlayerIdentity;
import fr.litopia.services.game.PlayerVitals;
import fr.litopia.services.game.Vitals;

/** Vrai serveur HTTP local ; un fil unique joue le rôle du fil du serveur de jeu. */
class EventStreamServerTest {

	private static final String TOKEN = "jeton-d-essai";
	private static final PlayerIdentity STEVE = new PlayerIdentity(UUID.randomUUID(), "Steve");
	private static final PlayerCount COUNT = new PlayerCount(1, 20);
	private static final PlayerVitals HEALTHY = () -> new Vitals(20, 20, 0);

	private final ExecutorService gameThread = Executors.newSingleThreadExecutor();
	private final HttpClient client = HttpClient.newHttpClient();
	private SiteLink link;

	@BeforeEach
	void start() throws Exception {
		SiteSettings settings = new SiteSettings(true, "127.0.0.1", 0, TOKEN);
		link = new SiteLink(settings, new GameInfo("LitopiaS9", "26.4.1"), () -> 20, gameThread);
		link.start();
	}

	@AfterEach
	void stop() throws Exception {
		onGameThread(link::stop);
		gameThread.shutdown();
		client.shutdownNow();
	}

	@Test
	void refusesAMissingOrWrongToken() throws Exception {
		assertEquals(401, status(request("/events")));
		assertEquals(401, status(request("/events").header("Authorization", "Bearer faux")));
		assertEquals(401, status(request("/events").header("Authorization", "Bearer ")));
		assertEquals(401, status(request("/events").header("Authorization", TOKEN)));
		assertEquals(401, status(request("/events").header("Authorization", "Basic " + TOKEN)));
		assertEquals(401, status(request("/events?token=" + TOKEN)));
	}

	@Test
	void hasASingleRoute() throws Exception {
		assertEquals(404, status(authorized("/")));
		assertEquals(404, status(authorized("/events/")));
		assertEquals(404, status(authorized("/eventsx")));
		assertEquals(405, status(authorized("/events").POST(BodyPublishers.ofString("corps"))));
		assertEquals(405, status(authorized("/events").method("HEAD", BodyPublishers.noBody())));
	}

	@Test
	void streamsEventsThenEndsCleanly() throws Exception {
		HttpResponse<InputStream> response = client.send(authorized("/events").build(), BodyHandlers.ofInputStream());
		BufferedReader reader = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8));

		assertEquals(200, response.statusCode());
		assertEquals("text/event-stream; charset=utf-8", response.headers().firstValue("Content-Type").orElseThrow());
		assertEquals("event: hello", reader.readLine());

		onGameThread(() -> link.listener().onJoin(STEVE, new FakeStatistics(), HEALTHY, COUNT));
		onGameThread(() -> link.listener().onLeave(STEVE, new PlayerCount(0, 20)));
		onGameThread(link::stop);

		String remaining = String.join("\n", reader.lines().toList());
		assertTrue(remaining.contains("event: player-join"));
		assertTrue(remaining.contains("event: player-leave"));
	}

	@Test
	void freesThePortWhenStopped() throws Exception {
		int port = link.port();
		client.send(authorized("/events").build(), BodyHandlers.ofInputStream());

		onGameThread(link::stop);

		try (ServerSocket socket = new ServerSocket(port, 1, InetAddress.getByName("127.0.0.1"))) {
			assertEquals(port, socket.getLocalPort());
		}
	}

	@Test
	void neverSlowsTheGameForASubscriberThatDoesNotRead() throws Exception {
		try (Socket socket = new Socket("127.0.0.1", link.port())) {
			String request = "GET /events HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer " + TOKEN + "\r\n\r\n";
			socket.getOutputStream().write(request.getBytes(StandardCharsets.UTF_8));
			assertEquals('H', socket.getInputStream().read());

			PlayerIdentity longName = new PlayerIdentity(UUID.randomUUID(), "x".repeat(100_000));
			assertTimeoutPreemptively(Duration.ofSeconds(10), () -> onGameThread(() -> {
				for (int i = 0; i < 2_000; i++) {
					link.listener().onJoin(longName, new FakeStatistics(), HEALTHY, COUNT);
				}
			}));

			// L'arrêt reste rapide : l'écriture bloquée a été interrompue.
			assertTimeoutPreemptively(Duration.ofSeconds(1), () -> onGameThread(link::stop));
		}
	}

	@Test
	void doesNotStartWithoutToken() {
		SiteSettings settings = new SiteSettings(true, "127.0.0.1", 0, "");
		assertThrows(IllegalArgumentException.class, () -> new EventStreamServer(settings, subscriber -> { }));
	}

	private HttpRequest.Builder request(String path) {
		URI uri = URI.create("http://127.0.0.1:" + link.port() + path);
		return HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5));
	}

	private HttpRequest.Builder authorized(String path) {
		return request(path).header("Authorization", "Bearer " + TOKEN);
	}

	private int status(HttpRequest.Builder request) throws Exception {
		return client.send(request.build(), BodyHandlers.discarding()).statusCode();
	}

	private void onGameThread(Runnable task) throws Exception {
		gameThread.submit(task).get(15, TimeUnit.SECONDS);
	}
}
