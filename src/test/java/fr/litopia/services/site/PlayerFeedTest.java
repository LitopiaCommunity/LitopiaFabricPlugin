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

import org.junit.jupiter.api.Test;

import fr.litopia.services.game.PlayerCount;
import fr.litopia.services.game.PlayerIdentity;

class PlayerFeedTest {

	private static final String UUID_TEXT = "0a1b2c3d-0000-4000-8000-00000000abcd";
	private static final PlayerIdentity STEVE = new PlayerIdentity(UUID.fromString(UUID_TEXT), "Steve");
	private static final String IDENTITY = "\"uuid\":\"" + UUID_TEXT + "\",\"name\":\"Steve\"";
	private static final String NOW = "2026-01-02T03:04:05Z";
	private static final int READING = 40;

	private final Clock clock = Clock.fixed(Instant.parse(NOW), ZoneOffset.UTC);
	private final PlayerFeed feed = new PlayerFeed(new GameInfo("LitopiaS9", "26.4.1"), () -> 20, clock);
	private final FakeStatistics statistics = new FakeStatistics();

	@Test
	void sendsTheWholeLifeOfAPlayer() throws Exception {
		Subscriber subscriber = subscribe();
		statistics.walkedCm = 1234;
		statistics.stoneMined = 12;

		feed.onJoin(STEVE, statistics, new PlayerCount(1, 20));
		tick(READING);
		feed.onLeave(STEVE, new PlayerCount(0, 20));

		String expected = hello("")
				+ "event: player-join\ndata: {" + IDENTITY + ",\"at\":\"" + NOW + "\",\"online\":1,\"maxPlayers\":20}\n\n"
				+ stats("join", true)
				+ live(1234, 12)
				+ stats("leave", false)
				+ "event: player-leave\ndata: {" + IDENTITY + ",\"at\":\"" + NOW + "\",\"online\":0,\"maxPlayers\":20}\n\n";
		assertEquals(expected, received(subscriber));
	}

	@Test
	void synchronizesConnectedAndDepartedPlayers() throws Exception {
		feed.onJoin(STEVE, statistics, new PlayerCount(1, 20));
		String connected = received(subscribe());
		String player = "{" + IDENTITY + ",\"joinedAt\":\"" + NOW + "\"}";
		assertEquals(hello(player) + stats("sync", true), connected);

		statistics.walkedCm = 99;
		feed.onLeave(STEVE, new PlayerCount(0, 20));
		assertEquals(hello("") + stats("sync", false), received(subscribe()));

		feed.onJoin(STEVE, statistics, new PlayerCount(1, 20));
		assertEquals(hello(player) + stats("sync", true), received(subscribe()));
	}

	@Test
	void sendsLiveTotalsOnlyWhenTheyChangeOrOnceAMinute() throws Exception {
		Subscriber subscriber = subscribe();
		feed.onJoin(STEVE, statistics, new PlayerCount(1, 20));
		String beginning = hello("")
				+ "event: player-join\ndata: {" + IDENTITY + ",\"at\":\"" + NOW + "\",\"online\":1,\"maxPlayers\":20}\n\n"
				+ stats("join", true);

		tick(READING * 30);
		statistics.stoneMined = 1;
		tick(READING);
		tick(READING * 29);
		String beforeReminder = live(0, 0) + live(0, 1);
		tick(READING);

		assertEquals(beginning + beforeReminder + live(0, 1), received(subscriber));
	}

	@Test
	void readsNothingWhileNobodyListens() {
		feed.onJoin(STEVE, statistics, new PlayerCount(1, 20));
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

	private static String hello(String players) {
		return "event: hello\ndata: {\"protocol\":1,\"world\":\"LitopiaS9\",\"minecraftVersion\":\"26.4.1\","
				+ "\"maxPlayers\":20,\"players\":[" + players + "]}\n\n";
	}

	private String stats(String reason, boolean online) {
		return "event: player-stats\ndata: {" + IDENTITY + ",\"reason\":\"" + reason + "\",\"online\":" + online
				+ ",\"at\":\"" + NOW + "\",\"world\":\"LitopiaS9\",\"stats\":{"
				+ "\"minecraft:custom\":{\"minecraft:walk_one_cm\":" + statistics.walkedCm + "},"
				+ "\"minecraft:mined\":{\"minecraft:stone\":" + statistics.stoneMined + "}}}\n\n";
	}

	private static String live(int distanceCm, int blocksMined) {
		return "event: player-live\ndata: {\"uuid\":\"" + UUID_TEXT + "\",\"at\":\"" + NOW + "\",\"distanceCm\":"
				+ distanceCm + ",\"blocksMined\":" + blocksMined + ",\"playTimeTicks\":100}\n\n";
	}
}
