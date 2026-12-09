package io.github.trini3.tff.gun;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** Colour names come from the hue, so any colour a pack or recipe picks gets a sensible word. */
class RoundNamesTest {
	@Test
	void namesTheDyeRecipeColours() {
		assertEquals("green", RoundNames.colorWord(0x3AFF4A));
		assertEquals("yellow", RoundNames.colorWord(0xFFD83A));
		assertEquals("orange", RoundNames.colorWord(0xFF8C1A));
		assertEquals("white", RoundNames.colorWord(0xF4F6FF));
		assertEquals("blue", RoundNames.colorWord(0x3A6AFF));
		assertEquals("cyan", RoundNames.colorWord(0x2EF0FF));
		assertEquals("purple", RoundNames.colorWord(0xA64AFF));
		assertEquals("pink", RoundNames.colorWord(0xFF7AB8));
		assertEquals("red", RoundNames.colorWord(0xFF4A1C), "the default red-orange");
	}

	@Test
	void paleAndGreyColoursAreWhite() {
		assertEquals("white", RoundNames.colorWord(0xFFFFFF));
		assertEquals("white", RoundNames.colorWord(0x808080));
		assertEquals("white", RoundNames.colorWord(0x000000));
	}
}
