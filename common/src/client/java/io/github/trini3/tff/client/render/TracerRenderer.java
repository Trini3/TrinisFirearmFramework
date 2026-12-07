package io.github.trini3.tff.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.trini3.tff.Tff;
import io.github.trini3.tff.client.gun.GunEffects;
import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.gun.GunItem;
import io.github.trini3.tff.gun.GunMath;
import io.github.trini3.tff.projectile.BulletEntity;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Draws a tracer bullet like a real tracer looks: a bright point burning at the head of a glowing
 * streak, a hot near-white core inside a coloured glow, fading out toward the tail.
 * <ul>
 *   <li>Everything is drawn with vanilla's {@link RenderTypes#eyes eyes} render type (what spider
 *       and enderman eyes use): full bright, see-through, no depth writes. Shader packs run it
 *       through their {@code gbuffers_spidereyes} program, which they make glow (and bloom), so
 *       no custom shader or GL state is involved.</li>
 *   <li>The streak is a ribbon turned to face the camera, plus a camera-facing glow at the head
 *       that shows when the tracer comes straight at you or flies straight away. Widths never go
 *       below a pixel or two on screen, so a distant tracer stays visible as a bright line.</li>
 *   <li>Bullets fly from the shooter's eye (so they hit the crosshair); the streak starts at the
 *       gun's muzzle instead and closes onto the real path over the first
 *       {@link #CONVERGE_BLOCKS} blocks, so it comes out of the barrel.</li>
 *   <li>The client stops a tracer where it hits a block ({@link BulletEntity#impacted}); the
 *       streak then runs into the hit point and the head fades.</li>
 * </ul>
 */
public final class TracerRenderer extends EntityRenderer<BulletEntity, TracerRenderer.State> {
	public static final Identifier TEXTURE = Tff.id("textures/entity/tracer.png");
	private static final RenderType RENDER_TYPE = RenderTypes.eyes(TEXTURE);
	/** Blocks over which the streak moves from the muzzle onto the bullet's real path. */
	private static final double CONVERGE_BLOCKS = 12.0;
	/** How far ahead of the eye the shooter's own first-person muzzle is placed (see {@link #findMuzzleOffset}). */
	private static final double FIRST_PERSON_MUZZLE_DISTANCE = 1.0;
	private static final float IMPACT_FADE_TICKS = 3f;
	private static final float BURNOUT_FADE_TICKS = 3f;

	// Full widths in blocks at size 1, the fewest pixels they may cover, and the largest angle (radians) they may cover up close.
	private static final float CORE_WIDTH = 0.05f;
	private static final float CORE_MIN_PIXELS = 2f;
	private static final float CORE_MAX_ANGLE = 0.02f;
	private static final float GLOW_WIDTH = 0.26f;
	private static final float GLOW_MIN_PIXELS = 6f;
	private static final float GLOW_MAX_ANGLE = 0.06f;
	private static final float HEAD_SIZE = 0.5f;
	private static final float HEAD_MIN_PIXELS = 11f;
	private static final float HEAD_MAX_ANGLE = 0.09f;
	private static final float SPARK_SIZE = 0.16f;
	private static final float SPARK_MIN_PIXELS = 4f;
	private static final float SPARK_MAX_ANGLE = 0.03f;
	private static final float GLOW_ALPHA = 0.65f;
	private static final float CORE_ALPHA = 1f;
	private static final float HEAD_ALPHA = 0.9f;
	private static final float SPARK_ALPHA = 1f;

	// The texture (64x32, blurred): a soft round glow on the left half, a soft band across the right half.
	private static final float BAND_U = 0.75f;
	private static final float DOT_U0 = 0.5f / 64f;
	private static final float DOT_U1 = 31.5f / 64f;
	private static final float DOT_V0 = 0.5f / 32f;
	private static final float DOT_V1 = 31.5f / 32f;

	/** Where each tracer's muzzle was, relative to its shooter's eye, found when it is first drawn. */
	private final Map<BulletEntity, Vec3> muzzleOffsets = new WeakHashMap<>();

	public TracerRenderer(EntityRendererProvider.Context context) {
		super(context);
	}

	public static final class State extends EntityRenderState {
		boolean visible;
		boolean streak;
		/** Head and tail of the streak, relative to the entity's drawn position. */
		final Vector3f head = new Vector3f();
		final Vector3f tail = new Vector3f();
		int color;
		float size;
		float alpha;
		float flicker;
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	public void extractRenderState(BulletEntity bullet, State state, float partialTick) {
		super.extractRenderState(bullet, state, partialTick);
		state.visible = false;
		Optional<AmmoDefinition.Tracer> maybeTracer = bullet.tracer();
		if (maybeTracer.isEmpty()) {
			return;
		}
		AmmoDefinition.Tracer tracer = maybeTracer.get();
		float age = bullet.tickCount + partialTick;
		float impactAge = bullet.impacted() ? bullet.ticksSinceImpact() + partialTick : -1f;
		float fade = Math.min(burnFade(tracer, age), impactAge < 0f ? 1f : 1f - impactAge / IMPACT_FADE_TICKS);
		if (fade <= 0f) {
			return;
		}
		Vec3 pos = new Vec3(state.x, state.y, state.z);
		Vec3 dir = bullet.direction();
		double travelled = pos.distanceTo(bullet.origin());
		double length = Math.min(tracer.length(), travelled);
		if (impactAge >= 0f) {
			// The tail keeps going into the hit point at the speed the bullet had.
			length = Math.max(0.0, length - bullet.impactSpeed() * impactAge);
		}
		Vec3 offset = this.muzzleOffsets.computeIfAbsent(bullet, TracerRenderer::findMuzzleOffset);
		Vec3 head = offset.scale(convergence(travelled));
		Vec3 tail = dir.scale(-length).add(offset.scale(convergence(travelled - length)));
		state.head.set((float) head.x, (float) head.y, (float) head.z);
		state.tail.set((float) tail.x, (float) tail.y, (float) tail.z);
		state.streak = length > 0.05;
		state.color = tracer.color();
		state.size = tracer.size();
		state.alpha = fade;
		// Burning composition flickers a little.
		state.flicker = 1f + 0.1f * Mth.sin(age * 2.9f + bullet.getId()) * Mth.sin(age * 1.7f + bullet.getId() * 0.5f);
		state.visible = true;
	}

	/** 1 while burning, fading to 0 over the last few ticks before a tracer with {@code burn_ticks} goes out. */
	private static float burnFade(AmmoDefinition.Tracer tracer, float age) {
		if (tracer.burnTicks() <= 0) {
			return 1f;
		}
		return Mth.clamp((tracer.burnTicks() - age) / BURNOUT_FADE_TICKS, 0f, 1f);
	}

	/** How much of the muzzle offset is left {@code distance} blocks along the path: all of it at the muzzle, none from {@link #CONVERGE_BLOCKS} on. */
	private static double convergence(double distance) {
		return Mth.clamp(1.0 - distance / CONVERGE_BLOCKS, 0.0, 1.0);
	}

	/**
	 * The muzzle of the gun the tracer came from, relative to the shooter's eye: where the shooter
	 * sees their first-person gun's barrel, or where everyone else sees it.
	 */
	private static Vec3 findMuzzleOffset(BulletEntity bullet) {
		Minecraft mc = Minecraft.getInstance();
		Entity owner = bullet.getOwner();
		if (!(owner instanceof LivingEntity shooter)) {
			return Vec3.ZERO;
		}
		Vec3 eye = shooter.getEyePosition();
		if (shooter == mc.player) {
			Optional<Vec3> seen = GunEffects.firstPersonMuzzle(mc, mc.player);
			if (seen.isPresent()) {
				// The first-person gun is drawn in a pass of its own, so its muzzle has a place on
				// screen but no real depth (it comes out a few blocks ahead): use the point on the
				// same line of sight a block ahead of the eye.
				Vec3 offset = seen.get().subtract(eye);
				double ahead = offset.dot(shooter.getViewVector(1f));
				return ahead > 0.05 ? offset.scale(FIRST_PERSON_MUZZLE_DISTANCE / ahead) : Vec3.ZERO;
			}
		}
		if (!GunItem.isGun(shooter.getMainHandItem())) {
			return Vec3.ZERO;
		}
		float side = shooter.getMainArm() == HumanoidArm.RIGHT ? 1f : -1f;
		boolean aiming = GunItem.isAiming(shooter, shooter.getMainHandItem());
		Vec3 offset = GunMath.muzzlePosition(eye, shooter.getYRot(), shooter.getXRot(), side, aiming).subtract(eye);
		return offset.lengthSqr() < 4.0 ? offset : Vec3.ZERO;
	}

	@Override
	protected AABB getBoundingBoxForCulling(BulletEntity bullet, float partialTick) {
		AABB box = super.getBoundingBoxForCulling(bullet, partialTick);
		float length = bullet.tracer().map(AmmoDefinition.Tracer::length).orElse(0f);
		return box.expandTowards(bullet.direction().scale(-length)).inflate(1.0);
	}

	@Override
	public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
		if (!state.visible) {
			return;
		}
		Vector3f eye = new Vector3f((float) (camera.pos.x - state.x), (float) (camera.pos.y - state.y), (float) (camera.pos.z - state.z));
		float pixel = pixelSize(camera);
		Quaternionf orientation = new Quaternionf(camera.orientation);
		collector.submitCustomGeometry(poseStack, RENDER_TYPE, (pose, buffer) -> build(state, pose, buffer, eye, pixel, orientation));
	}

	/** World size of one screen pixel at one block from the camera. */
	private static float pixelSize(CameraRenderState camera) {
		float focal = camera.projectionMatrix.m11();
		if (!(focal > 0f)) {
			focal = 1.43f; // 70 degree field of view
		}
		int height = Math.max(1, Minecraft.getInstance().getWindow().getHeight());
		return 2f / (focal * height);
	}

	private static void build(State s, PoseStack.Pose pose, VertexConsumer buffer, Vector3f eye, float pixel, Quaternionf orientation) {
		int glow = s.color & 0xFFFFFF;
		int core = mix(glow, 0xFFF2E0, 0.65f);
		int head = mix(glow, 0xFFFFFF, 0.35f);
		int spark = mix(glow, 0xFFFFFF, 0.85f);
		if (s.streak) {
			// Coloured glow, then the hot core over it: nudged toward the camera so the
			// back-to-front sort of see-through faces draws it on top.
			ribbon(buffer, pose, s.tail, s.head, eye, pixel, GLOW_WIDTH * s.size, GLOW_MIN_PIXELS, GLOW_MAX_ANGLE, glow, GLOW_ALPHA * s.alpha, 0f);
			ribbon(buffer, pose, s.tail, s.head, eye, pixel, CORE_WIDTH * s.size, CORE_MIN_PIXELS, CORE_MAX_ANGLE, core, CORE_ALPHA * s.alpha, 0.001f);
		}
		// The burning head: a coloured halo around a white-hot point. Looking along the path (the
		// shooter's own view, once the streak has closed onto the line of sight) this is all that shows.
		glowAt(buffer, pose, s.head, eye, pixel, orientation, HEAD_SIZE * s.size * s.flicker, HEAD_MIN_PIXELS, HEAD_MAX_ANGLE, head, HEAD_ALPHA * s.alpha, 0.002f);
		glowAt(buffer, pose, s.head, eye, pixel, orientation, SPARK_SIZE * s.size * s.flicker, SPARK_MIN_PIXELS, SPARK_MAX_ANGLE, spark, SPARK_ALPHA * s.alpha, 0.003f);
	}

	/** Width in blocks of something {@code width} wide seen from {@code distance} blocks: at least {@code minPixels}, at most {@code maxAngle}. */
	static float screenWidth(float width, float distance, float pixel, float minPixels, float maxAngle) {
		return Math.min(Math.max(width, distance * pixel * minPixels), Math.max(distance * maxAngle, 1.0E-4f));
	}

	/**
	 * A camera-facing strip from {@code tail} to {@code head}, fully transparent at the tail and
	 * {@code alpha} at the head, in two pieces so most of it stays bright.
	 */
	private static void ribbon(VertexConsumer buffer, PoseStack.Pose pose, Vector3f tail, Vector3f head, Vector3f eye, float pixel,
							   float width, float minPixels, float maxAngle, int rgb, float alpha, float nudge) {
		Vector3f mid = new Vector3f(tail).lerp(head, 0.45f);
		segment(buffer, pose, tail, mid, head, eye, pixel, width, minPixels, maxAngle, rgb, 0f, alpha * 0.7f, nudge);
		segment(buffer, pose, mid, head, head, eye, pixel, width, minPixels, maxAngle, rgb, alpha * 0.7f, alpha, nudge);
	}

	private static void segment(VertexConsumer buffer, PoseStack.Pose pose, Vector3f from, Vector3f to, Vector3f head, Vector3f eye,
								float pixel, float width, float minPixels, float maxAngle, int rgb, float alphaFrom, float alphaTo, float nudge) {
		Vector3f along = new Vector3f(head).sub(from);
		if (along.lengthSquared() < 1.0E-8f) {
			return;
		}
		Vector3f sideFrom = side(along, from, eye, pixel, width, minPixels, maxAngle);
		Vector3f sideTo = side(along, to, eye, pixel, width, minPixels, maxAngle);
		if (sideFrom == null || sideTo == null) {
			return;
		}
		Vector3f a = towards(from, eye, nudge);
		Vector3f b = towards(to, eye, nudge);
		vertex(buffer, pose, a.x - sideFrom.x, a.y - sideFrom.y, a.z - sideFrom.z, rgb, alphaFrom, BAND_U, 0f);
		vertex(buffer, pose, a.x + sideFrom.x, a.y + sideFrom.y, a.z + sideFrom.z, rgb, alphaFrom, BAND_U, 1f);
		vertex(buffer, pose, b.x + sideTo.x, b.y + sideTo.y, b.z + sideTo.z, rgb, alphaTo, BAND_U, 1f);
		vertex(buffer, pose, b.x - sideTo.x, b.y - sideTo.y, b.z - sideTo.z, rgb, alphaTo, BAND_U, 0f);
	}

	/** Half the strip's width at {@code at}, square to both the strip and the line to the camera; null when looking straight along it. */
	private static Vector3f side(Vector3f along, Vector3f at, Vector3f eye, float pixel, float width, float minPixels, float maxAngle) {
		Vector3f toEye = new Vector3f(eye).sub(at);
		float distance = toEye.length();
		Vector3f side = new Vector3f(along).cross(toEye);
		float length = side.length();
		if (length < 1.0E-6f * along.length() * Math.max(distance, 1.0E-3f)) {
			return null;
		}
		return side.mul(screenWidth(width, distance, pixel, minPixels, maxAngle) * 0.5f / length);
	}

	/** A camera-facing glow of full size {@code size} centred on {@code at}. */
	private static void glowAt(VertexConsumer buffer, PoseStack.Pose pose, Vector3f at, Vector3f eye, float pixel, Quaternionf orientation,
							   float size, float minPixels, float maxAngle, int rgb, float alpha, float nudge) {
		float distance = new Vector3f(eye).sub(at).length();
		float half = screenWidth(size, distance, pixel, minPixels, maxAngle) * 0.5f;
		Vector3f right = orientation.transform(new Vector3f(half, 0f, 0f));
		Vector3f up = orientation.transform(new Vector3f(0f, half, 0f));
		Vector3f c = towards(at, eye, nudge);
		vertex(buffer, pose, c.x - right.x - up.x, c.y - right.y - up.y, c.z - right.z - up.z, rgb, alpha, DOT_U0, DOT_V1);
		vertex(buffer, pose, c.x + right.x - up.x, c.y + right.y - up.y, c.z + right.z - up.z, rgb, alpha, DOT_U1, DOT_V1);
		vertex(buffer, pose, c.x + right.x + up.x, c.y + right.y + up.y, c.z + right.z + up.z, rgb, alpha, DOT_U1, DOT_V0);
		vertex(buffer, pose, c.x - right.x + up.x, c.y - right.y + up.y, c.z - right.z + up.z, rgb, alpha, DOT_U0, DOT_V0);
	}

	/** {@code point} moved {@code fraction} of the way to the camera. */
	private static Vector3f towards(Vector3f point, Vector3f eye, float fraction) {
		return new Vector3f(point).lerp(eye, fraction);
	}

	private static void vertex(VertexConsumer buffer, PoseStack.Pose pose, float x, float y, float z, int rgb, float alpha, float u, float v) {
		int a = Mth.clamp(Math.round(alpha * 255f), 0, 255);
		buffer.addVertex(pose, x, y, z)
			.setColor(a << 24 | rgb)
			.setUv(u, v)
			.setOverlay(OverlayTexture.NO_OVERLAY)
			.setLight(LightCoordsUtil.FULL_BRIGHT)
			.setNormal(pose, 0f, 1f, 0f);
	}

	/** {@code from} blended {@code amount} of the way to {@code to}, both 0xRRGGBB. */
	static int mix(int from, int to, float amount) {
		int r = Math.round(Mth.lerp(amount, from >> 16 & 0xFF, to >> 16 & 0xFF));
		int g = Math.round(Mth.lerp(amount, from >> 8 & 0xFF, to >> 8 & 0xFF));
		int b = Math.round(Mth.lerp(amount, from & 0xFF, to & 0xFF));
		return r << 16 | g << 8 | b;
	}
}
