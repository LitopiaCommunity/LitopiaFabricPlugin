package fr.litopia.services.discord;

import java.time.Duration;
import java.util.function.BiConsumer;

/** Liaison avec Discord. Aucune méthode n'attend le réseau, sauf {@link #stop}. */
public interface DiscordConnection {

	/** @param onMessage reçoit le nom d'utilisateur et le texte de chaque message du salon, sur un fil quelconque */
	void start(BiConsumer<String, String> onMessage);

	void send(OutgoingMessage message);

	/** Laisse partir les derniers messages pendant la durée donnée au plus, puis ferme. */
	void stop(Duration timeout);
}
