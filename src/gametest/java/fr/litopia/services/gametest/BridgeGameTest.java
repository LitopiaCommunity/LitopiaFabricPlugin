package fr.litopia.services.gametest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import fr.litopia.services.discord.OutgoingMessage;
import fr.litopia.services.gametest.EventSubscriber.Event;

/**
 * Suit un joueur de son arrivée à son départ, à travers le vrai flux HTTP et l'enregistreur de Discord.
 * Un seul essai, car les joueurs connectés sont communs à tout le serveur.
 */
public class BridgeGameTest {

	private static final String BOT = null;
	private static final String NAME = "Steve_";

	private record FakePlayer(ServerPlayer player, EmbeddedChannel channel) {
	}

	private EventSubscriber subscriber;
	private EventSubscriber lateSubscriber;
	private FakePlayer steve;

	@GameTest(maxTicks = 200_000)
	public void followsAPlayerFromJoinToLeave(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		subscriber = new EventSubscriber(TestEnvironment.SERVICES.sitePort().orElseThrow(), TestEnvironment.TOKEN);

		helper.startSequence()
				.thenWaitUntil(() -> checkHello(helper, waitFor(helper, subscriber, 0, "hello"), 0))
				.thenExecute(() -> steve = join(helper, NAME))
				.thenWaitUntil(() -> checkJoin(helper))
				.thenExecute(() -> mineAndWalk(steve.player()))
				.thenWaitUntil(() -> checkLive(helper))
				.thenExecute(() -> hurtAndArm(steve.player()))
				.thenWaitUntil(() -> checkLiveVitals(helper))
				.thenExecute(() -> speak(server))
				.thenExecute(() -> checkDiscord(helper, 1, NAME, "**salut** @everyone"))
				.thenExecute(() -> TestEnvironment.DISCORD.writeInChannel("alex", "§cbonjour\ntous"))
				.thenWaitUntil(() -> checkGameChat(helper, "[Discord] <alex> bonjour tous"))
				.thenWaitUntil(() -> checkVulnerable(helper))
				.thenExecute(() -> steve.player().kill(helper.getLevel()))
				.thenExecute(() -> checkDiscord(helper, 2, NAME, "💀 **Steve\\_ was killed**"))
				.thenWaitUntil(() -> checkLiveDeath(helper))
				.thenExecute(() -> leave(steve.player()))
				.thenExecute(() -> checkDiscord(helper, 3, BOT, "🚪 **Steve\\_ à quitté Litopia** [0/1]"))
				.thenWaitUntil(() -> checkLeave(helper, server))
				.thenExecute(() -> lateSubscriber = new EventSubscriber(
						TestEnvironment.SERVICES.sitePort().orElseThrow(), TestEnvironment.TOKEN))
				.thenWaitUntil(() -> checkLateSubscriber(helper))
				.thenExecute(() -> stayUntilShutdown(helper))
				.thenSucceed();
	}

	private void checkHello(GameTestHelper helper, Event hello, int players) {
		helper.assertValueEqual(hello.data().get("protocol").getAsInt(), 1, "protocol");
		helper.assertValueEqual(hello.data().get("minecraftVersion").getAsString(), "26.4.1", "minecraftVersion");
		helper.assertValueEqual(hello.data().getAsJsonArray("players").size(), players, "players");
	}

	private void checkJoin(GameTestHelper helper) {
		Event join = waitFor(helper, subscriber, 1, "player-join");
		Event stats = waitFor(helper, subscriber, 2, "player-stats");
		String uuid = steve.player().getUUID().toString();

		helper.assertValueEqual(join.data().get("uuid").getAsString(), uuid, "uuid");
		helper.assertValueEqual(join.data().get("name").getAsString(), NAME, "name");
		helper.assertValueEqual(join.data().get("online").getAsInt(), 1, "online");
		helper.assertValueEqual(stats.data().get("reason").getAsString(), "join", "reason");
		helper.assertValueEqual(stats.data().get("health").getAsFloat(), 20f, "health");
		helper.assertValueEqual(stats.data().get("maxHealth").getAsFloat(), 20f, "maxHealth");
		helper.assertValueEqual(stats.data().get("armor").getAsInt(), 0, "armor");
		checkDiscord(helper, 0, BOT, "👋 **Steve\\_** à rejoint Litopia [1/1]");
	}

	private static void mineAndWalk(ServerPlayer player) {
		player.awardStat(Stats.BLOCK_MINED.get(Blocks.STONE), 12);
		player.awardStat(Stats.BLOCK_MINED.get(Blocks.DIRT), 3);
		player.awardStat(Stats.WALK_ONE_CM, 1_000);
		player.awardStat(Stats.AVIATE_ONE_CM, 234);
		player.awardStat(Stats.JUMP, 5);
		player.awardStat(Stats.PLAY_TIME, 40);
	}

	private void checkLive(GameTestHelper helper) {
		Event live = waitForLive(helper, "minecraft:jump");
		helper.assertValueEqual(live.data().get("blocksMined").getAsLong(), 15L, "blocksMined");
		helper.assertValueEqual(live.data().get("distanceCm").getAsLong(), 1_234L, "distanceCm");
		helper.assertValueEqual(live.data().get("playTimeTicks").getAsLong(), 40L, "playTimeTicks");
		helper.assertValueEqual(live.data().get("stats"), JsonParser.parseString("""
				{"minecraft:mined":{"minecraft:stone":12,"minecraft:dirt":3},
				"minecraft:custom":{"minecraft:walk_one_cm":1000,"minecraft:aviate_one_cm":234,
				"minecraft:jump":5,"minecraft:play_time":40}}"""), "stats");
	}

	/**
	 * Ni l'un ni l'autre ne touche à une statistique : le relevé doit partir quand même.
	 * Le faux joueur n'a pas de client pour le faire vivre : un plastron posé sur lui ne compterait jamais.
	 */
	private static void hurtAndArm(ServerPlayer player) {
		player.setHealth(7.5f);
		player.getAttribute(Attributes.ARMOR).setBaseValue(8);
	}

	private void checkLiveVitals(GameTestHelper helper) {
		Event live = subscriber.events.getLast();

		if (!live.name().equals("player-live") || live.data().get("armor").getAsInt() == 0) {
			pause();
			throw helper.assertionException("relevé en direct attendu : vie et armure");
		}

		helper.assertValueEqual(live.data().get("health").getAsFloat(), 7.5f, "health");
		helper.assertValueEqual(live.data().get("maxHealth").getAsFloat(), 20f, "maxHealth");
		helper.assertValueEqual(live.data().get("armor").getAsInt(), 8, "armor");
	}

	private void checkLiveDeath(GameTestHelper helper) {
		Event death = waitForLive(helper, "minecraft:deaths");
		helper.assertValueEqual(death.data().get("health").getAsFloat(), 0f, "health");
		JsonObject stats = death.data().getAsJsonObject("stats");
		helper.assertValueEqual(stats.getAsJsonObject("minecraft:custom").get("minecraft:deaths").getAsInt(), 1, "deaths");
		helper.assertFalse(stats.has("minecraft:mined"), "blocs inchangés renvoyés");
	}

	/** /me et /say passent par la même diffusion : ils ne doivent pas arriver sur Discord. */
	private void speak(MinecraftServer server) {
		broadcast(server, ChatType.EMOTE_COMMAND, "danse");
		broadcast(server, ChatType.SAY_COMMAND, "annonce");
		broadcast(server, ChatType.CHAT, "**salut** @everyone");
	}

	private void broadcast(MinecraftServer server, ResourceKey<ChatType> type, String text) {
		ServerPlayer player = steve.player();
		PlayerChatMessage message = PlayerChatMessage.unsigned(player.getUUID(), text);
		server.getPlayerList().broadcastChatMessage(message, player, ChatType.bind(type, player));
	}

	private void checkGameChat(GameTestHelper helper, String expected) {
		steve.channel().runPendingTasks();
		boolean received = steve.channel().outboundMessages().stream()
				.filter(ClientboundSystemChatPacket.class::isInstance)
				.map(ClientboundSystemChatPacket.class::cast)
				.anyMatch(packet -> packet.content().getString().equals(expected));
		helper.assertTrue(received, "message de Discord absent du jeu");
		pause();
	}

	/** Minecraft protège un joueur jusqu'au chargement de son client, ou 60 ticks après son arrivée. */
	private void checkVulnerable(GameTestHelper helper) {
		helper.assertTrue(steve.player().connection.hasClientLoaded(), "joueur encore protégé");
	}

	private void checkLeave(GameTestHelper helper, MinecraftServer server) {
		Event leave = waitForLast(helper, subscriber, "player-leave");
		Event stats = subscriber.event(subscriber.events.size() - 2);

		helper.assertValueEqual(leave.data().get("online").getAsInt(), 0, "online");
		helper.assertValueEqual(stats.data().get("reason").getAsString(), "leave", "reason");
		helper.assertFalse(stats.data().get("online").getAsBoolean(), "online");
		helper.assertValueEqual(stats.data().getAsJsonObject("stats"), savedStats(server), "stats");
	}

	/** Le fichier écrit par Minecraft, sans « leave_game » qu'il ajoute après l'évènement de départ. */
	private JsonObject savedStats(MinecraftServer server) {
		String fileName = steve.player().getUUID() + ".json";
		Path file = server.getWorldPath(LevelResource.PLAYER_STATS_DIR).resolve(fileName);

		try {
			JsonObject stats = JsonParser.parseString(Files.readString(file)).getAsJsonObject().getAsJsonObject("stats");
			stats.getAsJsonObject("minecraft:custom").remove("minecraft:leave_game");
			return stats;
		} catch (IOException exception) {
			throw new UncheckedIOException(exception);
		}
	}

	private void checkLateSubscriber(GameTestHelper helper) {
		checkHello(helper, waitFor(helper, lateSubscriber, 0, "hello"), 0);
		Event sync = waitFor(helper, lateSubscriber, 1, "player-stats");
		Event leave = subscriber.event(subscriber.events.size() - 2);

		helper.assertValueEqual(sync.data().get("reason").getAsString(), "sync", "reason");
		helper.assertValueEqual(sync.data().get("stats"), leave.data().get("stats"), "stats");
	}

	private void stayUntilShutdown(GameTestHelper helper) {
		FakePlayer alex = join(helper, "Alex");
		TestEnvironment.lastPlayerUuid = alex.player().getUUID().toString();
		TestEnvironment.lastSubscriber = lateSubscriber;
	}

	private void checkDiscord(GameTestHelper helper, int index, String author, String content) {
		List<OutgoingMessage> messages = TestEnvironment.DISCORD.messages;
		helper.assertTrue(messages.size() > index, "message absent de Discord : " + content);

		OutgoingMessage message = messages.get(index);
		String avatarUrl = "https://mc-heads.net/avatar/" + steve.player().getUUID() + "/128";
		helper.assertValueEqual(message.content(), content, "message");
		helper.assertValueEqual(message.avatarUrl(), avatarUrl, "icône");
		helper.assertTrue(Objects.equals(message.playerName(), author), "auteur : " + message.playerName());
	}

	private static Event waitFor(GameTestHelper helper, EventSubscriber subscriber, int index, String name) {
		Event event = subscriber.event(index);

		if (event == null) {
			pause();
			throw helper.assertionException("évènement attendu : " + name + " " + subscriber.failure);
		}

		helper.assertValueEqual(event.name(), name, "évènement");
		return event;
	}

	/** Le premier relevé en direct qui contient cette statistique du type « custom ». */
	private Event waitForLive(GameTestHelper helper, String identifier) {
		for (Event event : subscriber.events) {
			if (event.name().equals("player-live") && customStats(event).has(identifier)) {
				return event;
			}
		}

		pause();
		throw helper.assertionException("relevé en direct attendu : " + identifier);
	}

	private static JsonObject customStats(Event event) {
		JsonObject custom = event.data().getAsJsonObject("stats").getAsJsonObject("minecraft:custom");
		return custom == null ? new JsonObject() : custom;
	}

	private static Event waitForLast(GameTestHelper helper, EventSubscriber subscriber, String name) {
		Event event = subscriber.events.getLast();

		if (!event.name().equals(name)) {
			pause();
			throw helper.assertionException("évènement attendu : " + name);
		}

		return event;
	}

	/** Le serveur d'essai enchaîne les ticks sans attendre : ceci laisse au réseau le temps de répondre. */
	private static void pause() {
		try {
			Thread.sleep(1);
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
		}
	}

	/** Comme GameTestHelper.makeMockServerPlayerInLevel, avec un nom choisi : le joueur passe par la vraie liste. */
	private static FakePlayer join(GameTestHelper helper, String name) {
		MinecraftServer server = helper.getLevel().getServer();
		GameProfile profile = new GameProfile(UUID.randomUUID(), name);
		CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
		ServerPlayer player = new ServerPlayer(server, helper.getLevel(), profile, cookie.clientInformation());
		Connection connection = new Connection(PacketFlow.SERVERBOUND);
		EmbeddedChannel channel = new EmbeddedChannel(connection);
		server.getPlayerList().placeNewPlayer(connection, player, cookie);
		return new FakePlayer(player, channel);
	}

	private static void leave(ServerPlayer player) {
		player.connection.onDisconnect(new DisconnectionDetails(Component.literal("fin de l'essai")));
	}
}
