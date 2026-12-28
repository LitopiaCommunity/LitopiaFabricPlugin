package fr.litopia.services;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import fr.litopia.services.config.DiscordSettings;
import fr.litopia.services.config.ServicesConfig;
import fr.litopia.services.config.SiteSettings;
import fr.litopia.services.discord.DiscordBridge;
import fr.litopia.services.discord.DiscordConnection;
import fr.litopia.services.discord.JdaDiscordConnection;
import fr.litopia.services.game.GameEvents;
import fr.litopia.services.site.GameInfo;
import fr.litopia.services.site.SiteLink;

/** Allume et éteint les deux parties du mod en même temps que le serveur de jeu. */
public final class ServicesRuntime {

	private static final Logger LOGGER = LoggerFactory.getLogger("litopia_services");

	private final ServicesConfig config;
	private final Function<DiscordSettings, DiscordConnection> discordConnector;
	private final GameEvents gameEvents = new GameEvents();
	private DiscordBridge discordBridge;
	private SiteLink siteLink;

	public ServicesRuntime(ServicesConfig config) {
		this(config, JdaDiscordConnection::new);
	}

	/** @param discordConnector ouvre la liaison avec Discord ; les essais y mettent un enregistreur */
	public ServicesRuntime(ServicesConfig config, Function<DiscordSettings, DiscordConnection> discordConnector) {
		this.config = config;
		this.discordConnector = discordConnector;
	}

	public void register() {
		gameEvents.register();
		ServerLifecycleEvents.SERVER_STARTED.register(this::start);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> stop());
	}

	/** Port du flux destiné au site, s'il est ouvert. */
	public Optional<Integer> sitePort() {
		return Optional.ofNullable(siteLink).map(SiteLink::port);
	}

	private void start(MinecraftServer server) {
		startDiscord(server);
		startSite(server);
	}

	private void startDiscord(MinecraftServer server) {
		DiscordSettings settings = config.discord();

		if (!settings.enabled()) {
			LOGGER.info("Pont Discord désactivé dans la configuration");
			return;
		}

		Optional<String> problem = JdaDiscordConnection.findProblem(settings);

		if (problem.isPresent()) {
			LOGGER.warn("Pont Discord éteint : {} dans {}", problem.get(), LitopiaServices.CONFIG_PATH);
			return;
		}

		discordBridge = new DiscordBridge(discordConnector.apply(settings));
		discordBridge.start(line -> runOnServerThread(server, () -> showToPlayers(server, line)));
		gameEvents.addListener(discordBridge);
	}

	private void startSite(MinecraftServer server) {
		SiteSettings settings = config.site();

		if (!settings.enabled()) {
			LOGGER.info("Flux vers le site désactivé dans la configuration");
			return;
		}

		if (!settings.isComplete()) {
			LOGGER.warn("Flux vers le site éteint : remplir site.token dans {}", LitopiaServices.CONFIG_PATH);
			return;
		}

		try {
			siteLink = new SiteLink(settings, describe(server), server::getMaxPlayers, server::executeIfPossible);
			siteLink.start();
			gameEvents.addListener(siteLink.listener());
			LOGGER.info("Flux vers le site ouvert sur {}:{}", settings.bindAddress(), siteLink.port());
		} catch (IOException | RuntimeException exception) {
			siteLink = null;
			LOGGER.error("Flux vers le site éteint : impossible d'écouter sur {}:{} ({})",
					settings.bindAddress(), settings.port(), exception.getClass().getSimpleName());
		}
	}

	/** Appelé une fois tous les joueurs partis : leurs départs sont déjà dans les files d'attente. */
	private void stop() {
		if (siteLink != null) {
			siteLink.stop();
		}

		if (discordBridge != null) {
			discordBridge.stop();
		}
	}

	/**
	 * Met la tâche en file, même pendant l'arrêt : server.execute() l'exécuterait alors tout de suite,
	 * sur le fil de Discord.
	 */
	private static void runOnServerThread(MinecraftServer server, Runnable task) {
		server.schedule(server.wrapRunnable(task));
	}

	private static void showToPlayers(MinecraftServer server, String line) {
		server.getPlayerList().broadcastSystemMessage(Component.literal(line), false);
	}

	private static GameInfo describe(MinecraftServer server) {
		Path worldFolder = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
		String version = SharedConstants.getCurrentVersion().name();
		return new GameInfo(worldFolder.getFileName().toString(), version);
	}
}
