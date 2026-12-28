package fr.litopia.services.site;

import com.google.gson.JsonObject;

import fr.litopia.services.game.LiveTotals;
import fr.litopia.services.game.PlayerStatistics;

/** Statistiques d'essai : une distance et un nombre de blocs que l'essai change à volonté. */
final class FakeStatistics implements PlayerStatistics {

	int walkedCm;
	int stoneMined;
	int readings;

	@Override
	public JsonObject export() {
		readings++;
		JsonObject custom = new JsonObject();
		custom.addProperty("minecraft:walk_one_cm", walkedCm);
		JsonObject mined = new JsonObject();
		mined.addProperty("minecraft:stone", stoneMined);

		JsonObject stats = new JsonObject();
		stats.add("minecraft:custom", custom);
		stats.add("minecraft:mined", mined);
		return stats;
	}

	@Override
	public LiveTotals totals() {
		readings++;
		return new LiveTotals(walkedCm, stoneMined, 100);
	}
}
