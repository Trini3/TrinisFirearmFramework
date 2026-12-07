package io.github.trini3.tff.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import io.github.trini3.tff.registry.TffRegistries;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import org.junit.jupiter.api.Test;

/** {@link GunState}: mixed loads, the manual action and end step parts, and saving; the game tests cover the rules that use them. */
class GunStateTest {
	private static final ResourceKey<AmmoDefinition> ROUND = ResourceKey.create(TffRegistries.AMMO, Identifier.fromNamespaceAndPath("mosin", "762x54r"));
	private static final ResourceKey<AmmoDefinition> TRACER = ResourceKey.create(TffRegistries.AMMO, Identifier.fromNamespaceAndPath("mosin", "762x54r_tracer"));
	private static final GunState LOADED = GunState.EMPTY.withCapacity(5).withRounds(5, Optional.of(ROUND));

	private static GunState roundTrip(GunState state) {
		JsonElement json = GunState.CODEC.encodeStart(JsonOps.INSTANCE, state).getOrThrow();
		return GunState.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
	}

	/** Rounds stack like rounds pushed into a magazine: the last ones loaded fire first. */
	@Test
	void mixedRoundsFireLastInFirstOut() {
		GunState state = GunState.EMPTY.withCapacity(5).withRoundsLoaded(ROUND, 2).withRoundsLoaded(TRACER, 3);
		assertEquals(5, state.rounds());
		assertEquals(2, state.rounds(ROUND));
		assertEquals(3, state.rounds(TRACER));
		List<ResourceKey<AmmoDefinition>> fired = new ArrayList<>();
		for (int i = 0; i < 5; i++) {
			fired.add(state.ammo().orElseThrow());
			state = state.withShot(100L + i);
		}
		assertEquals(List.of(TRACER, TRACER, TRACER, ROUND, ROUND), fired);
		assertEquals(0, state.rounds());
		assertTrue(state.ammo().isEmpty());
	}

	@Test
	void roundsOfOneTypeInARowAreOneRun() {
		GunState state = GunState.EMPTY.withCapacity(5).withRoundsLoaded(ROUND, 1).withRoundsLoaded(ROUND, 1).withRoundsLoaded(TRACER, 1);
		assertEquals(List.of(new GunState.Rounds(ROUND, 2), new GunState.Rounds(TRACER, 1)), state.loaded());
		assertEquals(state, GunState.EMPTY.withCapacity(5).withRoundsLoaded(ROUND, 2).withRoundsLoaded(TRACER, 1), "equal loads compare equal");
		assertEquals(state, state.withRoundsLoaded(TRACER, 0), "loading nothing changes nothing");
	}

	/** A smaller capacity (a datapack change) drops the rounds loaded last. */
	@Test
	void smallerCapacityDropsTheTopRounds() {
		GunState state = GunState.EMPTY.withCapacity(5).withRoundsLoaded(ROUND, 2).withRoundsLoaded(TRACER, 3).withCapacity(3);
		assertEquals(List.of(new GunState.Rounds(ROUND, 2), new GunState.Rounds(TRACER, 1)), state.loaded());
		assertEquals(List.of(new GunState.Rounds(ROUND, 1)), state.withCapacity(1).loaded());
	}

	@Test
	void savesMixedRoundsAndTheSelectedAmmo() {
		GunState state = GunState.EMPTY.withCapacity(5).withRoundsLoaded(ROUND, 2).withRoundsLoaded(TRACER, 1).withSelectedAmmo(Optional.of(TRACER));
		GunState loaded = roundTrip(state);
		assertEquals(state.loaded(), loaded.loaded());
		assertEquals(Optional.of(TRACER), loaded.selectedAmmo());
		assertEquals(Optional.of(TRACER), loaded.ammo(), "the tracer fires next");
		assertTrue(roundTrip(GunState.EMPTY).selectedAmmo().isEmpty());
	}

	/** Guns saved by test builds from before mixed loads (one count, one type) keep their rounds. */
	@Test
	void readsTheOldSingleTypeFormat() {
		GunState old = GunState.CODEC.parse(JsonOps.INSTANCE,
			JsonParser.parseString("{\"rounds\": 3, \"ammo\": \"mosin:762x54r\", \"capacity\": 5, \"spent\": true}")).getOrThrow();
		assertEquals(List.of(new GunState.Rounds(ROUND, 3)), old.loaded());
		assertEquals(5, old.capacity());
		assertTrue(old.spent());
		JsonElement saved = GunState.CODEC.encodeStart(JsonOps.INSTANCE, old).getOrThrow();
		assertFalse(saved.getAsJsonObject().has("rounds"), "the old fields are not written back: " + saved);
		assertTrue(saved.getAsJsonObject().has("loaded"));
	}

	@Test
	void aManualActionKeepsTheCaseAfterAShot() {
		GunState shot = LOADED.withShot(100L, true);
		assertEquals(4, shot.rounds());
		assertTrue(shot.spent());
		assertFalse(LOADED.withShot(100L).spent(), "guns that work their own action never hold a case");
	}

	@Test
	void aShotEndsReloadsAndBoltWork() {
		GunState shot = LOADED.withReload(90L, 102L, GunState.END_STEP).withCycle(95L, 111L).withShot(100L, true);
		assertFalse(shot.reloading());
		assertFalse(shot.cycling());
		assertEquals(0, shot.reloadStep());
	}

	@Test
	void workingTheActionRunsFromStartToEnd() {
		GunState cycling = LOADED.withShot(100L, true).withCycle(110L, 126L);
		assertTrue(cycling.cycling());
		assertTrue(cycling.spent(), "the case stays in until the action has been worked");
		assertEquals(0f, cycling.cycleProgress(105f));
		assertEquals(0.5f, cycling.cycleProgress(118f), 1e-6f);
		assertEquals(1f, cycling.cycleProgress(200f));
		GunState done = cycling.withSpent(false).withoutCycle();
		assertFalse(done.cycling());
		assertFalse(done.spent());
		assertEquals(0f, done.cycleProgress(118f));
	}

	@Test
	void theEndStepIsAReloadStep() {
		GunState closing = LOADED.withReload(100L, 112L, GunState.END_STEP);
		assertTrue(closing.reloading());
		assertTrue(closing.inEndStep());
		assertFalse(LOADED.withReload(100L, 112L, 2).inEndStep());
		assertFalse(LOADED.withReload(0L, 0L, GunState.END_STEP).inEndStep(), "not reloading at all");
	}

	/** The case still in the chamber is saved with the stack; the timing of bolt work and reloads is not. */
	@Test
	void savesTheSpentCaseButNotTheTimes() {
		GunState state = LOADED.withShot(100L, true).withCycle(110L, 126L).withReload(110L, 120L, 1);
		GunState loaded = roundTrip(state);
		assertTrue(loaded.spent());
		assertEquals(4, loaded.rounds());
		assertEquals(Optional.of(ROUND), loaded.ammo());
		assertFalse(loaded.cycling());
		assertFalse(loaded.reloading());
		assertFalse(roundTrip(LOADED).spent());
	}
}
