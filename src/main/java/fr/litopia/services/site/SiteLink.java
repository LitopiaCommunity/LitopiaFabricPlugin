package fr.litopia.services.site;

import java.io.IOException;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.concurrent.Executor;
import java.util.function.IntSupplier;

import fr.litopia.services.config.SiteSettings;
import fr.litopia.services.game.PlayerListener;

/** Le flux d'évènements destiné au site : la liste des joueurs d'un côté, le serveur HTTP de l'autre. */
public final class SiteLink {

	private final PlayerFeed feed;
	private final EventStreamServer server;

	/**
	 * @param gameThread exécute une tâche sur le fil du serveur de jeu
	 * @throws IOException si le port est déjà pris
	 */
	public SiteLink(SiteSettings settings, GameInfo game, IntSupplier maxPlayers, Executor gameThread)
			throws IOException {
		this.feed = new PlayerFeed(game, maxPlayers, Clock.tickMillis(ZoneOffset.UTC));
		this.server = new EventStreamServer(settings, subscriber -> {
			gameThread.execute(() -> feed.subscribe(subscriber));
		});
	}

	public PlayerListener listener() {
		return feed;
	}

	public void start() {
		server.start();
	}

	/** Port réellement ouvert : utile quand la configuration demande le port 0. */
	public int port() {
		return server.port();
	}

	/** À appeler sur le fil du serveur de jeu, après le départ des joueurs. */
	public void stop() {
		feed.finish();
		server.stop();
	}
}
