package fr.litopia.services.discord;

import java.time.Duration;
import java.util.function.Consumer;

import fr.litopia.services.game.PlayerCount;
import fr.litopia.services.game.PlayerIdentity;
import fr.litopia.services.game.PlayerListener;
import fr.litopia.services.game.PlayerStatistics;
import fr.litopia.services.game.PlayerVitals;

/** Recopie la partie dans le salon Discord, et le salon Discord dans la partie. */
public final class DiscordBridge implements PlayerListener {

	/** Discord limite le débit du webhook : il faut ce temps pour les départs de tous les joueurs à l'arrêt. */
	private static final Duration STOP_TIMEOUT = Duration.ofSeconds(10);

	private final DiscordConnection connection;

	public DiscordBridge(DiscordConnection connection) {
		this.connection = connection;
	}

	/** @param gameChat affiche une ligne à tous les joueurs ; appelé hors du fil du serveur de jeu */
	public void start(Consumer<String> gameChat) {
		connection.start((username, message) -> gameChat.accept(BridgeTexts.fromDiscord(username, message)));
	}

	public void stop() {
		connection.stop(STOP_TIMEOUT);
	}

	@Override
	public void onJoin(PlayerIdentity player, PlayerStatistics statistics, PlayerVitals vitals, PlayerCount count) {
		connection.send(OutgoingMessage.fromBot(player.uuid(), BridgeTexts.join(player.name(), count)));
	}

	@Override
	public void onLeave(PlayerIdentity player, PlayerCount count) {
		connection.send(OutgoingMessage.fromBot(player.uuid(), BridgeTexts.leave(player.name(), count)));
	}

	@Override
	public void onChat(PlayerIdentity player, String message) {
		// Discord refuse un message vide.
		if (!message.isBlank()) {
			sendAs(player, BridgeTexts.chat(message));
		}
	}

	@Override
	public void onDeath(PlayerIdentity player, String deathMessage) {
		sendAs(player, BridgeTexts.death(deathMessage));
	}

	private void sendAs(PlayerIdentity player, String content) {
		connection.send(OutgoingMessage.fromPlayer(player.uuid(), BridgeTexts.webhookName(player.name()), content));
	}
}
