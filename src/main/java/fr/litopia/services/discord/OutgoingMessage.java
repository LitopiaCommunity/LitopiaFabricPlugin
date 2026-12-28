package fr.litopia.services.discord;

import java.util.UUID;

/**
 * Message à poster par le webhook.
 *
 * @param author joueur qui parle, ou null pour parler au nom du bot
 */
public record OutgoingMessage(Author author, String content) {

	public record Author(String name, String avatarUrl) {
	}

	private static final String AVATAR_URL = "https://crafatar.com/avatars/";

	static OutgoingMessage fromBot(String content) {
		return new OutgoingMessage(null, content);
	}

	static OutgoingMessage fromPlayer(UUID playerUuid, String playerName, String content) {
		return new OutgoingMessage(new Author(playerName, AVATAR_URL + playerUuid), content);
	}
}
