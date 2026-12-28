package fr.litopia.services.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/** Lit config/litopia-services.json, et le crée avec des valeurs vides s'il n'existe pas. */
public final class ConfigFile {

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
	private static final Pattern POSITION = Pattern.compile("line \\d+ column \\d+");
	private static final int HIGHEST_PORT = 65535;

	private final Path path;

	public ConfigFile(Path path) {
		this.path = path;
	}

	public ServicesConfig loadOrCreate() throws ConfigException {
		try {
			if (Files.notExists(path)) {
				create();
			}

			return parse(Files.readString(path));
		} catch (IOException exception) {
			String reason = exception.getClass().getSimpleName();
			throw new ConfigException("impossible de lire ou de créer " + path + " (" + reason + ")");
		}
	}

	private void create() throws IOException {
		Files.createDirectories(path.toAbsolutePath().getParent());
		Files.writeString(path, GSON.toJson(defaults()) + "\n");
	}

	static ServicesConfig defaults() {
		DiscordSettings discord = new DiscordSettings(true, "", "", "");
		SiteSettings site = new SiteSettings(true, "0.0.0.0", 8110, "");
		return new ServicesConfig(discord, site);
	}

	static ServicesConfig parse(String json) throws ConfigException {
		try {
			JsonObject merged = GSON.toJsonTree(defaults()).getAsJsonObject();
			overwrite(merged, JsonParser.parseString(json).getAsJsonObject());
			return checked(GSON.fromJson(merged, ServicesConfig.class));
		} catch (JsonParseException | IllegalStateException | NumberFormatException exception) {
			// Le message de l'exception peut citer une valeur du fichier : seule la position est reprise.
			throw new ConfigException("le contenu n'est pas du JSON valide" + position(exception));
		}
	}

	/** Remplace les valeurs par défaut par celles du fichier ; un champ absent garde sa valeur par défaut. */
	private static void overwrite(JsonObject target, JsonObject source) {
		for (String key : source.keySet()) {
			JsonElement value = source.get(key);
			JsonElement current = target.get(key);

			if (value.isJsonNull()) {
				continue;
			}

			if (current != null && current.isJsonObject()) {
				overwrite(current.getAsJsonObject(), value.getAsJsonObject());
			} else {
				target.add(key, value);
			}
		}
	}

	private static ServicesConfig checked(ServicesConfig config) throws ConfigException {
		DiscordSettings discord = config.discord();
		SiteSettings site = config.site();

		if (site.port() < 0 || site.port() > HIGHEST_PORT) {
			throw new ConfigException("site.port doit être compris entre 0 et " + HIGHEST_PORT);
		}

		// Un espace ou un retour à la ligne collé avec un jeton le rendrait faux sans que cela se voie.
		return new ServicesConfig(
				new DiscordSettings(
						discord.enabled(),
						discord.botToken().strip(),
						discord.channelId().strip(),
						discord.webhookUrl().strip()
				),
				new SiteSettings(site.enabled(), site.bindAddress().strip(), site.port(), site.token().strip())
		);
	}

	private static String position(Exception exception) {
		Matcher matcher = POSITION.matcher(String.valueOf(exception.getMessage()));
		return matcher.find() ? " (" + matcher.group() + ")" : "";
	}
}
