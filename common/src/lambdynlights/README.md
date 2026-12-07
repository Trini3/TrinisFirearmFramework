Compile-time stand-ins for the few LambDynamicLights API types that the optional tracer light
integration (`io.github.trini3.tff.client.compat`) uses. LambDynamicLights is not published to a
Maven repository this build can reach, so these copy the signatures of its 4.13 API (Minecraft
26.3). They are compiled against but never packaged: with LambDynamicLights installed, its own
classes are used, and without it nothing loads them.
