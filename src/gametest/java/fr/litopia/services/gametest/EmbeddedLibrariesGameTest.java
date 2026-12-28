package fr.litopia.services.gametest;

import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.exceptions.ErrorResponseException;
import net.dv8tion.jda.api.requests.RestConfig;
import net.dv8tion.jda.api.utils.data.DataObject;

import net.minecraft.gametest.framework.GameTestHelper;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

/** Utile surtout avec le jar final (./gradlew runFinalJarGameTest) : JDA et ses bibliothèques y sont embarqués. */
public class EmbeddedLibrariesGameTest {

	/** Port sur lequel rien n'écoute : JDA démarre en entier, puis échoue à la première requête. */
	private static final String NOWHERE = "http://127.0.0.1:1/";

	@GameTest
	public void startsJda(GameTestHelper helper) {
		helper.assertValueEqual(DataObject.fromJson("{\"a\":1}").getInt("a"), 1, "lecture du JSON");
		JDABuilder builder = JDABuilder.createLight("jeton-d-essai")
				.setEnableShutdownHook(false)
				.setRestConfig(new RestConfig().setBaseUrl(NOWHERE));

		try {
			builder.build();
		} catch (ErrorResponseException exception) {
			helper.succeed();
			return;
		}

		helper.fail("JDA aurait dû échouer à se connecter");
	}
}
