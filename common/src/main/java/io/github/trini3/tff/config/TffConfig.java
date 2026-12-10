package io.github.trini3.tff.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.trini3.tff.Tff;
import io.github.trini3.tff.platform.TffPlatform;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Settings, read from {@code config/tff.json}. The file is written with the defaults the first
 * time, and read again whenever a world or server starts (and on a client joining a server), so
 * edits apply without restarting the game. Fields left out keep their defaults and are added back
 * to the file. Most settings are the server's; {@code tracer_lights} and {@code ammo_display} are
 * each player's own, read from their game's file.
 *
 * @param headshotMultiplier damage multiplier for a bullet that hits a head (1 = no bonus)
 * @param headshotSparks     whether a headshot throws a few critical-hit sparks
 * @param tracerLights       client: whether tracers light up their surroundings (needs
 *                           LambDynamicLights). Off still draws the glowing tracer, only without
 *                           the moving light, which can cost frames
 * @param magazines          whether guns whose definition asks for detachable magazines use them.
 *                           Off, they load rounds straight from the inventory instead, holding
 *                           their definition's {@code capacity}, like guns without magazines
 * @param ammoDisplay        client: whether the ammo display next to the hotbar shows the rounds in
 *                           a held gun or magazine
 */
public record TffConfig(float headshotMultiplier, boolean headshotSparks, boolean tracerLights, boolean magazines, boolean ammoDisplay) {
	public static final String FILE_NAME = "tff.json";
	public static final TffConfig DEFAULT = new TffConfig(1.5f, false, true, true, true);

	// Optional fields with a plain default would leave defaults out of the file, so wrap them in Optional.
	public static final Codec<TffConfig> CODEC = RecordCodecBuilder.create(i -> i.group(
		Codec.floatRange(0f, 100f).optionalFieldOf("headshot_multiplier").forGetter(c -> Optional.of(c.headshotMultiplier())),
		Codec.BOOL.optionalFieldOf("headshot_sparks").forGetter(c -> Optional.of(c.headshotSparks())),
		Codec.BOOL.optionalFieldOf("tracer_lights").forGetter(c -> Optional.of(c.tracerLights())),
		Codec.BOOL.optionalFieldOf("magazines").forGetter(c -> Optional.of(c.magazines())),
		Codec.BOOL.optionalFieldOf("ammo_display").forGetter(c -> Optional.of(c.ammoDisplay()))
	).apply(i, (multiplier, sparks, tracerLights, magazines, ammoDisplay) -> new TffConfig(
		multiplier.orElse(DEFAULT.headshotMultiplier()),
		sparks.orElse(DEFAULT.headshotSparks()),
		tracerLights.orElse(DEFAULT.tracerLights()),
		magazines.orElse(DEFAULT.magazines()),
		ammoDisplay.orElse(DEFAULT.ammoDisplay()))));

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static volatile TffConfig current = DEFAULT;

	/** The settings in use. */
	public static TffConfig get() {
		return current;
	}

	/** Uses {@code config} until the file is read again (for tests, and mods that manage settings themselves). */
	public static void set(TffConfig config) {
		current = config;
	}

	/** {@code this} with {@link #magazines} set. */
	public TffConfig withMagazines(boolean magazines) {
		return new TffConfig(this.headshotMultiplier, this.headshotSparks, this.tracerLights, magazines, this.ammoDisplay);
	}

	/** {@code this} with {@link #ammoDisplay} set. */
	public TffConfig withAmmoDisplay(boolean ammoDisplay) {
		return new TffConfig(this.headshotMultiplier, this.headshotSparks, this.tracerLights, this.magazines, ammoDisplay);
	}

	/** Reads {@code tff.json} from the loader's config folder. */
	public static void load() {
		current = load(TffPlatform.INSTANCE.configDir().resolve(FILE_NAME));
		Tff.LOGGER.info("Headshot multiplier {}, sparks {}, tracer lights {}, magazines {}, ammo display {}", current.headshotMultiplier(),
			current.headshotSparks() ? "on" : "off", current.tracerLights() ? "on" : "off", current.magazines() ? "on" : "off",
			current.ammoDisplay() ? "on" : "off");
	}

	/**
	 * Reads the config at {@code file}, creating it with the defaults if it is missing or empty. A
	 * file that can't be read keeps its contents and the defaults are used, so a typo never wipes a
	 * setting.
	 */
	public static TffConfig load(Path file) {
		if (!Files.exists(file)) {
			write(file, DEFAULT);
			return DEFAULT;
		}
		JsonElement json;
		try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
			json = JsonParser.parseReader(reader);
		} catch (IOException | RuntimeException e) {
			Tff.LOGGER.warn("Could not read {}, using the default settings: {}", file, e.getMessage());
			return DEFAULT;
		}
		if (json.isJsonNull()) {
			// An empty file: start it over.
			write(file, DEFAULT);
			return DEFAULT;
		}
		var result = CODEC.parse(JsonOps.INSTANCE, json);
		if (result.isError()) {
			Tff.LOGGER.warn("Invalid {}, using the default settings: {}", file, result.error().map(e -> e.message()).orElse("?"));
			return DEFAULT;
		}
		TffConfig config = result.getOrThrow();
		JsonElement complete = CODEC.encodeStart(JsonOps.INSTANCE, config).getOrThrow();
		if (json.isJsonObject() && !json.getAsJsonObject().keySet().containsAll(complete.getAsJsonObject().keySet())) {
			// Add settings from a newer version, keeping the values that are there.
			JsonElement merged = json.deepCopy();
			complete.getAsJsonObject().entrySet().forEach(e -> {
				if (!merged.getAsJsonObject().has(e.getKey())) {
					merged.getAsJsonObject().add(e.getKey(), e.getValue());
				}
			});
			writeJson(file, merged);
		}
		return config;
	}

	private static void write(Path file, TffConfig config) {
		writeJson(file, CODEC.encodeStart(JsonOps.INSTANCE, config).getOrThrow());
	}

	private static void writeJson(Path file, JsonElement json) {
		try {
			Files.createDirectories(file.getParent());
			Files.writeString(file, GSON.toJson(json) + "\n", StandardCharsets.UTF_8);
		} catch (IOException e) {
			Tff.LOGGER.warn("Could not write {}: {}", file, e.getMessage());
		}
	}
}
