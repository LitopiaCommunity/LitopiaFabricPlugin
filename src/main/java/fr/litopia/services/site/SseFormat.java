package fr.litopia.services.site;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;

/** Mise en forme des messages « Server-Sent Events ». */
final class SseFormat {

	static final String PING = ": ping\n\n";

	private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

	private SseFormat() {
	}

	/** Le JSON de Gson tient sur une ligne : les retours à la ligne des textes y sont échappés. */
	static String event(String name, JsonObject data) {
		return "event: " + name + "\ndata: " + GSON.toJson(data) + "\n\n";
	}
}
