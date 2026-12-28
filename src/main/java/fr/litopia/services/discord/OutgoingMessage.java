package fr.litopia.services.discord;

import java.util.UUID;

/**
 * Message à poster par le webhook.
 *
 * @param playerName joueur qui parle, ou null pour parler au nom du bot
 * @param avatarUrl tête du joueur concerné, même quand c'est le bot qui parle
 */
public record OutgoingMessage(String playerName, String avatarUrl, String content) {

	private static final String AVATAR_URL = "https://mc-heads.net/avatar/%s/128";

	static OutgoingMessage fromBot(UUID playerUuid, String content) {
		return new OutgoingMessage(null, AVATAR_URL.formatted(playerUuid), content);
	}

	static OutgoingMessage fromPlayer(UUID playerUuid, String playerName, String content) {
		return new OutgoingMessage(playerName, AVATAR_URL.formatted(playerUuid), content);
	}
}
