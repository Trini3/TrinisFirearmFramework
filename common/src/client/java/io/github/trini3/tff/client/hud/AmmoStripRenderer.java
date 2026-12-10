package io.github.trini3.tff.client.hud;

import io.github.trini3.tff.Tff;
import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.data.Round;
import io.github.trini3.tff.gun.AmmoStrip;
import io.github.trini3.tff.registry.TffRegistries;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.HolderLookup;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.ARGB;
import org.jspecify.annotations.Nullable;

/**
 * Draws an {@link AmmoStrip} with the ammo's GUI sprites (see {@link AmmoDefinition.HudSprite}):
 * a frame like the hotbar's around a row of places, each an empty socket with its round in it, a
 * faded round where the next reload puts one, and a marker over the next round to fire. Rounds of
 * tracer ammo get their tip tinted with the round's tracer colour. A gun fed by magazines has its
 * chamber on the left, set apart from the magazine. More than {@value #ROW} places take two rows;
 * past {@value #MOST_SHOWN}, only {@value #SHORTENED} places from the next round on are drawn
 * (two rows of 10, so the strip still fits beside the hotbar), followed by the count.
 *
 * <p>Everything is a vanilla GUI sprite blit, so resource packs can redraw any of it.
 */
public final class AmmoStripRenderer {
	public static final Identifier BACKGROUND = Tff.id("hud/ammo/background");
	public static final Identifier NEXT = Tff.id("hud/ammo/next");
	static final int ROW = 16;
	static final int MOST_SHOWN = 32;
	/** Places drawn when there are more than {@link #MOST_SHOWN}. */
	static final int SHORTENED = 20;
	/** Frame edge plus a pixel of room, on every side. */
	private static final int PADDING = 4;
	/** Space between the chamber and the magazine, with a line down its middle. */
	private static final int CHAMBER_GAP = 5;
	private static final int ICON_GAP = 3;
	private static final int ICON = 16;
	private static final int ROW_GAP = 1;
	private static final float PLANNED_ALPHA = 0.35f;
	private static final int DIVIDER = 0xFF646464;
	private static final int TEXT = 0xFFFFFFFF;

	private AmmoStripRenderer() {}

	/** The sprites of one ammo type, and the size of a round. */
	record Sprites(TextureAtlasSprite round, TextureAtlasSprite empty, @Nullable TextureAtlasSprite tip, int ownColor) {
		int width() {
			return this.round.contents().width();
		}

		int height() {
			return this.round.contents().height();
		}
	}

	/**
	 * Where things go in a strip.
	 *
	 * @param from      index of the first place drawn
	 * @param shown     places drawn
	 * @param count     text after the places when not all are drawn (the rounds loaded), or null
	 * @param withIcon  whether the reserve icon is drawn at the right
	 */
	public record Layout(int width, int height, int cellWidth, int cellHeight, int from, int shown, int rows, int columns,
						 boolean chamber, @Nullable String count, boolean withIcon, Map<ResourceKey<AmmoDefinition>, Sprites> sprites) {
		int placesLeft() {
			return PADDING + (this.chamber ? this.cellWidth + CHAMBER_GAP : 0);
		}

		int placesTop() {
			return (this.height - this.placesHeight()) / 2;
		}

		int placesWidth() {
			return this.columns * this.cellWidth;
		}

		int placesHeight() {
			return this.rows * this.cellHeight + (this.rows - 1) * ROW_GAP;
		}
	}

	/** Lays {@code strip} out; {@code withIcon} leaves room for the reserve icon, if the strip has one. */
	public static Layout layout(AmmoStrip strip, HolderLookup.Provider registries, Font font, boolean withIcon) {
		Map<ResourceKey<AmmoDefinition>, Sprites> sprites = new HashMap<>();
		List<ResourceKey<AmmoDefinition>> used = new ArrayList<>();
		strip.ammo().ifPresent(used::add);
		strip.chamber().flatMap(AmmoStrip.Place::shown).ifPresent(round -> used.add(round.ammo()));
		for (AmmoStrip.Place place : strip.places()) {
			place.shown().ifPresent(round -> used.add(round.ammo()));
		}
		int cellWidth = 1;
		int cellHeight = 1;
		for (ResourceKey<AmmoDefinition> key : used) {
			Sprites found = sprites.computeIfAbsent(key, k -> sprites(registries, k));
			cellWidth = Math.max(cellWidth, found.width());
			cellHeight = Math.max(cellHeight, found.height());
		}
		int from = 0;
		int shown = strip.places().size();
		String count = null;
		if (shown > MOST_SHOWN) {
			// Too many to draw: the places from the next round on, and how many rounds there are.
			from = strip.next().orElse(shown);
			from = Math.max(0, Math.min(from, shown - SHORTENED));
			shown = SHORTENED;
			count = strip.rounds() + "/" + strip.capacity();
		}
		int rows = shown > ROW ? 2 : 1;
		// No places (a gun fed by magazines without one in) leaves just the chamber and the icon.
		int columns = (shown + rows - 1) / rows;
		boolean chamber = strip.chamber().isPresent();
		boolean icon = withIcon && strip.reserve().isPresent();
		int width = PADDING + (chamber ? cellWidth + CHAMBER_GAP : 0) + columns * cellWidth
			+ (count != null ? ICON_GAP + font.width(count) : 0) + (icon ? ICON_GAP + ICON : 0) + PADDING;
		int placesHeight = rows * cellHeight + (rows - 1) * ROW_GAP;
		int height = Math.max(placesHeight, icon ? ICON : 0) + 2 * PADDING;
		height = Math.max(height, 22);
		return new Layout(width, height, cellWidth, cellHeight, from, shown, rows, columns, chamber, count, icon, sprites);
	}

	/** Draws {@code strip} with its frame at {@code x}, {@code y} (its top left). */
	public static void extract(GuiGraphicsExtractor graphics, Font font, AmmoStrip strip, Layout layout, int x, int y) {
		graphics.blitSprite(RenderPipelines.GUI_TEXTURED, BACKGROUND, x, y, layout.width(), layout.height());
		int placesX = x + layout.placesLeft();
		int placesY = y + layout.placesTop();
		ResourceKey<AmmoDefinition> fallback = strip.ammo().orElse(null);
		OptionalInt next = strip.next();
		int nextX = Integer.MIN_VALUE;
		int nextY = y;
		if (strip.chamber().isPresent()) {
			int chamberX = x + PADDING;
			int chamberY = y + (layout.height() - layout.cellHeight()) / 2;
			place(graphics, layout, strip.chamber().get(), fallback, chamberX, chamberY);
			int line = chamberX + layout.cellWidth() + CHAMBER_GAP / 2;
			graphics.fill(line, y + PADDING, line + 1, y + layout.height() - PADDING, DIVIDER);
			if (next.isPresent() && next.getAsInt() < 0) {
				nextX = chamberX;
			}
		}
		for (int i = 0; i < layout.shown(); i++) {
			int index = layout.from() + i;
			int column = i % layout.columns();
			int row = i / layout.columns();
			int cellX = placesX + column * layout.cellWidth();
			int cellY = placesY + row * (layout.cellHeight() + ROW_GAP);
			place(graphics, layout, strip.places().get(index), fallback, cellX, cellY);
			if (next.isPresent() && next.getAsInt() == index) {
				nextX = cellX;
				nextY = row == 0 ? y : cellY - 1;
			}
		}
		int after = placesX + layout.placesWidth();
		if (layout.count() != null) {
			graphics.text(font, layout.count(), after + ICON_GAP, y + (layout.height() - font.lineHeight) / 2 + 1, TEXT, true);
			after += ICON_GAP + font.width(layout.count());
		}
		if (layout.withIcon()) {
			AmmoStrip.Reserve reserve = strip.reserve().orElseThrow();
			int iconX = after + ICON_GAP;
			int iconY = y + (layout.height() - ICON) / 2;
			graphics.item(reserve.icon(), iconX, iconY);
			graphics.itemDecorations(font, reserve.icon(), iconX, iconY, reserve.count() == AmmoStrip.Reserve.FREE ? "" : Integer.toString(reserve.count()));
		}
		if (nextX != Integer.MIN_VALUE) {
			TextureAtlasSprite marker = guiAtlas().getSprite(NEXT);
			int width = marker.contents().width();
			graphics.blitSprite(RenderPipelines.GUI_TEXTURED, NEXT, nextX + (layout.cellWidth() - width) / 2, nextY - 2, width, marker.contents().height());
		}
	}

	/** One place: its socket, then its round, or faded, the round the next reload puts there. */
	private static void place(GuiGraphicsExtractor graphics, Layout layout, AmmoStrip.Place place, @Nullable ResourceKey<AmmoDefinition> fallback,
							  int cellX, int cellY) {
		Optional<Round> shown = place.shown();
		ResourceKey<AmmoDefinition> key = shown.map(Round::ammo).orElse(fallback);
		Sprites sprites = key == null ? null : layout.sprites().get(key);
		if (sprites == null) {
			return;
		}
		int x = cellX + (layout.cellWidth() - sprites.width()) / 2;
		int y = cellY + layout.cellHeight() - sprites.height();
		blit(graphics, sprites.empty(), x, y, -1);
		if (shown.isEmpty()) {
			return;
		}
		float alpha = place.loaded() ? 1f : PLANNED_ALPHA;
		blit(graphics, sprites.round(), x, y, ARGB.white(alpha));
		if (sprites.tip() != null) {
			int rgb = shown.get().color().orElse(sprites.ownColor());
			blit(graphics, sprites.tip(), x, y, ARGB.color(Math.round(alpha * 255), rgb));
		}
	}

	private static void blit(GuiGraphicsExtractor graphics, TextureAtlasSprite sprite, int x, int y, int color) {
		graphics.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, x, y, sprite.contents().width(), sprite.contents().height(), color);
	}

	/**
	 * The sprites of {@code key}'s ammo, falling back to the framework's rifle round for ones the
	 * resource packs don't have. Only tracer ammo gets a tip.
	 */
	private static Sprites sprites(HolderLookup.Provider registries, ResourceKey<AmmoDefinition> key) {
		TextureAtlas atlas = guiAtlas();
		Optional<AmmoDefinition> ammo = TffRegistries.ammo(registries, key);
		AmmoDefinition.HudSprite wanted = ammo.map(AmmoDefinition::hudSprite).orElse(AmmoDefinition.HudSprite.DEFAULT);
		AmmoDefinition.HudSprite fallback = AmmoDefinition.HudSprite.DEFAULT;
		TextureAtlasSprite round = sprite(atlas, wanted.sprite()).orElseGet(() -> atlas.getSprite(fallback.sprite()));
		TextureAtlasSprite empty = sprite(atlas, wanted.emptySprite()).orElseGet(() -> atlas.getSprite(fallback.emptySprite()));
		Optional<AmmoDefinition.Tracer> tracer = ammo.flatMap(AmmoDefinition::tracer);
		TextureAtlasSprite tip = tracer.isPresent() ? sprite(atlas, wanted.tipSprite()).orElse(null) : null;
		return new Sprites(round, empty, tip, tracer.map(AmmoDefinition.Tracer::rgb).orElse(0xFFFFFF));
	}

	private static Optional<TextureAtlasSprite> sprite(TextureAtlas atlas, Identifier id) {
		TextureAtlasSprite sprite = atlas.getSprite(id);
		return sprite == atlas.missingSprite() ? Optional.empty() : Optional.of(sprite);
	}

	private static TextureAtlas guiAtlas() {
		return Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.GUI);
	}
}
