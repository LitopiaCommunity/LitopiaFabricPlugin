package fr.litopia.services.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import fr.litopia.services.config.DiscordSettings;

/** Le vrai JDA face à un faux Discord local. */
class JdaDiscordConnectionTest {

	private static final int GUILDS_MESSAGES_AND_CONTENT = 1 | 1 << 9 | 1 << 15;
	private static final int DISALLOWED_INTENTS = 4014;
	private static final int ORDINARY = 0;
	private static final int PIN_NOTICE = 6;
	private static final int REPLY = 19;
	private static final UUID STEVE = UUID.fromString("0a1b2c3d-0000-4000-8000-00000000abcd");

	private final LogRecorder log = new LogRecorder();
	private final BlockingQueue<String> received = new LinkedBlockingQueue<>();
	private FakeDiscord discord;
	private JdaDiscordConnection connection;

	@BeforeEach
	void startDiscord() throws Exception {
		discord = new FakeDiscord();
	}

	@AfterEach
	void stopEverything() {
		connection.stop(Duration.ofSeconds(1));
		discord.close();
		log.close();

		assertFalse(log.text().contains(FakeDiscord.WEBHOOK_TOKEN), "adresse du webhook dans le journal");
		assertFalse(log.text().contains(FakeDiscord.BOT_TOKEN), "jeton du bot dans le journal");
	}

	@Test
	void postsAsTheBotAndAsThePlayers() throws Exception {
		connect(FakeDiscord.BOT_TOKEN);

		// Envoyés avant la fin de la connexion : ils attendent, puis partent dans l'ordre.
		connection.send(OutgoingMessage.fromBot(STEVE, "arrivée"));
		connection.send(OutgoingMessage.fromPlayer(STEVE, "Steve_", "@everyone salut"));

		assertEquals(JsonParser.parseString("""
				{"content":"arrivée","username":"Litobot","avatar_url":"https://mc-heads.net/avatar/%s/128",
				"allowed_mentions":{"parse":["users"]}}""".formatted(STEVE)), relevantPart(nextPosted()));
		assertEquals(JsonParser.parseString("""
				{"content":"@everyone salut","username":"Steve_","avatar_url":"https://mc-heads.net/avatar/%s/128",
				"allowed_mentions":{"parse":["users"]}}""".formatted(STEVE)), relevantPart(nextPosted()));
	}

	@Test
	void listensOnlyToMembersInTheConfiguredChannel() throws Exception {
		connect(FakeDiscord.BOT_TOKEN);
		waitForLog("Pont Discord allumé");

		discord.writeInChannel("101", "alex", false, ORDINARY, "autre salon");
		discord.writeInChannel(FakeDiscord.CHANNEL_ID, "robot", true, ORDINARY, "bot");
		discord.writeInChannel(FakeDiscord.CHANNEL_ID, "alex", false, PIN_NOTICE, "");
		discord.writeInChannel(FakeDiscord.CHANNEL_ID, "alex", false, ORDINARY, "salut");
		discord.writeInChannel(FakeDiscord.CHANNEL_ID, "alex", false, REPLY, "réponse");

		assertEquals("alex: salut", received.poll(10, TimeUnit.SECONDS));
		assertEquals("alex: réponse", received.poll(10, TimeUnit.SECONDS));
		assertNull(received.poll(200, TimeUnit.MILLISECONDS));
	}

	@Test
	void changesNothingOnTheSharedBot() throws Exception {
		connect(FakeDiscord.BOT_TOKEN);
		waitForLog("Pont Discord allumé");

		JsonObject identify = discord.identify.get(10, TimeUnit.SECONDS);
		assertEquals(GUILDS_MESSAGES_AND_CONTENT, identify.get("intents").getAsInt());
		assertEquals(0, identify.getAsJsonObject("presence").getAsJsonArray("activities").size());

		connection.stop(Duration.ofSeconds(5));
		assertTrue(discord.otherRequests.isEmpty(), discord.otherRequests.toString());
	}

	@Test
	void sendsTheLastMessagesBeforeClosing() throws Exception {
		discord.webhookDelayMillis = 200;
		connect(FakeDiscord.BOT_TOKEN);
		waitForLog("Pont Discord allumé");

		for (int i = 0; i < 5; i++) {
			connection.send(OutgoingMessage.fromBot(STEVE, "message " + i));
		}

		long start = System.nanoTime();
		connection.stop(Duration.ofSeconds(10));
		assertTrue(Duration.ofNanos(System.nanoTime() - start).toMillis() < 5_000, "attente inutile");

		for (int i = 0; i < 5; i++) {
			assertEquals("message " + i, discord.postedMessages.remove().get("content").getAsString());
		}
	}

	@Test
	void waitsForAMessageAlreadyOnItsWay() throws Exception {
		discord.webhookDelayMillis = 500;
		connect(FakeDiscord.BOT_TOKEN);
		waitForLog("Pont Discord allumé");
		connection.send(OutgoingMessage.fromBot(STEVE, "dernier départ"));

		connection.stop(Duration.ofSeconds(5));
		assertEquals("dernier départ", discord.postedMessages.remove().get("content").getAsString());
	}

	@Test
	void givesUpClosingAfterTheTimeout() throws Exception {
		discord.webhookDelayMillis = 10_000;
		connect(FakeDiscord.BOT_TOKEN);
		waitForLog("Pont Discord allumé");
		connection.send(OutgoingMessage.fromBot(STEVE, "trop lent"));

		long start = System.nanoTime();
		connection.stop(Duration.ofSeconds(1));
		assertTrue(Duration.ofNanos(System.nanoTime() - start).toMillis() < 3_000);
		assertEquals(0, log.count("Message non transmis"));
	}

	@Test
	void doesNotBlameTheWebhookForMessagesCutByTheShutdown() throws Exception {
		discord.webhookDelayMillis = 600;
		connect(FakeDiscord.BOT_TOKEN);
		waitForLog("Pont Discord allumé");

		for (int i = 0; i < 5; i++) {
			connection.send(OutgoingMessage.fromBot(STEVE, "message " + i));
		}

		connection.stop(Duration.ofSeconds(1));
		waitForLog("WARN Arrêt du pont Discord : les derniers messages n'ont pas eu le temps de partir");
		assertEquals(0, log.count("Message non transmis"));
	}

	@Test
	void keepsTheNewestMessagesWhileDiscordIsUnreachable() throws Exception {
		CountDownLatch discordIsBack = new CountDownLatch(1);
		connectOnceBack(discordIsBack, Clock.systemUTC());

		for (int i = 0; i < 205; i++) {
			connection.send(OutgoingMessage.fromBot(STEVE, "message " + i));
		}

		discordIsBack.countDown();

		for (int i = 5; i < 205; i++) {
			assertEquals("message " + i, nextPosted().get("content").getAsString());
		}
	}

	@Test
	void dropsMessagesTooOldWhenDiscordComesBack() throws Exception {
		CountDownLatch discordIsBack = new CountDownLatch(1);
		AtomicReference<Duration> elapsed = new AtomicReference<>(Duration.ZERO);
		connectOnceBack(discordIsBack, shiftedClock(elapsed));

		connection.send(OutgoingMessage.fromBot(STEVE, "vieux"));
		elapsed.set(Duration.ofMinutes(3));
		connection.send(OutgoingMessage.fromBot(STEVE, "récent"));
		elapsed.set(Duration.ofMinutes(6));
		discordIsBack.countDown();

		assertEquals("récent", nextPosted().get("content").getAsString());
		assertNull(discord.postedMessages.poll(200, TimeUnit.MILLISECONDS));
		assertEquals(0, log.count("Message non transmis"));
	}

	@Test
	void leavesNoThreadHoldingJavaWhenDiscordDoesNotAnswer() throws Exception {
		discord.silent = true;
		Set<Thread> threadsBefore = Thread.getAllStackTraces().keySet();
		connect(FakeDiscord.BOT_TOKEN);
		assertTrue(discord.silentRequest.await(10, TimeUnit.SECONDS));

		connection.stop(Duration.ofSeconds(1));

		List<String> blockingThreads = Thread.getAllStackTraces().keySet().stream()
				.filter(thread -> !threadsBefore.contains(thread) && !thread.isDaemon())
				.map(Thread::getName)
				.filter(name -> !name.startsWith("HTTP-Dispatcher"))
				.toList();
		assertEquals(List.of(), blockingThreads);
	}

	@Test
	void explainsAWrongToken() throws Exception {
		connect("mauvais-jeton");
		waitForLog("ERROR Pont Discord éteint : le jeton du bot (discord.botToken) est refusé");
		connection.send(OutgoingMessage.fromBot(STEVE, "ignoré"));
		assertFalse(log.text().contains("mauvais-jeton"));
	}

	@Test
	void explainsADeletedWebhookOnlyOnce() throws Exception {
		discord.webhookStatus = 404;
		connect(FakeDiscord.BOT_TOKEN);

		for (int i = 0; i < 3; i++) {
			connection.send(OutgoingMessage.fromBot(STEVE, "perdu"));
			nextPosted();
		}

		waitForLog("ERROR Message non transmis à Discord (erreur 10015)");
		connection.stop(Duration.ofSeconds(5));
		assertEquals(1, log.count("Message non transmis"));
	}

	@Test
	void explainsAMissingIntent() throws Exception {
		discord.refusalCode = DISALLOWED_INTENTS;
		connect(FakeDiscord.BOT_TOKEN);
		waitForLog("activer « Message Content Intent »");
	}

	@Test
	void retriesWhenDiscordIsUnreachable() throws Exception {
		discord.close();
		connect(FakeDiscord.BOT_TOKEN);
		waitForLog("ERROR Discord injoignable (ConnectException), nouvel essai dans 30 s");
	}

	@Test
	void checksTheSettings() {
		connection = new JdaDiscordConnection(settings(FakeDiscord.BOT_TOKEN));

		assertTrue(JdaDiscordConnection.findProblem(settings("jeton")).isEmpty());
		assertTrue(JdaDiscordConnection.findProblem(settings("")).isPresent());
		assertTrue(JdaDiscordConnection.findProblem(
				new DiscordSettings(true, "jeton", "salon", FakeDiscord.WEBHOOK_URL)).isPresent());
		assertTrue(JdaDiscordConnection.findProblem(
				new DiscordSettings(true, "jeton", "100", "https://example.com/42/x")).isPresent());
	}

	private void connect(String botToken) {
		connection = new JdaDiscordConnection(settings(botToken), discord::redirect, Clock.systemUTC());
		connection.start((username, message) -> received.add(username + ": " + message));
	}

	/** Le fil de connexion attend le signal, comme si Discord ne répondait pas jusque-là. */
	private void connectOnceBack(CountDownLatch discordIsBack, Clock clock) {
		connection = new JdaDiscordConnection(settings(FakeDiscord.BOT_TOKEN), builder -> {
			await(discordIsBack);
			return discord.redirect(builder);
		}, clock);
		connection.start((username, message) -> { });
	}

	private static void await(CountDownLatch signal) {
		try {
			signal.await();
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
		}
	}

	private static Clock shiftedClock(AtomicReference<Duration> elapsed) {
		return new Clock() {
			@Override
			public ZoneId getZone() {
				return ZoneOffset.UTC;
			}

			@Override
			public Clock withZone(ZoneId zone) {
				return this;
			}

			@Override
			public Instant instant() {
				return Instant.now().plus(elapsed.get());
			}
		};
	}

	private static DiscordSettings settings(String botToken) {
		return new DiscordSettings(true, botToken, FakeDiscord.CHANNEL_ID, FakeDiscord.WEBHOOK_URL);
	}

	private JsonObject nextPosted() throws InterruptedException {
		JsonObject message = discord.postedMessages.poll(10, TimeUnit.SECONDS);
		assertTrue(message != null, "aucun message reçu\n" + log.text());
		return message;
	}

	private static JsonObject relevantPart(JsonObject message) {
		JsonObject part = new JsonObject();

		for (String key : new String[] {"content", "username", "avatar_url"}) {
			part.add(key, message.get(key));
		}

		JsonObject mentions = new JsonObject();
		mentions.add("parse", message.getAsJsonObject("allowed_mentions").get("parse"));
		part.add("allowed_mentions", mentions);
		return part;
	}

	private void waitForLog(String fragment) throws InterruptedException {
		for (int i = 0; i < 1_000 && log.count(fragment) == 0; i++) {
			Thread.sleep(10);
		}

		assertTrue(log.count(fragment) > 0, "absent du journal : " + fragment + "\n" + log.text());
	}
}
