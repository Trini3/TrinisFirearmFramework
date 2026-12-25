# Trini's Firearm Framework

A vanilla-styled firearm framework for Minecraft (Fabric 26.3, structured for a later NeoForge port).
Guns are held pointing at the crosshair like in most shooters, aim down their sights, kick, flash
and reload with short keyframe animations, while keeping Minecraft's blocky look: every part is an
ordinary item model and the arms are the player's own skin.

`main` holds the shared framework. Content branches add their own guns and ammo on top of it.

## Layout

| Module   | What lives there |
|----------|------------------|
| `common` | Loader-agnostic code, compiled against vanilla Minecraft only. Gun logic, data formats, animation, rendering. |
| `fabric` | Fabric entrypoints and loader glue. Packages `common` into the shipped jar. Gametests live in `fabric/src/gametest`. |
| `ammo`   | Rounds that gun packs share, one folder each. See [docs/SHARED_AMMO.md](docs/SHARED_AMMO.md). |

## Building

Requires Java 25.

```
./gradlew build -x sourcesJar
```

`build` compiles, runs the JUnit tests in `common` and the server gametests in `fabric`.
The jar lands in `fabric/build/libs/`. The in-game check with screenshots is
`./gradlew :fabric:runClientGameTest` (needs a display, see [docs/KNOWN_ISSUES.md](docs/KNOWN_ISSUES.md)).

## Adding a gun (content branches)

1. Register items, one line each, e.g. in your mod initializer:
   ```java
   TffApi.registerGun(Identifier.fromNamespaceAndPath("mymod", "rifle"));
   TffApi.registerItem(Identifier.fromNamespaceAndPath("mymod", "rifle_round"), p -> p);
   ```
2. Data (`data/mymod/tff/`): `gun/rifle.json` (the ammo types it takes, named load plans such as "tracer every third round",
   capacity, fire rate, a manual action such as a bolt, reload timing and sound cues, spread, recoil, aim zoom, sounds, muzzle smoke,
   accepted attachments), `ammo/<name>.json` (item, pellets or a fixed pellet pattern, damage and falloff, speed, gravity, drag,
   behaviour, tracer glow and the colours it comes in) and optionally `attachment/<name>.json` (scopes).
   Rounds that guns of other packs may also fire go in `ammo/` instead, and need no `registerItem`: packs that bring
   the same one share it (see [docs/SHARED_AMMO.md](docs/SHARED_AMMO.md)).
3. Assets: the gun's parts as normal item models, an `assets/mymod/items/rifle.json` of type `tff:gun`
   listing them, and an animation file `assets/mymod/tff/animations/rifle.json` (bones, hold pose, aim,
   fire kick, bolt work, reload). See [docs/GUNS.md](docs/GUNS.md).

The test guns in `io.github.trini3.tff.testgun` are complete examples: a single-shot shotgun
(`assets/shotgun`, `data/shotgun`) and a bolt-action Mosin-Nagant that takes 7.62x54R ball and
tracer rounds (`assets/mosin`, `data/mosin`, with the shared rounds in `ammo`), and a semi-automatic test carbine fed by 10-round
detachable magazines of the same rounds (`assets/carbine`, `data/carbine`). Tracer rounds are crafted from four ball rounds and a
glowstone dust. Eight tracer rounds around a dye make eight rounds that trace in that colour (green,
yellow, orange, white, blue, cyan, purple or pink; red dye turns them back to the normal red-orange).
The colour shows on the round's tip.

Controls: left click fires, right click aims down sights, R reloads, N switches what the next reload
loads (each ammo type and tracer colour you carry, then the gun's preset loads) and M opens the Load
Plan screen (all rebindable under Controls > Firearms). On that screen a gun loads one kind of round,
a tracer every N rounds, or a custom sequence of up to 30 rounds that repeats; each round can be a
different ammo type or tracer colour. With a bolt action, the click after each shot works the bolt,
and a click while loading closes it on the rounds already in. A reload fills the gun so that it fires
in the planned order, using other rounds you carry when the planned ones run out.
Next to the hotbar, the ammo display shows the rounds in the gun you hold in firing order (tracers
with their colour on the tip), the chamber of a magazine gun, faded rounds where the next reload puts
them, and what you carry to reload with; holding a magazine shows its rounds the same way.
Magazines fill while you hold right click with one (following the load plan of a gun you carry), or
like a bundle: left click a stack of rounds onto a magazine to push in as many as fit, right click to
push in just one (so you can hand-load any mix round by round), and right click the magazine with an
empty cursor to take the top rounds out. A
magazine gun's reload swaps in your fullest magazine and gives back the old one with what's left in
it; with a round still chambered it holds one more. Craft the carbine from iron, a tripwire hook,
planks and a log, and its magazine from five iron ingots and two nuggets.
Scopes are fitted at the Attachment Bench; the test shotgun's scope is a spyglass.

## Config

`config/tff.json` is created the first time the game starts:

| Setting | Default | Meaning |
|---|---|---|
| `ammo_display` | true | Whether the ammo display shows next to the hotbar (see [Ammo display](docs/GUNS.md#ammo-display)) |
| `headshot_multiplier` | 1.5 | Damage multiplier for a bullet that hits a head (0 to 100; 1 turns headshots off) |
| `headshot_sparks` | false | Whether a headshot throws a few critical-hit sparks from where it hit |
| `magazines` | true | Whether guns whose data asks for detachable magazines use them. Off, they load rounds straight from the inventory like other guns (see [Magazines](docs/GUNS.md#magazines)) |
| `tracer_lights` | true | Whether tracers light up what they pass (needs [LambDynamicLights](https://modrinth.com/mod/lambdynamiclights)). Off keeps the glowing streak and only drops the moving light, which can cost frames |

It is read again whenever a world or server starts, and when joining a server, so edits apply
without restarting the game. The headshot and magazine settings are the server's: in multiplayer, the server's
file counts. `ammo_display` and `tracer_lights` are each player's own. Where each mob's head is comes from data files, see
[docs/GUNS.md](docs/GUNS.md#headshots).

See [docs/KNOWN_ISSUES.md](docs/KNOWN_ISSUES.md) for pitfalls and design decisions.
