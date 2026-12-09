package io.github.trini3.tff.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

/** The {@code "tracer"} object of an ammo file. */
class TracerTest {
	private static AmmoDefinition.Tracer parse(String json) {
		return AmmoDefinition.Tracer.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(json)).getOrThrow();
	}

	@Test
	void emptyObjectIsARedOrangeTracer() {
		AmmoDefinition.Tracer tracer = parse("{}");
		assertEquals(AmmoDefinition.Tracer.DEFAULT, tracer);
		assertEquals(0xFF4A1C, tracer.color() & 0xFFFFFF);
		assertEquals(9, tracer.light());
	}

	@Test
	void readsEveryField() {
		AmmoDefinition.Tracer tracer = parse("{\"color\": \"#40FF60\", \"length\": 6, \"size\": 1.5, \"light\": 12, \"burn_ticks\": 30}");
		assertEquals(0x40FF60, tracer.color() & 0xFFFFFF);
		assertEquals(6f, tracer.length());
		assertEquals(1.5f, tracer.size());
		assertEquals(12, tracer.light());
		assertEquals(30, tracer.burnTicks());
	}

	@Test
	void lightIsALightLevel() {
		assertTrue(AmmoDefinition.Tracer.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"light\": 16}")).isError());
		assertEquals(0, parse("{\"light\": 0}").light(), "0 means no light");
	}

	@Test
	void burnsForTheWholeFlightUnlessGivenBurnTicks() {
		assertTrue(parse("{}").burning(1000f));
		AmmoDefinition.Tracer tracer = parse("{\"burn_ticks\": 30}");
		assertTrue(tracer.burning(29.9f));
		assertFalse(tracer.burning(30f));
	}
}
