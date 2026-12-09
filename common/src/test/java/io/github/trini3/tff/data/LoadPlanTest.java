package io.github.trini3.tff.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import io.github.trini3.tff.registry.TffRegistries;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import org.junit.jupiter.api.Test;

/** {@link LoadPlan} and {@link Round}: which round goes where, the shapes plans take, and how they are written. */
class LoadPlanTest {
	private static final ResourceKey<AmmoDefinition> BALL_AMMO = ResourceKey.create(TffRegistries.AMMO, Identifier.fromNamespaceAndPath("mosin", "762x54r"));
	private static final ResourceKey<AmmoDefinition> TRACER_AMMO = ResourceKey.create(TffRegistries.AMMO, Identifier.fromNamespaceAndPath("mosin", "762x54r_tracer"));
	private static final Round BALL = new Round(BALL_AMMO);
	private static final Round TRACER = new Round(TRACER_AMMO);
	private static final Round GREEN = new Round(TRACER_AMMO, Optional.of(0x3AFF4A));

	/** What a full gun of {@code capacity} fires with {@code plan}, first shot first. */
	private static List<Round> firingOrder(LoadPlan plan, int capacity) {
		List<Round> order = new ArrayList<>();
		for (int position = capacity - 1; position >= 0; position--) {
			order.add(plan.at(position, capacity).orElseThrow());
		}
		return order;
	}

	@Test
	void theFirstEntryIsTheFirstShotFromAFullGun() {
		LoadPlan plan = LoadPlan.every(3, TRACER, BALL);
		assertEquals(List.of(BALL, BALL, TRACER), plan.rounds());
		assertEquals(List.of(BALL, BALL, TRACER, BALL, BALL), firingOrder(plan, 5));
		assertEquals(List.of(BALL, BALL, TRACER, BALL, BALL, TRACER, BALL), firingOrder(plan, 7));
		assertEquals(Optional.of(TRACER), plan.at(2, 5), "the third round from the top");
	}

	@Test
	void theDefaultPlanPutsNothingAnywhere() {
		assertTrue(LoadPlan.DEFAULT.isDefault());
		assertTrue(LoadPlan.DEFAULT.at(0, 5).isEmpty());
	}

	@Test
	void everyOneIsOnlyTracers() {
		assertEquals(LoadPlan.of(GREEN), LoadPlan.every(1, GREEN, BALL));
	}

	@Test
	void recognisesARoundEveryNRounds() {
		assertEquals(Optional.of(new LoadPlan.Every(4, GREEN, BALL)), LoadPlan.every(4, GREEN, BALL).asEvery());
		assertTrue(LoadPlan.of(BALL).asEvery().isEmpty(), "one kind");
		assertTrue(new LoadPlan(List.of(BALL, TRACER, BALL)).asEvery().isEmpty(), "not all the same but the last");
		assertTrue(new LoadPlan(List.of(BALL, BALL)).asEvery().isEmpty(), "all the same");
	}

	@Test
	void aPlanThatRepeatsItselfIsShortened() {
		assertEquals(new LoadPlan(List.of(BALL, GREEN)), new LoadPlan(List.of(BALL, GREEN, BALL, GREEN, BALL, GREEN)).simplified());
		assertEquals(LoadPlan.of(BALL), new LoadPlan(List.of(BALL, BALL, BALL)).simplified());
		LoadPlan lastTracer = new LoadPlan(List.of(BALL, BALL, BALL, BALL, TRACER));
		assertEquals(lastTracer, lastTracer.simplified());
		assertEquals(List.of(BALL, GREEN), new LoadPlan(List.of(BALL, GREEN, BALL, TRACER, BALL, GREEN)).kinds().subList(0, 2));
	}

	@Test
	void coloursAreSixHexDigits() {
		assertEquals(Optional.of(0x3AFF4A), new Round(TRACER_AMMO, Optional.of(0xFF3AFF4A)).color(), "alpha is dropped");
		assertEquals(GREEN, Round.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"ammo\": \"mosin:762x54r_tracer\", \"color\": \"#3AFF4A\"}")).getOrThrow());
		assertEquals(BALL, Round.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("\"mosin:762x54r\"")).getOrThrow());
		assertEquals("\"mosin:762x54r\"", Round.CODEC.encodeStart(JsonOps.INSTANCE, BALL).getOrThrow().toString(), "a round in its own colour is just the id");
		assertEquals("{\"ammo\":\"mosin:762x54r_tracer\",\"color\":\"#3aff4a\"}", Round.CODEC.encodeStart(JsonOps.INSTANCE, GREEN).getOrThrow().toString());
	}

	private static LoadPlan.Preset preset(String json) {
		return LoadPlan.Preset.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(json)).getOrThrow();
	}

	@Test
	void readyMadeLoadsAreWrittenAsEveryOrAsRounds() {
		LoadPlan.Preset every = preset("{\"every\": 3, \"tracer\": {\"ammo\": \"mosin:762x54r_tracer\", \"color\": \"#3AFF4A\"}, \"fill\": \"mosin:762x54r\"}");
		assertEquals(LoadPlan.every(3, GREEN, BALL), every.plan());
		assertTrue(every.name().isEmpty());
		// (Names are text components, which need the game's registries: the game tests read the Mosin's named load.)
		LoadPlan.Preset rounds = preset("{\"rounds\": [\"mosin:762x54r\", \"mosin:762x54r\", \"mosin:762x54r_tracer\"]}");
		assertEquals(new LoadPlan(List.of(BALL, BALL, TRACER)), rounds.plan());
		LoadPlan.Preset written = LoadPlan.Preset.CODEC.parse(JsonOps.INSTANCE, LoadPlan.Preset.CODEC.encodeStart(JsonOps.INSTANCE, every).getOrThrow()).getOrThrow();
		assertEquals(every, written, "writes back as rounds and reads the same");
	}

	@Test
	void aReadyMadeLoadNeedsRoundsOrEvery() {
		for (String bad : List.of("{}", "{\"every\": 3, \"fill\": \"mosin:762x54r\"}", "{\"every\": 3, \"tracer\": \"mosin:762x54r_tracer\"}",
			"{\"rounds\": []}", "{\"rounds\": [\"mosin:762x54r\"], \"every\": 2, \"tracer\": \"mosin:762x54r_tracer\", \"fill\": \"mosin:762x54r\"}")) {
			assertTrue(LoadPlan.Preset.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(bad)).isError(), bad);
		}
	}
}
