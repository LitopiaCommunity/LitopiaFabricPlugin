package fr.litopia.services.game;

/** Ce qui intéresse Discord et le site dans la partie. Tout est appelé sur le fil du serveur de jeu. */
public interface PlayerListener {

	/**
	 * @param statistics à garder pour les lire plus tard, comme {@code vitals}
	 * @param count      joueurs connectés, celui qui arrive compris
	 */
	default void onJoin(PlayerIdentity player, PlayerStatistics statistics, PlayerVitals vitals, PlayerCount count) {
	}

	/** @param count joueurs restants */
	default void onLeave(PlayerIdentity player, PlayerCount count) {
	}

	default void onChat(PlayerIdentity player, String message) {
	}

	default void onDeath(PlayerIdentity player, String deathMessage) {
	}

	default void onTick() {
	}
}
