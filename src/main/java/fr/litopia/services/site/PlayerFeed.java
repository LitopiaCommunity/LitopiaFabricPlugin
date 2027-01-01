package fr.litopia.services.site;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntSupplier;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import fr.litopia.services.game.LiveChanges;
import fr.litopia.services.game.PlayerCount;
import fr.litopia.services.game.PlayerIdentity;
import fr.litopia.services.game.PlayerListener;
import fr.litopia.services.game.PlayerStatistics;
import fr.litopia.services.game.PlayerVitals;
import fr.litopia.services.game.Vitals;

/**
 * Tient la liste des joueurs et envoie chaque évènement aux abonnés.
 *
 * <p>Tout se passe sur le fil du serveur de jeu, abonnement compris : c'est ce qui garantit qu'aucun évènement
 * n'est perdu ou doublé entre « hello » et la suite.
 */
final class PlayerFeed implements PlayerListener {

	private static final int PROTOCOL = 1;

	/** 40 ticks = 2 s. */
	private static final int TICKS_BETWEEN_READINGS = 40;

	/** 30 relevés = 1 min : un joueur immobile est tout de même envoyé une fois par minute. */
	private static final int READINGS_BETWEEN_REMINDERS = 30;

	private final GameInfo game;
	private final IntSupplier maxPlayers;
	private final Clock clock;

	private final Map<UUID, OnlinePlayer> onlinePlayers = new LinkedHashMap<>();

	/** Dernier relevé de chaque joueur reparti, déjà prêt à être envoyé à un nouvel abonné. */
	private final Map<UUID, String> departedPlayers = new LinkedHashMap<>();
	private final List<Subscriber> subscribers = new ArrayList<>();
	private int ticks;

	PlayerFeed(GameInfo game, IntSupplier maxPlayers, Clock clock) {
		this.game = game;
		this.maxPlayers = maxPlayers;
		this.clock = clock;
	}

	/** Le premier message contient tout l'état actuel, d'un seul bloc. */
	void subscribe(Subscriber subscriber) {
		StringBuilder firstMessage = new StringBuilder(SseFormat.event("hello", hello()));

		if (!subscribers.isEmpty()) {
			// Les changements suivants partiront du « sync » : les autres abonnés doivent être au même point.
			onlinePlayers.values().forEach(player -> publishChanges(player, true));
		}

		for (OnlinePlayer player : onlinePlayers.values()) {
			firstMessage.append(statsEvent(player, "sync", true));
		}

		for (String lastStats : departedPlayers.values()) {
			firstMessage.append(lastStats);
		}

		if (subscriber.offer(firstMessage.toString())) {
			subscribers.add(subscriber);
		}
	}

	/** Termine tous les flux, une fois les derniers évènements écrits. */
	void finish() {
		subscribers.forEach(Subscriber::finish);
		subscribers.clear();
	}

	@Override
	public void onJoin(PlayerIdentity identity, PlayerStatistics statistics, PlayerVitals vitals, PlayerCount count) {
		OnlinePlayer player = new OnlinePlayer(identity, statistics, vitals, clock.instant());
		onlinePlayers.put(identity.uuid(), player);
		departedPlayers.remove(identity.uuid());

		if (subscribers.isEmpty()) {
			return;
		}

		publish(SseFormat.event("player-join", movement(identity, count)));
		publish(statsEvent(player, "join", true));
	}

	@Override
	public void onLeave(PlayerIdentity identity, PlayerCount count) {
		OnlinePlayer player = onlinePlayers.remove(identity.uuid());

		if (player == null) {
			return;
		}

		// Gardé même sans abonné : le site le recevra à sa prochaine connexion.
		departedPlayers.put(identity.uuid(), statsEvent(player, "sync", false));
		publish(statsEvent(player, "leave", false));
		publish(SseFormat.event("player-leave", movement(identity, count)));
	}

	@Override
	public void onTick() {
		ticks++;

		if (ticks < TICKS_BETWEEN_READINGS) {
			return;
		}

		ticks = 0;
		subscribers.removeIf(subscriber -> !subscriber.isOpen());

		if (!subscribers.isEmpty()) {
			onlinePlayers.values().forEach(this::takeReading);
		}
	}

	private void takeReading(OnlinePlayer player) {
		player.readingsSinceLastSent++;
		boolean reminderIsDue = player.readingsSinceLastSent >= READINGS_BETWEEN_REMINDERS;

		publishChanges(player, reminderIsDue);
	}

	/** La vie remonte sans qu'aucune statistique ne change : elle suffit à déclencher un envoi. */
	private void publishChanges(OnlinePlayer player, boolean evenIfIdle) {
		Vitals vitals = player.vitals.read();
		boolean vitalsChanged = !vitals.equals(player.sentVitals);

		player.statistics.exportChanges(evenIfIdle || vitalsChanged).ifPresent(changes -> {
			player.readingsSinceLastSent = 0;
			player.sentVitals = vitals;
			publish(SseFormat.event("player-live", live(player.identity.uuid(), changes, vitals)));
		});
	}

	private void publish(String message) {
		subscribers.removeIf(subscriber -> !subscriber.offer(message));
	}

	private JsonObject hello() {
		JsonArray players = new JsonArray();

		for (OnlinePlayer player : onlinePlayers.values()) {
			JsonObject entry = identity(player.identity);
			entry.addProperty("joinedAt", player.joinedAt.toString());
			players.add(entry);
		}

		JsonObject data = new JsonObject();
		data.addProperty("protocol", PROTOCOL);
		data.addProperty("world", game.world());
		data.addProperty("minecraftVersion", game.minecraftVersion());
		data.addProperty("maxPlayers", maxPlayers.getAsInt());
		data.add("players", players);
		return data;
	}

	private JsonObject movement(PlayerIdentity player, PlayerCount count) {
		JsonObject data = identity(player);
		data.addProperty("at", now());
		data.addProperty("online", count.online());
		data.addProperty("maxPlayers", count.max());
		return data;
	}

	private String statsEvent(OnlinePlayer player, String reason, boolean online) {
		JsonObject data = identity(player.identity);
		data.addProperty("reason", reason);
		data.addProperty("online", online);
		data.addProperty("at", now());
		data.addProperty("world", game.world());

		if (online) {
			// Les autres abonnés viennent de la recevoir : voir subscribe().
			player.sentVitals = player.vitals.read();
			addVitals(data, player.sentVitals);
		}

		data.add("stats", player.statistics.exportAll());
		return SseFormat.event("player-stats", data);
	}

	private JsonObject live(UUID uuid, LiveChanges changes, Vitals vitals) {
		JsonObject data = new JsonObject();
		data.addProperty("uuid", uuid.toString());
		data.addProperty("at", now());
		data.addProperty("distanceCm", changes.distanceCm());
		data.addProperty("blocksMined", changes.blocksMined());
		data.addProperty("playTimeTicks", changes.playTimeTicks());
		addVitals(data, vitals);
		data.add("stats", changes.stats());
		return data;
	}

	private static void addVitals(JsonObject data, Vitals vitals) {
		data.addProperty("health", vitals.health());
		data.addProperty("maxHealth", vitals.maxHealth());
		data.addProperty("armor", vitals.armor());
	}

	private static JsonObject identity(PlayerIdentity player) {
		JsonObject data = new JsonObject();
		data.addProperty("uuid", player.uuid().toString());
		data.addProperty("name", player.name());
		return data;
	}

	private String now() {
		return clock.instant().toString();
	}

	private static final class OnlinePlayer {

		private final PlayerIdentity identity;
		private final PlayerStatistics statistics;
		private final PlayerVitals vitals;
		private final Instant joinedAt;
		private int readingsSinceLastSent;

		/** Vie et armure du dernier envoi, ou null avant le premier. */
		private Vitals sentVitals;

		private OnlinePlayer(PlayerIdentity identity, PlayerStatistics statistics, PlayerVitals vitals,
				Instant joinedAt) {
			this.identity = identity;
			this.statistics = statistics;
			this.vitals = vitals;
			this.joinedAt = joinedAt;
		}
	}
}
