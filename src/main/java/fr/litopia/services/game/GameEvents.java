package fr.litopia.services.game;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;

/** Traduit les évènements de Fabric pour les abonnés, qui ne connaissent pas Minecraft. */
public final class GameEvents {

	private static final Logger LOGGER = LoggerFactory.getLogger("litopia_services");

	private final List<PlayerListener> listeners = new CopyOnWriteArrayList<>();

	public void addListener(PlayerListener listener) {
		listeners.add(listener);
	}

	public void register() {
		ServerPlayerEvents.JOIN.register(this::playerJoined);
		ServerPlayerEvents.LEAVE.register(this::playerLeft);
		ServerMessageEvents.CHAT_MESSAGE.register(this::playerSpoke);
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (entity instanceof ServerPlayer player) {
				playerDied(player, source);
			}
		});
		ServerTickEvents.END_SERVER_TICK.register(server -> notifyListeners(PlayerListener::onTick));
	}

	private void playerJoined(ServerPlayer player) {
		PlayerIdentity identity = identityOf(player);
		PlayerStatistics statistics = new MinecraftStatistics(player.getStats());
		PlayerVitals vitals = () -> readVitals(player);
		PlayerCount count = countPlayers(player, true);
		notifyListeners(listener -> listener.onJoin(identity, statistics, vitals, count));
	}

	private void playerLeft(ServerPlayer player) {
		PlayerIdentity identity = identityOf(player);
		PlayerCount count = countPlayers(player, false);
		notifyListeners(listener -> listener.onLeave(identity, count));
	}

	/** Fabric signale aussi /me et /say ici ; l'ancien pont ne relayait que le tchat. */
	private void playerSpoke(PlayerChatMessage message, ServerPlayer player, ChatType.Bound chatType) {
		if (!chatType.chatType().is(ChatType.CHAT)) {
			return;
		}

		PlayerIdentity identity = identityOf(player);
		String text = message.decoratedContent().getString();
		notifyListeners(listener -> listener.onChat(identity, text));
	}

	private void playerDied(ServerPlayer player, DamageSource source) {
		PlayerIdentity identity = identityOf(player);
		String deathMessage = source.getLocalizedDeathMessage(player).getString();
		notifyListeners(listener -> listener.onDeath(identity, deathMessage));
	}

	/** Une erreur du pont ne doit jamais expulser un joueur ni arrêter le serveur. */
	private void notifyListeners(Consumer<PlayerListener> notification) {
		for (PlayerListener listener : listeners) {
			try {
				notification.accept(listener);
			} catch (RuntimeException exception) {
				LOGGER.error("Évènement de jeu mal traité par {}", listener.getClass().getSimpleName(), exception);
			}
		}
	}

	/**
	 * Minecraft crée un nouveau joueur à chaque réapparition : celui de l'arrivée garderait la vie qu'il avait
	 * en mourant. Il ne sert que s'il n'est pas dans la liste, tout au début ou tout à la fin de sa visite.
	 */
	private static Vitals readVitals(ServerPlayer joined) {
		ServerPlayer current = joined.level().getServer().getPlayerList().getPlayer(joined.getUUID());
		ServerPlayer player = current == null ? joined : current;
		return new Vitals(player.getHealth(), player.getMaxHealth(), player.getArmorValue());
	}

	/**
	 * Compte les autres joueurs, puis ajoute celui-ci s'il arrive : le résultat est juste que l'évènement
	 * parte avant ou après la mise à jour de la liste.
	 */
	private static PlayerCount countPlayers(ServerPlayer player, boolean included) {
		MinecraftServer server = player.level().getServer();
		int online = included ? 1 : 0;

		for (ServerPlayer other : server.getPlayerList().getPlayers()) {
			if (!other.getUUID().equals(player.getUUID())) {
				online++;
			}
		}

		return new PlayerCount(online, server.getMaxPlayers());
	}

	private static PlayerIdentity identityOf(ServerPlayer player) {
		return new PlayerIdentity(player.getUUID(), player.getGameProfile().name());
	}
}
