package fr.litopia.services.site;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import com.google.gson.JsonObject;

import fr.litopia.services.game.LiveChanges;
import fr.litopia.services.game.PlayerStatistics;

/** Statistiques d'essai : une distance, un nombre de blocs et un temps de jeu que l'essai change à volonté. */
final class FakeStatistics implements PlayerStatistics {

	int walkedCm;
	int stoneMined;
	int playTimeTicks = 100;
	int readings;
	private final Map<String, Integer> exportedValues = new HashMap<>();

	@Override
	public JsonObject exportAll() {
		exportedValues.clear();
		return export();
	}

	@Override
	public Optional<LiveChanges> exportChanges(boolean evenIfIdle) {
		readings++;
		boolean idle = exportedValues.get("minecraft:walk_one_cm") == walkedCm
				&& exportedValues.get("minecraft:stone") == stoneMined;

		if (idle && !evenIfIdle) {
			return Optional.empty();
		}

		return Optional.of(new LiveChanges(walkedCm, stoneMined, playTimeTicks, export()));
	}

	private JsonObject export() {
		readings++;
		JsonObject stats = new JsonObject();
		addIfChanged(stats, "minecraft:custom", "minecraft:walk_one_cm", walkedCm);
		addIfChanged(stats, "minecraft:custom", "minecraft:play_time", playTimeTicks);
		addIfChanged(stats, "minecraft:mined", "minecraft:stone", stoneMined);
		return stats;
	}

	private void addIfChanged(JsonObject stats, String type, String identifier, int value) {
		Integer previous = exportedValues.put(identifier, value);

		if (previous != null && previous == value) {
			return;
		}

		if (!stats.has(type)) {
			stats.add(type, new JsonObject());
		}

		stats.getAsJsonObject(type).addProperty(identifier, value);
	}
}
