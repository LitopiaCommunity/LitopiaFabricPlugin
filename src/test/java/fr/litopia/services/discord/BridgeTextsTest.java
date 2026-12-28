package fr.litopia.services.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import fr.litopia.services.game.PlayerCount;

class BridgeTextsTest {

	private static final PlayerCount COUNT = new PlayerCount(3, 20);

	@Test
	void keepsTheOriginalTexts() {
		assertEquals("👋 **Steve** à rejoint Litopia [3/20]", BridgeTexts.join("Steve", COUNT));
		assertEquals("🚪 **Steve à quitté Litopia** [3/20]", BridgeTexts.leave("Steve", COUNT));
		assertEquals("💀 **Steve fell from a high place**", BridgeTexts.death("Steve fell from a high place"));
		assertEquals("[Discord] <alex> salut", BridgeTexts.fromDiscord("alex", "salut"));
	}

	@Test
	void escapesMarkdownInBotTexts() {
		assertEquals("👋 **\\_\\_Steve\\*** à rejoint Litopia [3/20]", BridgeTexts.join("__Steve*", COUNT));
		assertEquals("💀 **a\\_b was slain by \\<@123\\>**", BridgeTexts.death("a_b was slain by <@123>"));
	}

	@Test
	void leavesTheChatMessageUntouched() {
		assertEquals("**gras** _ici_ $1", BridgeTexts.chat("**gras** _ici_ $1"));
	}

	@Test
	void respectsTheLimitsOfDiscord() {
		assertEquals(2000, BridgeTexts.chat("a".repeat(3000)).length());
		assertEquals(80, BridgeTexts.webhookName("a".repeat(100)).length());

		String death = BridgeTexts.death("_".repeat(3000));
		assertTrue(death.length() <= 2000);
		assertTrue(death.endsWith("\\_**"));
	}

	@Test
	void doesNotCutAnEmojiInHalf() {
		assertEquals("a", BridgeTexts.truncate("a👋", 2));
		assertEquals("a👋", BridgeTexts.truncate("a👋", 3));
	}

	@Test
	void avoidsTheNamesRefusedByDiscord() {
		assertEquals("_Steve_", BridgeTexts.webhookName("_Steve_"));
		assertEquals("xDis-cordx", BridgeTexts.webhookName("xDiscordx"));
		assertEquals("CLY-DE", BridgeTexts.webhookName("CLYDE"));
	}

	@Test
	void cleansMessagesComingFromDiscord() {
		assertEquals("[Discord] <alex> rouge et gras", BridgeTexts.fromDiscord("alex", "§crouge\n\r\net §lgras§"));
		assertEquals("[Discord] <alex> a", BridgeTexts.fromDiscord("al§cex", "§§aa"));
		assertFalse(BridgeTexts.fromDiscord("alex", "a\u0007\tb").contains("\t"));
	}

	@Test
	void announcesAMessageWithoutText() {
		assertEquals("[Discord] <alex> [pièce jointe]", BridgeTexts.fromDiscord("alex", ""));
	}
}
