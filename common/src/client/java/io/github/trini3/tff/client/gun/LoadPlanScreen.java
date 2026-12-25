package io.github.trini3.tff.client.gun;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.trini3.tff.data.GunDefinition;
import io.github.trini3.tff.data.GunState;
import io.github.trini3.tff.data.LoadPlan;
import io.github.trini3.tff.data.Round;
import io.github.trini3.tff.client.hud.AmmoStripRenderer;
import io.github.trini3.tff.gun.AmmoStrip;
import io.github.trini3.tff.gun.GunItem;
import io.github.trini3.tff.gun.GunLogic;
import io.github.trini3.tff.gun.RoundNames;
import io.github.trini3.tff.registry.TffComponents;
import io.github.trini3.tff.registry.TffRegistries;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;

/**
 * The load plan screen (the load plan key, M): sets the order reloads of the main-hand gun load
 * rounds in. Three ways to make a plan:
 * <ul>
 *   <li>one kind: every round the same</li>
 *   <li>every N: one kind of round (a tracer) every N rounds, another kind in between</li>
 *   <li>custom: any order, slot by slot, up to the gun's capacity (at most {@link #MAX_SLOTS})</li>
 * </ul>
 * Round buttons go to the next kind on a left click and back on a right click. The bottom row
 * shows what a full gun fires, in order. Done sends the plan to the server as the gun's custom
 * plan, which the switch-ammo key then also offers.
 */
public class LoadPlanScreen extends Screen {
	/** Most slots a custom plan made here can have (two rows). */
	public static final int MAX_SLOTS = 30;
	private static final int SLOTS_PER_ROW = 15;
	private static final int PANEL_WIDTH = 304;
	private static final int PANEL_HEIGHT = 196;
	/** Where labels start, and where the controls next to them start, from the middle of the screen. */
	private static final int LABEL_X = -146;
	private static final int CONTROL_X = -74;
	private static final int ROUND_WIDTH = 220;
	private static final int TEXT = 0xFFFFFFFF;
	private static final int LABEL = 0xFFA0A0A0;
	private static final int PANEL = 0xF0101010;
	private static final int PANEL_EDGE = 0xFF505050;

	public enum Mode {
		ONE("one"),
		EVERY("every"),
		CUSTOM("custom");

		private final Component label;

		Mode(String name) {
			this.label = Component.translatable("screen.tff.load_plan.mode." + name);
		}
	}

	private final LocalPlayer player;
	private final GunDefinition gun;
	private final ResourceKey<GunDefinition> gunKey;
	private final HolderLookup.Provider registries;
	private final List<Round> kinds;
	/** Places the plan counts for: the gun's, or for a gun fed by magazines, its magazine's (see {@link GunLogic#planCapacity}). */
	private final int capacity;
	private final boolean magazineFed;
	private final int slots;

	private Mode mode;
	private Round one;
	private int every;
	private Round tracer;
	private Round fill;
	private final List<Round> custom = new ArrayList<>();

	private int top;

	/**
	 * @param stack the main-hand gun
	 */
	public LoadPlanScreen(LocalPlayer player, ItemStack stack, GunDefinition gun) {
		super(Component.translatable("screen.tff.load_plan.title", stack.getHoverName()));
		this.player = player;
		this.gun = gun;
		this.gunKey = Objects.requireNonNull(stack.get(TffComponents.GUN.get()));
		this.registries = player.registryAccess();
		GunState state = LocalGun.withPendingPlan(GunItem.state(stack));
		LoadPlan plan = GunLogic.planFor(gun, state.plan(), this.registries);
		this.kinds = kinds(player, gun, plan, state.customPlan(), this.registries);
		this.capacity = Math.max(1, GunLogic.planCapacity(gun, state, this.registries));
		this.magazineFed = state.magazineFed();
		this.slots = Math.min(this.capacity, MAX_SLOTS);

		Round next = plan.isDefault()
			? GunLogic.findAmmo(player, gun, state, this.registries).map(GunLogic.AmmoMatch::round).orElse(this.kinds.getFirst())
			: plan.rounds().getFirst();
		this.one = next;
		this.tracer = this.kinds.stream().filter(this::isTracer).findFirst().orElse(this.kinds.getFirst());
		this.fill = this.kinds.stream().filter(kind -> !this.isTracer(kind)).findFirst().orElse(this.kinds.getLast());
		this.every = Math.min(3, Math.max(2, this.capacity));
		LoadPlan shown = plan.isDefault() ? LoadPlan.of(next) : plan;
		for (int shot = 0; shot < this.slots; shot++) {
			this.custom.add(shown.forShot(shot).orElse(next));
		}
		Optional<LoadPlan.Every> asEvery = plan.asEvery();
		if (plan.size() <= 1) {
			this.mode = Mode.ONE;
		} else if (asEvery.isPresent()) {
			this.mode = Mode.EVERY;
			this.every = asEvery.get().every();
			this.tracer = asEvery.get().tracer();
			this.fill = asEvery.get().fill();
		} else {
			this.mode = Mode.CUSTOM;
			this.custom.clear();
			this.custom.addAll(plan.rounds().subList(0, Math.min(plan.size(), this.slots)));
		}
	}

	/**
	 * The kinds of round to pick from: every kind the gun offers, the kinds the player carries,
	 * and any others the current plans use, grouped by ammo type in the definition's order.
	 */
	private static List<Round> kinds(LocalPlayer player, GunDefinition gun, LoadPlan plan, LoadPlan customPlan, HolderLookup.Provider registries) {
		List<Round> kinds = new ArrayList<>(GunLogic.allKinds(gun, registries));
		List<Round> more = new ArrayList<>(GunLogic.kindsAtHand(player, gun, registries));
		more.addAll(GunLogic.planFor(gun, plan, registries).kinds());
		more.addAll(GunLogic.planFor(gun, customPlan, registries).kinds());
		for (Round kind : more) {
			if (kinds.contains(kind) || !gun.ammo().contains(kind.ammo())) {
				continue;
			}
			int after = -1;
			for (int i = 0; i < kinds.size(); i++) {
				if (kinds.get(i).ammo().equals(kind.ammo())) {
					after = i;
				}
			}
			kinds.add(after < 0 ? kinds.size() : after + 1, kind);
		}
		if (kinds.isEmpty()) {
			kinds.add(new Round(gun.ammo().getFirst()));
		}
		return kinds;
	}

	/** Whether the load plan screen has anything to choose for {@code gun}: more than one kind of round. */
	public static boolean hasChoices(LocalPlayer player, ItemStack stack, GunDefinition gun) {
		GunState state = GunItem.state(stack);
		return kinds(player, gun, state.plan(), state.customPlan(), player.registryAccess()).size() > 1;
	}

	private boolean isTracer(Round round) {
		return round.color().isPresent() || TffRegistries.ammo(this.registries, round.ammo()).map(ammo -> ammo.tracer().isPresent()).orElse(false);
	}

	/** The plan the screen shows now. */
	public LoadPlan plan() {
		return switch (this.mode) {
			case ONE -> LoadPlan.of(this.one);
			case EVERY -> LoadPlan.every(this.every, this.tracer, this.fill);
			case CUSTOM -> new LoadPlan(this.custom);
		};
	}

	public Mode mode() {
		return this.mode;
	}

	public void setMode(Mode mode) {
		this.mode = mode;
		this.rebuildWidgets();
	}

	@Override
	protected void init() {
		int cx = this.width / 2;
		this.top = Math.max(4, (this.height - PANEL_HEIGHT) / 2);
		int y = this.top + 14;
		int x = cx - 146;
		for (Mode each : Mode.values()) {
			Button button = this.addRenderableWidget(Button.builder(each.label, b -> this.setMode(each)).bounds(x, y, 96, 20).build());
			button.active = each != this.mode;
			x += 98;
		}
		y = this.top + 44;
		int controls = cx + CONTROL_X;
		switch (this.mode) {
			case ONE -> this.addRenderableWidget(new RoundButton(controls, y, ROUND_WIDTH, this.one, round -> this.one = round));
			case EVERY -> {
				this.addRenderableWidget(Button.builder(Component.literal("-"), b -> this.setEvery(this.every - 1)).bounds(controls, y, 20, 20).build());
				this.addRenderableWidget(Button.builder(Component.literal("+"), b -> this.setEvery(this.every + 1)).bounds(controls + 52, y, 20, 20).build());
				this.addRenderableWidget(new RoundButton(controls, y + 24, ROUND_WIDTH, this.tracer, round -> this.tracer = round));
				this.addRenderableWidget(new RoundButton(controls, y + 48, ROUND_WIDTH, this.fill, round -> this.fill = round));
			}
			case CUSTOM -> {
				this.addRenderableWidget(Button.builder(Component.literal("-"), b -> this.setLength(this.custom.size() - 1)).bounds(controls, y, 20, 20).build());
				this.addRenderableWidget(Button.builder(Component.literal("+"), b -> this.setLength(this.custom.size() + 1)).bounds(controls + 52, y, 20, 20).build());
				int left = cx - SLOTS_PER_ROW * 18 / 2;
				for (int i = 0; i < this.custom.size(); i++) {
					int slot = i;
					this.addRenderableWidget(new RoundButton(left + i % SLOTS_PER_ROW * 18, y + 24 + i / SLOTS_PER_ROW * 18, 18, this.custom.get(i),
						round -> this.custom.set(slot, round)));
				}
			}
		}
		int bottom = this.top + PANEL_HEIGHT - 20;
		this.addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> this.done()).bounds(cx - 102, bottom, 100, 20).build());
		this.addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, b -> this.onClose()).bounds(cx + 2, bottom, 100, 20).build());
	}

	private void setEvery(int every) {
		this.every = Math.clamp(every, 2, Math.max(2, Math.min(this.capacity, LoadPlan.MAX_LENGTH)));
	}

	private void setLength(int length) {
		int clamped = Math.clamp(length, 1, this.slots);
		while (this.custom.size() < clamped) {
			this.custom.add(this.custom.getLast());
		}
		while (this.custom.size() > clamped) {
			this.custom.removeLast();
		}
		this.rebuildWidgets();
	}

	/** Sends the plan to the server and closes the screen. */
	public void done() {
		LocalGun.setPlan(this.player, this.gun, this.plan(), true);
		this.onClose();
	}

	@Override
	public void tick() {
		ItemStack stack = this.player.getMainHandItem();
		if (!GunItem.isGun(stack) || !this.gunKey.equals(stack.get(TffComponents.GUN.get()))) {
			this.onClose();
		}
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (GunInput.loadPlanKey.matches(event)) {
			this.onClose();
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public boolean isInGameUi() {
		return true;
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
		super.extractBackground(graphics, mouseX, mouseY, a);
		// A dark panel, so the HUD's messages (such as the switch key's) don't show through.
		int left = (this.width - PANEL_WIDTH) / 2;
		graphics.fill(left - 6, this.top - 6, left + PANEL_WIDTH + 6, this.top + PANEL_HEIGHT + 6, PANEL);
		graphics.outline(left - 6, this.top - 6, PANEL_WIDTH + 12, PANEL_HEIGHT + 12, PANEL_EDGE);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
		super.extractRenderState(graphics, mouseX, mouseY, a);
		int cx = this.width / 2;
		graphics.centeredText(this.font, this.title, cx, this.top, TEXT);
		int y = this.top + 44;
		int labelX = cx + LABEL_X;
		int number = cx + CONTROL_X + 36;
		int after = cx + CONTROL_X + 78;
		switch (this.mode) {
			case ONE -> graphics.text(this.font, Component.translatable("screen.tff.load_plan.round"), labelX, y + 6, LABEL);
			case EVERY -> {
				graphics.text(this.font, Component.translatable("screen.tff.load_plan.every"), labelX, y + 6, LABEL);
				graphics.centeredText(this.font, Component.literal(Integer.toString(this.every)), number, y + 6, TEXT);
				graphics.text(this.font, Component.translatable("screen.tff.load_plan.rounds"), after, y + 6, LABEL);
				graphics.text(this.font, Component.translatable("screen.tff.load_plan.tracer"), labelX, y + 30, LABEL);
				graphics.text(this.font, Component.translatable("screen.tff.load_plan.fill"), labelX, y + 54, LABEL);
			}
			case CUSTOM -> {
				graphics.text(this.font, Component.translatable("screen.tff.load_plan.length"), labelX, y + 6, LABEL);
				graphics.centeredText(this.font, Component.literal(Integer.toString(this.custom.size())), number, y + 6, TEXT);
				graphics.text(this.font, Component.translatable("screen.tff.load_plan.length_max", this.slots), after, y + 6, LABEL);
			}
		}
		this.extractPreview(graphics, cx, this.top + 124);
	}

	/**
	 * What a full gun (or magazine) fires with the plan, first shot on the left, drawn like the
	 * ammo display next to the hotbar.
	 */
	private void extractPreview(GuiGraphicsExtractor graphics, int cx, int y) {
		Component label = Component.translatable(this.magazineFed ? "screen.tff.load_plan.preview_magazine" : "screen.tff.load_plan.preview");
		graphics.centeredText(this.font, label, cx, y, LABEL);
		AmmoStrip strip = this.preview();
		AmmoStripRenderer.Layout layout = AmmoStripRenderer.layout(strip, this.registries, this.font, false);
		AmmoStripRenderer.extract(graphics, this.font, strip, layout, cx - layout.width() / 2, y + 13);
	}

	/** What a full gun (or magazine) holds with the plan on the screen. */
	public AmmoStrip preview() {
		return AmmoStrip.forPlan(this.plan(), this.capacity, this.one);
	}

	/**
	 * A button showing a kind of round (its icon, and its name when wide enough): a left click goes
	 * to the next kind, a right click back.
	 */
	public class RoundButton extends AbstractButton {
		private Round round;
		private final Consumer<Round> onChange;

		RoundButton(int x, int y, int width, Round round, Consumer<Round> onChange) {
			super(x, y, width, width > 20 ? 20 : width, RoundNames.roundName(LoadPlanScreen.this.registries, round));
			this.round = round;
			this.onChange = onChange;
			this.updateTooltip();
		}

		public Round round() {
			return this.round;
		}

		/** Moves {@code steps} kinds on (negative: back). */
		public void cycle(int steps) {
			List<Round> kinds = LoadPlanScreen.this.kinds;
			int index = Math.max(0, kinds.indexOf(this.round));
			this.round = kinds.get(Math.floorMod(index + steps, kinds.size()));
			this.setMessage(RoundNames.roundName(LoadPlanScreen.this.registries, this.round));
			this.updateTooltip();
			this.onChange.accept(this.round);
		}

		private void updateTooltip() {
			if (this.width <= 20) {
				this.setTooltip(Tooltip.create(this.getMessage()));
			}
		}

		@Override
		public void onPress(InputWithModifiers input) {
			this.cycle(1);
		}

		@Override
		public void onClick(MouseButtonEvent event, boolean doubleClick) {
			this.cycle(event.button() == InputConstants.MOUSE_BUTTON_RIGHT ? -1 : 1);
		}

		@Override
		protected boolean isValidClickButton(MouseButtonInfo buttonInfo) {
			return buttonInfo.button() == InputConstants.MOUSE_BUTTON_LEFT || buttonInfo.button() == InputConstants.MOUSE_BUTTON_RIGHT;
		}

		@Override
		protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
			this.extractDefaultSprite(graphics);
			ItemStack icon = GunLogic.stackOf(LoadPlanScreen.this.registries, this.round);
			int iconY = this.getY() + (this.getHeight() - 16) / 2;
			graphics.item(icon, this.getX() + (this.getWidth() <= 20 ? (this.getWidth() - 16) / 2 : 2), iconY);
			if (this.getWidth() > 20) {
				graphics.textRendererForWidget(this, GuiGraphicsExtractor.HoveredTextEffects.NONE)
					.acceptScrollingWithDefaultCenter(this.getMessage(), this.getX() + 20, this.getX() + this.getWidth() - 2, this.getY(),
						this.getY() + this.getHeight());
			}
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput output) {
			this.defaultButtonNarrationText(output);
		}
	}

	/** The round buttons on screen, in the order they were added (for tests). */
	public List<RoundButton> roundButtons() {
		List<RoundButton> buttons = new ArrayList<>();
		for (GuiEventListener child : this.children()) {
			if (child instanceof RoundButton button) {
				buttons.add(button);
			}
		}
		return buttons;
	}
}
