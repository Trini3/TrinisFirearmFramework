package io.github.trini3.tff.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import io.github.trini3.tff.registry.TffRegistries;
import java.util.Optional;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import org.junit.jupiter.api.Test;

/** The manual action and end step parts of {@link GunState}; the game tests cover the rules that use them. */
class GunStateTest {
	private static final ResourceKey<AmmoDefinition> ROUND = ResourceKey.create(TffRegistries.AMMO, Identifier.fromNamespaceAndPath("mosin", "762x54r"));
	private static final GunState LOADED = GunState.EMPTY.withCapacity(5).withRounds(5, Optional.of(ROUND));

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
		JsonElement json = GunState.CODEC.encodeStart(JsonOps.INSTANCE, state).getOrThrow();
		GunState loaded = GunState.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
		assertTrue(loaded.spent());
		assertEquals(4, loaded.rounds());
		assertEquals(Optional.of(ROUND), loaded.ammo());
		assertFalse(loaded.cycling());
		assertFalse(loaded.reloading());
		assertFalse(GunState.CODEC.parse(JsonOps.INSTANCE, GunState.CODEC.encodeStart(JsonOps.INSTANCE, LOADED).getOrThrow()).getOrThrow().spent());
	}
}
