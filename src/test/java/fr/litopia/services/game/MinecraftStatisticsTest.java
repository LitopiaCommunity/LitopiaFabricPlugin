package fr.litopia.services.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.stats.Stat;
import net.minecraft.stats.Stats;
import net.minecraft.stats.StatsCounter;
import net.minecraft.world.level.block.Blocks;

/** Le vrai compteur de Minecraft, sans serveur. */
class MinecraftStatisticsTest {

	private final StatsCounter counter = new StatsCounter();
	private MinecraftStatistics statistics;

	@BeforeAll
	static void loadMinecraft() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	@BeforeEach
	void createPlayer() {
		set(Stats.BLOCK_MINED.get(Blocks.STONE), 12);
		set(Stats.BLOCK_MINED.get(Blocks.DIRT), 3);
		setCustom(Stats.WALK_ONE_CM, 1_000);
		setCustom(Stats.PLAY_TIME, 40);
		statistics = new MinecraftStatistics(counter);
	}

	@Test
	void exportsEverythingThenOnlyWhatChanged() {
		assertEquals(JsonParser.parseString("""
				{"minecraft:mined":{"minecraft:stone":12,"minecraft:dirt":3},
				"minecraft:custom":{"minecraft:walk_one_cm":1000,"minecraft:play_time":40}}"""), statistics.exportAll());

		set(Stats.BLOCK_MINED.get(Blocks.STONE), 13);
		setCustom(Stats.HORSE_ONE_CM, 234);
		setCustom(Stats.JUMP, 5);
		setCustom(Stats.PLAY_TIME, 80);
		LiveChanges changes = statistics.exportChanges(false).orElseThrow();

		assertEquals(1_234, changes.distanceCm());
		assertEquals(16, changes.blocksMined());
		assertEquals(80, changes.playTimeTicks());
		assertEquals(JsonParser.parseString("""
				{"minecraft:mined":{"minecraft:stone":13},
				"minecraft:custom":{"minecraft:horse_one_cm":234,"minecraft:jump":5,"minecraft:play_time":80}}"""),
				changes.stats());
		assertTrue(statistics.exportChanges(false).isEmpty());
	}

	@Test
	void keepsDurationsForTheNextExport() {
		statistics.exportAll();
		setCustom(Stats.PLAY_TIME, 80);
		setCustom(Stats.TOTAL_WORLD_TIME, 80);
		setCustom(Stats.TIME_SINCE_DEATH, 80);
		setCustom(Stats.TIME_SINCE_REST, 80);
		setCustom(Stats.CROUCH_TIME, 80);

		assertTrue(statistics.exportChanges(false).isEmpty());
		assertEquals(JsonParser.parseString("""
				{"minecraft:custom":{"minecraft:play_time":80,"minecraft:total_world_time":80,
				"minecraft:time_since_death":80,"minecraft:time_since_rest":80,"minecraft:sneak_time":80}}"""),
				statistics.exportChanges(true).orElseThrow().stats());
	}

	@Test
	void exportsANewStatisticEvenAtZero() {
		statistics.exportAll();
		setCustom(Stats.DEATHS, 0);
		assertEquals(JsonParser.parseString("{\"minecraft:custom\":{\"minecraft:deaths\":0}}"),
				statistics.exportChanges(false).orElseThrow().stats());
	}

	private void setCustom(Identifier identifier, int value) {
		set(Stats.CUSTOM.get(identifier), value);
	}

	private void set(Stat<?> stat, int value) {
		counter.setValue(null, stat, value);
	}
}
