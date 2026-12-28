package fr.litopia.services.gametest;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;

import fr.litopia.services.ServicesRuntime;
import fr.litopia.services.config.DiscordSettings;
import fr.litopia.services.config.ServicesConfig;
import fr.litopia.services.config.SiteSettings;

/**
 * Lance une seconde copie des services, avec des réglages d'essai : port libre, et enregistreur à la place de Discord.
 * L'arrêt du serveur est vérifié ici, car aucun essai ne tourne plus à ce moment-là.
 */
public class TestEnvironment implements DedicatedServerModInitializer {

	static final String TOKEN = "jeton-d-essai";
	static final DiscordRecorder DISCORD = new DiscordRecorder();
	static final ServicesRuntime SERVICES = createServices();

	/** Rempli par l'essai : un abonné et un joueur encore présents à l'arrêt. */
	static EventSubscriber lastSubscriber;
	static String lastPlayerUuid;

	private static final Logger LOGGER = LoggerFactory.getLogger("litopia_services_gametest");
	private final AtomicBoolean shownOffServerThread = new AtomicBoolean();
	private int port;

	private static ServicesRuntime createServices() {
		DiscordSettings discord = new DiscordSettings(true, "jeton", "1", "https://discord.com/api/webhooks/1/essai");
		SiteSettings site = new SiteSettings(true, "127.0.0.1", 0, TOKEN);
		return new ServicesRuntime(new ServicesConfig(discord, site), settings -> DISCORD);
	}

	@Override
	public void onInitializeServer() {
		SERVICES.register();
		ServerLifecycleEvents.SERVER_STARTED.register(server -> port = SERVICES.sitePort().orElseThrow());
		ServerMessageEvents.GAME_MESSAGE.register(this::checkThread);
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> writeDuringShutdown());
		ServerLifecycleEvents.SERVER_STOPPED.register(this::checkShutdown);
	}

	private void checkThread(MinecraftServer server, Component message, boolean overlay) {
		if (!server.isSameThread()) {
			shownOffServerThread.set(true);
		}
	}

	/** Discord reste connecté pendant l'enregistrement des mondes : un membre peut encore écrire. */
	private static void writeDuringShutdown() {
		try {
			DISCORD.writeInChannel("alex", "pendant l'arrêt").join();
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
		}
	}

	private void checkShutdown(MinecraftServer server) {
		try {
			if (lastSubscriber != null) {
				lastSubscriber.awaitEnd();
				checkLastEvents();
			}

			if (shownOffServerThread.get()) {
				throw new IllegalStateException("message affiché hors du fil du serveur");
			}

			checkPortIsFree();
			LOGGER.info("Arrêt vérifié : départ émis, flux fermé, port libéré");
		} catch (IOException | InterruptedException | IllegalStateException exception) {
			LOGGER.error("Arrêt incorrect", exception);
			Runtime.getRuntime().halt(1);
		}
	}

	private static void checkLastEvents() {
		List<EventSubscriber.Event> events = lastSubscriber.events;
		EventSubscriber.Event stats = events.get(events.size() - 2);
		EventSubscriber.Event leave = events.getLast();

		boolean statsAreRight = stats.name().equals("player-stats")
				&& stats.data().get("reason").getAsString().equals("leave");
		boolean leaveIsRight = leave.name().equals("player-leave")
				&& leave.data().get("uuid").getAsString().equals(lastPlayerUuid)
				&& leave.data().get("online").getAsInt() == 0;

		if (!statsAreRight || !leaveIsRight || !lastSubscriber.endedCleanly) {
			throw new IllegalStateException("fin du flux : " + stats + ", " + leave + ", " + lastSubscriber.failure);
		}
	}

	private void checkPortIsFree() throws IOException {
		try (ServerSocket socket = new ServerSocket()) {
			socket.bind(new InetSocketAddress("127.0.0.1", port));
		}
	}
}
