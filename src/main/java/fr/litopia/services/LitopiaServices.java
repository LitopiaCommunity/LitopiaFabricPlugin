package fr.litopia.services;

import java.nio.file.Path;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.loader.api.FabricLoader;

import fr.litopia.services.config.ConfigException;
import fr.litopia.services.config.ConfigFile;

/** Point d'entrée du mod. */
public class LitopiaServices implements DedicatedServerModInitializer {

	static final String CONFIG_PATH = "config/litopia-services.json";

	private static final Logger LOGGER = LoggerFactory.getLogger("litopia_services");

	@Override
	public void onInitializeServer() {
		Path path = FabricLoader.getInstance().getConfigDir().resolve("litopia-services.json");

		try {
			new ServicesRuntime(new ConfigFile(path).loadOrCreate()).register();
		} catch (ConfigException exception) {
			LOGGER.error("Litopia Services éteint, {} : {}", CONFIG_PATH, exception.getMessage());
		}
	}
}
