package fr.litopia.services.game;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.google.gson.JsonObject;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.objects.Reference2IntMap;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.stats.Stat;
import net.minecraft.stats.Stats;
import net.minecraft.stats.StatsCounter;

/** Lit les statistiques directement dans la mémoire du serveur, sans passer par le fichier. */
final class MinecraftStatistics implements PlayerStatistics {

	private static final String DISTANCE_SUFFIX = "_one_cm";
	private static final List<Stat<Identifier>> DISTANCES = findDistances();

	/** Elles changent à chaque instant, même pour un joueur immobile. */
	private static final Set<Stat<?>> DURATIONS = Set.of(
			Stats.CUSTOM.get(Stats.PLAY_TIME),
			Stats.CUSTOM.get(Stats.TOTAL_WORLD_TIME),
			Stats.CUSTOM.get(Stats.TIME_SINCE_DEATH),
			Stats.CUSTOM.get(Stats.TIME_SINCE_REST),
			Stats.CUSTOM.get(Stats.CROUCH_TIME));

	/** Aucune statistique n'a cette valeur : une entrée nouvelle est donc un changement, même si elle vaut 0. */
	private static final int NEVER_EXPORTED = Integer.MIN_VALUE;

	private final StatsCounter counter;

	/** Valeurs du dernier export. Minecraft n'a qu'un objet par statistique : comparer les références suffit. */
	private final Reference2IntMap<Stat<?>> exportedValues = new Reference2IntOpenHashMap<>();

	/** Rempli par chaque relevé ; gardé d'une fois à l'autre pour ne pas créer une liste toutes les 2 s. */
	private final List<Stat<?>> changedStats = new ArrayList<>();

	/** Minecraft garde le même compteur de la connexion au départ, même si le joueur meurt et réapparaît. */
	MinecraftStatistics(StatsCounter counter) {
		this.counter = counter;
		exportedValues.defaultReturnValue(NEVER_EXPORTED);
	}

	@Override
	public JsonObject exportAll() {
		exportedValues.clear();
		findChanges();
		return exportChangedStats();
	}

	@Override
	public Optional<LiveChanges> exportChanges(boolean evenIfIdle) {
		long blocksMined = findChanges();

		if (!evenIfIdle && DURATIONS.containsAll(changedStats)) {
			return Optional.empty();
		}

		long playTimeTicks = counter.getValue(Stats.CUSTOM.get(Stats.PLAY_TIME));
		return Optional.of(new LiveChanges(sumDistances(), blocksMined, playTimeTicks, exportChangedStats()));
	}

	/**
	 * Remplit {@link #changedStats}. Un joueur peut avoir des milliers de statistiques : un seul parcours, qui
	 * additionne aussi les blocs cassés. Clés et valeurs sont lues côte à côte, car le parcours des entrées
	 * créerait un objet pour chacune.
	 *
	 * @return le total des blocs cassés
	 */
	private long findChanges() {
		long blocksMined = 0;
		IntIterator values = counter.stats.values().iterator();
		changedStats.clear();

		for (Stat<?> stat : counter.stats.keySet()) {
			int value = values.nextInt();

			if (value != exportedValues.getInt(stat)) {
				changedStats.add(stat);
			}

			if (stat.getType() == Stats.BLOCK_MINED) {
				blocksMined += value;
			}
		}

		return blocksMined;
	}

	private JsonObject exportChangedStats() {
		JsonObject byType = new JsonObject();

		for (Stat<?> stat : changedStats) {
			int value = counter.getValue(stat);
			String type = BuiltInRegistries.STAT_TYPE.getKey(stat.getType()).toString();

			if (!byType.has(type)) {
				byType.add(type, new JsonObject());
			}

			byType.getAsJsonObject(type).addProperty(identifierOf(stat), value);
			exportedValues.put(stat, value);
		}

		return byType;
	}

	private long sumDistances() {
		long total = 0;

		for (Stat<Identifier> distance : DISTANCES) {
			total += counter.getValue(distance);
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
