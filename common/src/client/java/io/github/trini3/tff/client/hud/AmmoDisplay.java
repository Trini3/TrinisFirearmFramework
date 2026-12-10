package io.github.trini3.tff.client.hud;

import io.github.trini3.tff.client.ClientClock;
import io.github.trini3.tff.client.gun.LocalGun;
import io.github.trini3.tff.config.TffConfig;
import io.github.trini3.tff.data.GunDefinition;
import io.github.trini3.tff.data.GunState;
import io.github.trini3.tff.gun.AmmoStrip;
import io.github.trini3.tff.gun.GunItem;
import io.github.trini3.tff.gun.MagazineItem;
import java.util.Optional;
import net.minecraft.client.AttackIndicatorStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

/**
 * The ammo display: next to the hotbar, on the right, the rounds in the gun in the main hand, in
 * firing order (see {@link AmmoStrip}), with what the player carries to reload with; or the
 * rounds in a magazine held in either hand. Drawn with the hotbar, so it hides with the HUD.
 * {@code ammo_display} in the config turns it off.
 */
public final class AmmoDisplay {
	/** Room for the off hand slot or the attack indicator, which vanilla draws right of the hotbar. */
	private static final int BESIDE_HOTBAR = 91 + 29 + 2;
	private static final int EDGE = 2;

	private static @Nullable Cached cached;

	private AmmoDisplay() {}

	private record Cached(long tick, ItemStack stack, GunState state, AmmoStrip strip) {}

	/** Draws the display, if the player holds a gun or a magazine (called after the hotbar). */
	public static void extract(GuiGraphicsExtractor graphics) {
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer player = mc.player;
		if (player == null || !TffConfig.get().ammoDisplay()) {
			return;
		}
		Optional<AmmoStrip> strip = strip(player);
		if (strip.isEmpty() || strip.get().chamber().isEmpty() && strip.get().places().isEmpty() && strip.get().reserve().isEmpty()) {
			return;
		}
		AmmoStripRenderer.Layout layout = AmmoStripRenderer.layout(strip.get(), player.registryAccess(), mc.font, true);
		int center = graphics.guiWidth() / 2;
		boolean rightSideUsed = player.getMainArm() == HumanoidArm.LEFT || mc.options.attackIndicator().get() == AttackIndicatorStatus.HOTBAR;
		int x = center + (rightSideUsed ? BESIDE_HOTBAR : 91 + 6);
		int y = graphics.guiHeight() - layout.height();
		if (x + layout.width() > graphics.guiWidth() - EDGE) {
			x = graphics.guiWidth() - EDGE - layout.width();
		}
		if (x < center + 91 + EDGE) {
			// No room beside the hotbar: up in the corner, clear of the health and food rows.
			x = graphics.guiWidth() - EDGE - layout.width();
			y = graphics.guiHeight() - 60 - layout.height();
		}
		AmmoStripRenderer.extract(graphics, mc.font, strip.get(), layout, x, y);
	}

	/** What the display shows for the player now: the main-hand gun, else a held magazine. */
	public static Optional<AmmoStrip> strip(LocalPlayer player) {
		ItemStack main = player.getMainHandItem();
		if (GunItem.isGun(main)) {
			Optional<GunDefinition> gun = GunItem.definition(main, player.registryAccess());
			if (gun.isEmpty()) {
				return Optional.empty();
			}
			GunState state = GunItem.state(main);
			if (LocalGun.tracks(main)) {
				state = LocalGun.shownState(state);
			}
			long tick = ClientClock.ticks();
			Cached last = cached;
			if (last != null && last.tick() == tick && last.stack() == main && last.state().equals(state)) {
				return Optional.of(last.strip());
			}
			AmmoStrip strip = AmmoStrip.forGun(player, gun.get(), state, player.registryAccess());
			cached = new Cached(tick, main, state, strip);
			return Optional.of(strip);
		}
		for (InteractionHand hand : InteractionHand.values()) {
			ItemStack stack = player.getItemInHand(hand);
			if (stack.getItem() instanceof MagazineItem) {
				return AmmoStrip.forMagazine(player, hand, stack, player.registryAccess());
			}
		}
		return Optional.empty();
	}
}
