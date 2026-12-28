package fr.litopia.services.game;

import java.util.List;

import com.google.gson.JsonObject;
import it.unimi.dsi.fastutil.objects.Object2IntMap;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.stats.Stat;
import net.minecraft.stats.Stats;
import net.minecraft.stats.StatsCounter;

/** Lit les statistiques directement dans la mémoire du serveur, sans passer par le fichier. */
final class MinecraftStatistics implements PlayerStatistics {

	private static final String DISTANCE_SUFFIX = "_one_cm";
	private static final List<Stat<Identifier>> DISTANCES = findDistances();

	private final StatsCounter counter;

	/** Minecraft garde le même compteur de la connexion au départ, même si le joueur meurt et réapparaît. */
	MinecraftStatistics(StatsCounter counter) {
		this.counter = counter;
	}

	@Override
	public JsonObject export() {
		JsonObject byType = new JsonObject();

		for (Object2IntMap.Entry<Stat<?>> entry : counter.stats.object2IntEntrySet()) {
			Stat<?> stat = entry.getKey();
			String type = BuiltInRegistries.STAT_TYPE.getKey(stat.getType()).toString();

			if (!byType.has(type)) {
				byType.add(type, new JsonObject());
			}

			byType.getAsJsonObject(type).addProperty(identifierOf(stat), entry.getIntValue());
		}

		return byType;
	}

	@Override
	public LiveTotals totals() {
		long playTimeTicks = counter.getValue(Stats.CUSTOM.get(Stats.PLAY_TIME));
		return new LiveTotals(sumDistances(), sumBlocksMined(), playTimeTicks);
	}

	private long sumDistances() {
		long total = 0;

		for (Stat<Identifier> distance : DISTANCES) {
			total += counter.getValue(distance);
		}

		return total;
	}

	private long sumBlocksMined() {
		long total = 0;

		for (Object2IntMap.Entry<Stat<?>> entry : counter.stats.object2IntEntrySet()) {
			if (entry.getKey().getType() == Stats.BLOCK_MINED) {
				total += entry.getIntValue();
			}
		}

		return total;
	}

	private static <T> String identifierOf(Stat<T> stat) {
		return stat.getType().getRegistry().getKey(stat.getValue()).toString();
	}

	private static List<Stat<Identifier>> findDistances() {
		return BuiltInRegistries.CUSTOM_STAT.stream()
				.filter(identifier -> identifier.getPath().endsWith(DISTANCE_SUFFIX))
				.map(Stats.CUSTOM::get)
				.toList();
	}
}
