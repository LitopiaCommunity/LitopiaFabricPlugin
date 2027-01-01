package fr.litopia.services.site;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import fr.litopia.services.game.PlayerCount;
import fr.litopia.services.game.PlayerIdentity;
import fr.litopia.services.game.Vitals;

class PlayerFeedTest {

	private static final String UUID_TEXT = "0a1b2c3d-0000-4000-8000-00000000abcd";
	private static final PlayerIdentity STEVE = new PlayerIdentity(UUID.fromString(UUID_TEXT), "Steve");
	private static final String IDENTITY = "\"uuid\":\"" + UUID_TEXT + "\",\"name\":\"Steve\"";
	private static final String NOW = "2026-01-02T03:04:05Z";
	private static final int READING = 40;

	private final Clock clock = Clock.fixed(Instant.parse(NOW), ZoneOffset.UTC);
	private final PlayerFeed feed = new PlayerFeed(new GameInfo("LitopiaS9", "26.4.1"), () -> 20, clock);
	private final FakeStatistics statistics = new FakeStatistics();
	private Vitals vitals = new Vitals(20, 20, 0);

	@Test
	void sendsTheWholeLifeOfAPlayer() throws Exception {
		Subscriber subscriber = subscribe();
		statistics.walkedCm = 1234;
		statistics.stoneMined = 12;

		feed.onJoin(STEVE, statistics, () -> vitals, new PlayerCount(1, 20));
		String joined = stats("join", true);
		statistics.walkedCm = 1300;
		tick(READING);
		feed.onLeave(STEVE, new PlayerCount(0, 20));

		String expected = hello("")
				+ "event: player-join\ndata: {" + IDENTITY + ",\"at\":\"" + NOW + "\",\"online\":1,\"maxPlayers\":20}\n\n"
				+ joined
				+ live(1300, 12, "\"minecraft:custom\":{\"minecraft:walk_one_cm\":1300}")
				+ stats("leave", false)
				+ "event: player-leave\ndata: {" + IDENTITY + ",\"at\":\"" + NOW + "\",\"online\":0,\"maxPlayers\":20}\n\n";
		assertEquals(expected, received(subscriber));
	}

	@Test
	void synchronizesConnectedAndDepartedPlayers() throws Exception {
		feed.onJoin(STEVE, statistics, () -> vitals, new PlayerCount(1, 20));
		String connected = received(subscribe());
		String player = "{" + IDENTITY + ",\"joinedAt\":\"" + NOW + "\"}";
		assertEquals(hello(player) + stats("sync", true), connected);

		statistics.walkedCm = 99;
		feed.onLeave(STEVE, new PlayerCount(0, 20));
		assertEquals(hello("") + stats("sync", false), received(subscribe()));

		feed.onJoin(STEVE, statistics, () -> vitals, new PlayerCount(1, 20));
		assertEquals(hello(player) + stats("sync", true), received(subscribe()));
	}

	@Test
	void sendsOnlyWhatChangedAndDurationsOnceAMinute() throws Exception {
		Subscriber subscriber = subscribe();
		feed.onJoin(STEVE, statistics, () -> vitals, new PlayerCount(1, 20));
		String beginning = hello("")
				+ "event: player-join\ndata: {" + IDENTITY + ",\"at\":\"" + NOW + "\",\"online\":1,\"maxPlayers\":20}\n\n"
				+ stats("join", true);

		statistics.playTimeTicks = 140;
		tick(READING * 29);
		statistics.stoneMined = 1;
		tick(READING);
		String beforeReminder = live(0, 1,
				"\"minecraft:custom\":{\"minecraft:play_time\":140},\"minecraft:mined\":{\"minecraft:stone\":1}");
		statistics.playTimeTicks = 180;
		tick(READING * 30);
		String reminder = live(0, 1, "\"minecraft:custom\":{\"minecraft:play_time\":180}");

		assertEquals(beginning + beforeReminder + reminder, received(subscriber));
	}

	@Test
	void sendsHealthAndArmorAsSoonAsTheyChange() throws Exception {
		Subscriber subscriber = subscribe();
		feed.onJoin(STEVE, statistics, () -> vitals, new PlayerCount(1, 20));
		String beginning = hello("")
				+ "event: player-join\ndata: {" + IDENTITY + ",\"at\":\"" + NOW + "\",\"online\":1,\"maxPlayers\":20}\n\n"
				+ stats("join", true);

		tick(READING);
		vitals = new Vitals(13.5f, 24, 7);
		tick(READING);
		String hurt = live(0, 0, "");
		tick(READING);
		vitals = new Vitals(0, 24, 7);
		statistics.walkedCm = 10;
		tick(READING);
		String dead = live(10, 0, "\"minecraft:custom\":{\"minecraft:walk_one_cm\":10}");

		assertEquals(beginning + hurt + dead, received(subscriber));
	}

	/** Le dernier relevé d'un joueur reparti n'a ni vie ni armure : elles n'ont de sens que pendant qu'il joue. */
	@Test
	void leavesHealthAndArmorOutOnceThePlayerHasLeft() throws Exception {
		feed.onJoin(STEVE, statistics, () -> vitals, new PlayerCount(1, 20));
		feed.onLeave(STEVE, new PlayerCount(0, 20));

		assertFalse(received(subscribe()).contains("health"));
	}

	/** Une valeur qui revient à celle du relevé précédent doit être renvoyée à l'abonné arrivé entre les deux. */
	@Test
	void keepsTwoSubscribersExactWhenOneArrivesBetweenTwoReadings() throws Exception {
		Subscriber first = subscribe();
		feed.onJoin(STEVE, statistics, () -> vitals, new PlayerCount(1, 20));
		tick(READING);

		statistics.walkedCm = 100;
		statistics.stoneMined = 1;
		Subscriber second = subscribe();
		statistics.walkedCm = 0;
		tick(READING);

		assertEquals(statistics.exportAll(), rebuiltStats(received(first)));
		assertEquals(statistics.exportAll(), rebuiltStats(received(second)));
	}

	@Test
	void keepsASubscriberExactAfterATimeWithoutAny() throws Exception {
		Subscriber first = subscribe();
		feed.onJoin(STEVE, statistics, () -> vitals, new PlayerCount(1, 20));
		first.cut();
		tick(READING);

		statistics.walkedCm = 100;
		tick(READING);
		Subscriber second = subscribe();
		statistics.walkedCm = 0;
		tick(READING);

		assertEquals(statistics.exportAll(), rebuiltStats(received(second)));
	}

	@Test
	void readsNothingWhileNobodyListens() {
		feed.onJoin(STEVE, statistics, () -> vitals, new PlayerCount(1, 20));
		tick(READING * 100);
		assertEquals(0, statistics.readings);

		feed.onLeave(STEVE, new PlayerCount(0, 20));
		assertFalse(statistics.readings == 0);
	}

	@Test
	void ignoresTheDepartureOfAnUnknownPlayer() throws Exception {
		Subscriber subscriber = subscribe();
		feed.onLeave(STEVE, new PlayerCount(0, 20));
		assertEquals(hello(""), received(subscriber));
	}

	private Subscriber subscribe() {
		Subscriber subscriber = new Subscriber(100, Duration.ofMinutes(1));
		feed.subscribe(subscriber);
		return subscriber;
	}

	private void tick(int count) {
		for (int i = 0; i < count; i++) {
			feed.onTick();
		}
	}

	private static String received(Subscriber subscriber) throws Exception {
		subscriber.finish();
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		subscriber.writeTo(output);
		return output.toString(StandardCharsets.UTF_8);
	}

	/** Comme le site : chaque état complet remplace le précédent, chaque changement se pose par-dessus. */
	private static JsonObject rebuiltStats(String events) {
		JsonObject stats = new JsonObject();

		for (String event : events.split("\n\n")) {
			String json = event.substring(event.indexOf("data: ") + "data: ".length());
			JsonObject changes = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("stats");

			if (event.startsWith("event: player-stats\n")) {
				stats = changes;
			} else if (event.startsWith("event: player-live\n")) {
				merge(stats, changes);
			}
		}

		return stats;
	}

	private static void merge(JsonObject stats, JsonObject changes) {
		for (String type : changes.keySet()) {
			changes.getAsJsonObject(type).asMap().forEach(stats.getAsJsonObject(type)::add);
		}
	}

	private static String hello(String players) {
		return "event: hello\ndata: {\"protocol\":1,\"world\":\"LitopiaS9\",\"minecraftVersion\":\"26.4.1\","
				+ "\"maxPlayers\":20,\"players\":[" + players + "]}\n\n";
	}

	private String stats(String reason, boolean online) {
		return "event: player-stats\ndata: {" + IDENTITY + ",\"reason\":\"" + reason + "\",\"online\":" + online
				+ ",\"at\":\"" + NOW + "\",\"world\":\"LitopiaS9\"," + (online ? vitals() + "," : "") + "\"stats\":{"
				+ "\"minecraft:custom\":{\"minecraft:walk_one_cm\":" + statistics.walkedCm
				+ ",\"minecraft:play_time\":" + statistics.playTimeTicks + "},"
				+ "\"minecraft:mined\":{\"minecraft:stone\":" + statistics.stoneMined + "}}}\n\n";
	}

	private String live(int distanceCm, int blocksMined, String stats) {
		return "event: player-live\ndata: {\"uuid\":\"" + UUID_TEXT + "\",\"at\":\"" + NOW + "\",\"distanceCm\":"
				+ distanceCm + ",\"blocksMined\":" + blocksMined + ",\"playTimeTicks\":" + statistics.playTimeTicks
				+ "," + vitals() + ",\"stats\":{" + stats + "}}\n\n";
	}

	private String vitals() {
		return "\"health\":" + vitals.health() + ",\"maxHealth\":" + vitals.maxHealth() + ",\"armor\":" + vitals.armor();
	}
}
