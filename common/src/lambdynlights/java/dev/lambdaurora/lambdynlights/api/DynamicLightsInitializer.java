package dev.lambdaurora.lambdynlights.api;

/** Stand-in for LambDynamicLights' entrypoint interface (see the README next to {@code java}). */
public interface DynamicLightsInitializer {
	String ENTRYPOINT_KEY = "lambdynlights:initializer";

	void onInitializeDynamicLights(DynamicLightsContext context);
}
