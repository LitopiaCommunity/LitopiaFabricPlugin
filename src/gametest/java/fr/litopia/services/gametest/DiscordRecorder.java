package fr.litopia.services.gametest;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;

import fr.litopia.services.discord.DiscordConnection;
import fr.litopia.services.discord.OutgoingMessage;

/** Prend la place de Discord et garde les messages au lieu de les poster. */
final class DiscordRecorder implements DiscordConnection {

	final List<OutgoingMessage> messages = new CopyOnWriteArrayList<>();
	private BiConsumer<String, String> onMessage;

	@Override
	public void start(BiConsumer<String, String> messageReceiver) {
		onMessage = messageReceiver;
	}

	@Override
	public void send(OutgoingMessage message) {
		messages.add(message);
	}

	@Override
	public void stop(Duration timeout) {
	}

	/** Comme si un membre écrivait dans le salon : depuis un autre fil que celui du jeu. */
	Thread writeInChannel(String username, String message) {
		return Thread.startVirtualThread(() -> onMessage.accept(username, message));
	}
}
