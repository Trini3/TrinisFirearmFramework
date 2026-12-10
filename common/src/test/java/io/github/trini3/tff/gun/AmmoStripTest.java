package io.github.trini3.tff.gun;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.data.GunState;
import io.github.trini3.tff.data.LoadPlan;
import io.github.trini3.tff.data.Round;
import io.github.trini3.tff.registry.TffRegistries;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import org.junit.jupiter.api.Test;

/** {@link AmmoStrip}: where the ammo display puts each round, and how ammo picks its sprites. */
class AmmoStripTest {
	private static final ResourceKey<AmmoDefinition> BALL_AMMO = ResourceKey.create(TffRegistries.AMMO, Identifier.fromNamespaceAndPath("mosin", "762x54r"));
	private static final ResourceKey<AmmoDefinition> TRACER_AMMO = ResourceKey.create(TffRegistries.AMMO, Identifier.fromNamespaceAndPath("mosin", "762x54r_tracer"));
	private static final Round BALL = new Round(BALL_AMMO);
	private static final Round TRACER = new Round(TRACER_AMMO);
	private static final Round GREEN = new Round(TRACER_AMMO, Optional.of(0x3AFF4A));

	private static List<Optional<Round>> loaded(List<AmmoStrip.Place> places) {
		return places.stream().map(AmmoStrip.Place::round).toList();
	}

	private static List<Optional<Round>> planned(List<AmmoStrip.Place> places) {
		return places.stream().map(AmmoStrip.Place::planned).toList();
	}

	/** The top of the gun is on the left: fired rounds leave empty places there, and the next round is the leftmost one left. */
	@Test
	void theNextRoundIsTheLeftmostLoadedOne() {
		// Bottom first: ball, green, ball. A full gun of five would fire the last ball first.
		List<GunState.Rounds> loaded = List.of(new GunState.Rounds(BALL, 1), new GunState.Rounds(GREEN, 1), new GunState.Rounds(BALL, 1));
		List<AmmoStrip.Place> places = AmmoStrip.places(loaded, 5, LoadPlan.DEFAULT);
		assertEquals(List.of(Optional.empty(), Optional.empty(), Optional.of(BALL), Optional.of(GREEN), Optional.of(BALL)), loaded(places));
		AmmoStrip strip = new AmmoStrip(Optional.empty(), places, Optional.of(BALL_AMMO), Optional.empty());
		assertEquals(OptionalInt.of(2), strip.next());
		assertEquals(3, strip.rounds());
		assertEquals(5, strip.capacity());
	}

	/** Empty places show what the load plan puts there on the next reload, in the places it goes. */
	@Test
	void emptyPlacesShowThePlan() {
		List<AmmoStrip.Place> places = AmmoStrip.places(List.of(new GunState.Rounds(BALL, 3)), 5, LoadPlan.every(2, GREEN, BALL));
		// A full gun fires ball, green, ball, green, ball: the two places on top get ball and green.
		assertEquals(List.of(Optional.of(BALL), Optional.of(GREEN), Optional.empty(), Optional.empty(), Optional.empty()), planned(places));
		assertEquals(List.of(Optional.empty(), Optional.empty(), Optional.of(BALL), Optional.of(BALL), Optional.of(BALL)), loaded(places));
		assertEquals(Optional.of(GREEN), places.get(1).shown());
		assertFalse(places.get(1).loaded());
	}

	/** A gun holding more than its capacity (a datapack shrank it) gets a place for every round. */
	@Test
	void everyRoundGetsAPlace() {
		List<AmmoStrip.Place> places = AmmoStrip.places(List.of(new GunState.Rounds(TRACER, 4)), 2, LoadPlan.DEFAULT);
		assertEquals(4, places.size());
		assertTrue(places.stream().allMatch(AmmoStrip.Place::loaded));
	}

	/** The chambered round of a gun fed by magazines fires first. */
	@Test
	void theChamberedRoundIsNext() {
		AmmoStrip strip = new AmmoStrip(Optional.of(AmmoStrip.Place.of(TRACER)), AmmoStrip.places(List.of(new GunState.Rounds(BALL, 2)), 3, LoadPlan.DEFAULT),
			Optional.of(BALL_AMMO), Optional.empty());
		assertEquals(OptionalInt.of(-1), strip.next());
		assertEquals(3, strip.rounds());
		assertEquals(4, strip.capacity());
		AmmoStrip empty = new AmmoStrip(Optional.of(AmmoStrip.Place.EMPTY), AmmoStrip.places(List.of(), 3, LoadPlan.DEFAULT), Optional.of(BALL_AMMO),
			Optional.empty());
		assertEquals(OptionalInt.empty(), empty.next(), "nothing to fire");
	}

	/** The load plan screen's picture of a full gun. */
	@Test
	void aPlanFillsEveryPlace() {
		AmmoStrip strip = AmmoStrip.forPlan(LoadPlan.every(3, GREEN, BALL), 7, BALL);
		assertEquals(List.of(Optional.of(BALL), Optional.of(BALL), Optional.of(GREEN), Optional.of(BALL), Optional.of(BALL), Optional.of(GREEN), Optional.of(BALL)),
			loaded(strip.places()));
		assertEquals(OptionalInt.of(0), strip.next());
		assertEquals(List.of(Optional.of(TRACER), Optional.of(TRACER)), loaded(AmmoStrip.forPlan(LoadPlan.DEFAULT, 2, TRACER).places()),
			"the default plan fills with the fallback");
	}

	/** {@code hud_sprite} is a sprite id, or an object naming each sprite. */
	@Test
	void hudSpritesAreReadBothWays() {
		AmmoDefinition.HudSprite plain = AmmoDefinition.HudSprite.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("\"tff:hud/ammo/shotgun_shell\""))
			.getOrThrow();
		assertEquals(Identifier.fromNamespaceAndPath("tff", "hud/ammo/shotgun_shell_empty"), plain.emptySprite());
		assertEquals(Identifier.fromNamespaceAndPath("tff", "hud/ammo/shotgun_shell_tip"), plain.tipSprite());
		assertEquals("\"tff:hud/ammo/shotgun_shell\"", AmmoDefinition.HudSprite.CODEC.encodeStart(JsonOps.INSTANCE, plain).getOrThrow().toString(),
			"written back as the plain id");

		AmmoDefinition.HudSprite full = AmmoDefinition.HudSprite.CODEC.parse(JsonOps.INSTANCE,
			JsonParser.parseString("{\"sprite\": \"pack:round\", \"empty\": \"pack:socket\"}")).getOrThrow();
		assertEquals(Identifier.fromNamespaceAndPath("pack", "round"), full.sprite());
		assertEquals(Identifier.fromNamespaceAndPath("pack", "socket"), full.emptySprite());
		assertEquals(Identifier.fromNamespaceAndPath("pack", "round_tip"), full.tipSprite(), "the tip defaults to the round's id");
		assertEquals(full, AmmoDefinition.HudSprite.CODEC.parse(JsonOps.INSTANCE, AmmoDefinition.HudSprite.CODEC.encodeStart(JsonOps.INSTANCE, full).getOrThrow())
			.getOrThrow());
	}
}
