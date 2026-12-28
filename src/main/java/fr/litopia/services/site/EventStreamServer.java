package fr.litopia.services.site;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import fr.litopia.services.config.SiteSettings;

/** Serveur HTTP d'une seule route : GET /events, protégée par le jeton du site. */
final class EventStreamServer {

	private static final String PATH = "/events";
	private static final String TOKEN_PREFIX = "Bearer ";
	private static final Duration PING_INTERVAL = Duration.ofSeconds(15);
	private static final Duration LAST_MESSAGES_TIMEOUT = Duration.ofSeconds(2);

	/** Un abonné en retard de plus de messages que cela est coupé. */
	private static final int QUEUE_CAPACITY = 512;

	private static final int OK = 200;
	private static final int UNAUTHORIZED = 401;
	private static final int NOT_FOUND = 404;
	private static final int METHOD_NOT_ALLOWED = 405;
	private static final int NO_BODY = -1;

	private final byte[] expectedTokenHash;
	private final Consumer<Subscriber> onSubscribe;
	private final ExecutorService connections = Executors.newVirtualThreadPerTaskExecutor();
	private final Set<Thread> activeStreams = ConcurrentHashMap.newKeySet();
	private final HttpServer server;

	/** @param onSubscribe reçoit chaque nouvel abonné, sur le fil de sa connexion */
	EventStreamServer(SiteSettings settings, Consumer<Subscriber> onSubscribe) throws IOException {
		if (settings.token().isEmpty()) {
			throw new IllegalArgumentException("Le flux ne démarre pas sans jeton");
		}

		this.expectedTokenHash = hash(settings.token());
		this.onSubscribe = onSubscribe;
		this.server = HttpServer.create(new InetSocketAddress(settings.bindAddress(), settings.port()), 0);
		server.setExecutor(connections);
		server.createContext("/", this::handle);
	}

	void start() {
		// Le fil interne du serveur HTTP hérite du type de celui qui le lance : un fil « daemon » ne retient
		// pas la fermeture de Java si le serveur de jeu s'arrête sur une erreur.
		Thread starter = Thread.ofPlatform().daemon().name("litopia-site").start(server::start);

		try {
			starter.join();
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
		}
	}

	int port() {
		return server.getAddress().getPort();
	}

	/** À appeler une fois les flux terminés : laisse partir leurs derniers messages, puis libère le port. */
	void stop() {
		long deadline = System.nanoTime() + LAST_MESSAGES_TIMEOUT.toNanos();

		try {
			for (Thread stream : activeStreams) {
				Duration remaining = Duration.ofNanos(Math.max(1, deadline - System.nanoTime()));
				stream.join(remaining);
			}
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
		}

		server.stop(0);
		connections.shutdownNow();
	}

	private void handle(HttpExchange exchange) throws IOException {
		try (exchange) {
			int status = check(exchange);

			if (status == OK) {
				stream(exchange);
			} else {
				exchange.sendResponseHeaders(status, NO_BODY);
			}
		}
	}

	private int check(HttpExchange exchange) {
		if (!PATH.equals(exchange.getRequestURI().getPath())) {
			return NOT_FOUND;
		}

		if (!"GET".equals(exchange.getRequestMethod())) {
			exchange.getResponseHeaders().set("Allow", "GET");
			return METHOD_NOT_ALLOWED;
		}

		return isAuthorized(exchange) ? OK : UNAUTHORIZED;
	}

	/** Compare les empreintes en temps constant : ni la valeur ni la longueur du jeton ne se devinent. */
	private boolean isAuthorized(HttpExchange exchange) {
		String header = exchange.getRequestHeaders().getFirst("Authorization");

		if (header == null || !header.regionMatches(true, 0, TOKEN_PREFIX, 0, TOKEN_PREFIX.length())) {
			return false;
		}

		String token = header.substring(TOKEN_PREFIX.length()).strip();
		return MessageDigest.isEqual(expectedTokenHash, hash(token));
	}

	private void stream(HttpExchange exchange) throws IOException {
		exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
		exchange.getResponseHeaders().set("Cache-Control", "no-cache, no-transform");
		exchange.sendResponseHeaders(OK, 0);
		activeStreams.add(Thread.currentThread());

		try {
			Subscriber subscriber = new Subscriber(QUEUE_CAPACITY, PING_INTERVAL);
			onSubscribe.accept(subscriber);
			subscriber.writeTo(exchange.getResponseBody());
		} catch (InterruptedException | RejectedExecutionException exception) {
			// Abonné coupé, ou serveur de jeu en cours d'arrêt : la connexion se ferme.
		} finally {
			activeStreams.remove(Thread.currentThread());
		}
	}

	private static byte[] hash(String token) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
		} catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException(exception);
		}
	}
}
