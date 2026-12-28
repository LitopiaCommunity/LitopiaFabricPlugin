package fr.litopia.services.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigFileTest {

	@TempDir
	private Path folder;

	@Test
	void createsTheFileWithEmptyValues() throws Exception {
		Path path = folder.resolve("config/litopia-services.json");

		ServicesConfig config = new ConfigFile(path).loadOrCreate();

		String expected = """
				{"discord":{"enabled":true,"botToken":"","channelId":"","webhookUrl":""},
				"site":{"enabled":true,"bindAddress":"0.0.0.0","port":8110,"token":""}}""";
		assertEquals(JsonParser.parseString(expected), JsonParser.parseString(Files.readString(path)));
		assertFalse(config.discord().isComplete());
		assertFalse(config.site().isComplete());
	}

	@Test
	void readsTheFileWithoutChangingIt() throws Exception {
		Path path = folder.resolve("litopia-services.json");
		String content = """
				{"discord":{"botToken":" jeton\\n","channelId":123456789012345678,"webhookUrl":"adresse"},
				"site":{"port":9000,"token":"secret"}}""";
		Files.writeString(path, content);

		ServicesConfig config = new ConfigFile(path).loadOrCreate();

		assertEquals(content, Files.readString(path));
		assertEquals(new DiscordSettings(true, "jeton", "123456789012345678", "adresse"), config.discord());
		assertEquals(new SiteSettings(true, "0.0.0.0", 9000, "secret"), config.site());
	}

	@Test
	void keepsDefaultsForMissingOrNullFields() throws Exception {
		ServicesConfig config = ConfigFile.parse("{\"site\":{\"enabled\":false,\"token\":null}}");

		assertEquals(ConfigFile.defaults().discord(), config.discord());
		assertEquals(new SiteSettings(false, "0.0.0.0", 8110, ""), config.site());
	}

	@Test
	void neverQuotesTheFileInAnError() {
		String[] invalidFiles = {
				"{\"site\":{\"token\":\"monsecret\"",
				"{\"site\":\"monsecret\"}",
				"{\"site\":{\"port\":\"monsecret\"}}",
				"{\"site\":{\"token\":[\"monsecret\"]}}",
				"monsecret",
				"",
		};

		for (String invalidFile : invalidFiles) {
			ConfigException exception = assertThrows(ConfigException.class, () -> ConfigFile.parse(invalidFile));
			assertFalse(exception.getMessage().contains("monsecret"), exception.getMessage());
		}
	}

	@Test
	void refusesAnImpossiblePort() {
		assertThrows(ConfigException.class, () -> ConfigFile.parse("{\"site\":{\"port\":70000}}"));
	}

	@Test
	void hidesTheSecretsInText() {
		DiscordSettings discord = new DiscordSettings(true, "monsecret", "1", "monsecret");
		SiteSettings site = new SiteSettings(true, "0.0.0.0", 8110, "monsecret");
		String text = new ServicesConfig(discord, site).toString();

		assertTrue(text.contains("8110"));
		assertFalse(text.contains("monsecret"));
	}
}
