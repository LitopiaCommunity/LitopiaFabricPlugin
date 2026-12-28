package fr.litopia.services.discord;

import java.util.regex.Pattern;

import fr.litopia.services.game.PlayerCount;

/** Textes échangés entre le jeu et Discord. Les fautes d'origine sont conservées volontairement. */
final class BridgeTexts {

	static final int CONTENT_LIMIT = 2000;
	static final int USERNAME_LIMIT = 80;

	/** L'échappement double au plus la longueur : le message entouré tient toujours dans CONTENT_LIMIT. */
	private static final int DEATH_MESSAGE_LIMIT = 900;
	private static final String ATTACHMENT_ONLY = "[pièce jointe]";

	private static final Pattern MARKDOWN = Pattern.compile("[\\\\*_~`|<>\\[\\]]");
	private static final Pattern COLOR_CODE = Pattern.compile("§[0-9a-fk-or]", Pattern.CASE_INSENSITIVE);
	private static final Pattern LINE_BREAKS = Pattern.compile("\\R+");
	private static final Pattern CONTROL_CHARACTERS = Pattern.compile("\\p{Cntrl}");

	/** Discord refuse ces deux mots dans le nom d'un webhook : un tiret les coupe. */
	private static final Pattern DISCORD = Pattern.compile("(dis)(cord)", Pattern.CASE_INSENSITIVE);
	private static final Pattern CLYDE = Pattern.compile("(cly)(de)", Pattern.CASE_INSENSITIVE);

	private BridgeTexts() {
	}

	static String join(String playerName, PlayerCount count) {
		return "👋 **" + escapeMarkdown(playerName) + "** à rejoint Litopia " + format(count);
	}

	static String leave(String playerName, PlayerCount count) {
		return "🚪 **" + escapeMarkdown(playerName) + " à quitté Litopia** " + format(count);
	}

	static String death(String deathMessage) {
		return "💀 **" + escapeMarkdown(truncate(deathMessage, DEATH_MESSAGE_LIMIT)) + "**";
	}

	static String chat(String message) {
		return truncate(message, CONTENT_LIMIT);
	}

	static String webhookName(String playerName) {
		String withoutDiscord = DISCORD.matcher(playerName).replaceAll("$1-$2");
		String allowed = CLYDE.matcher(withoutDiscord).replaceAll("$1-$2");
		return truncate(allowed, USERNAME_LIMIT);
	}

	static String fromDiscord(String username, String message) {
		String text = message.isBlank() ? ATTACHMENT_ONLY : cleanForGame(message);
		return "[Discord] <" + cleanForGame(username) + "> " + text;
	}

	static String escapeMarkdown(String text) {
		return MARKDOWN.matcher(text).replaceAll("\\\\$0");
	}

	/** Retire les codes de couleur du jeu et met le message sur une seule ligne. */
	static String cleanForGame(String text) {
		String singleLine = LINE_BREAKS.matcher(text).replaceAll(" ");
		String withoutColors = COLOR_CODE.matcher(singleLine).replaceAll("").replace("§", "");
		return CONTROL_CHARACTERS.matcher(withoutColors).replaceAll("").strip();
	}

	/** Coupe sans séparer les deux moitiés d'un emoji. */
	static String truncate(String text, int limit) {
		if (text.length() <= limit) {
			return text;
		}

		boolean cutsEmoji = Character.isHighSurrogate(text.charAt(limit - 1));
		return text.substring(0, cutsEmoji ? limit - 1 : limit);
	}

	private static String format(PlayerCount count) {
		return "[" + count.online() + "/" + count.max() + "]";
	}
}
