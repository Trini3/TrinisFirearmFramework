# Making a gun

A gun is one line of Java, a few JSON files of stats, and assets: its parts as ordinary item models,
an item model of type `tff:gun` that puts them together, and an animation file that moves them.
The test shotgun is a complete example, and the numbers below come from it. The test Mosin-Nagant
is the example of a bolt action (see [Manual actions](#manual-actions)). The test carbine (`carbine` namespace, `TestCarbine.java`, built by `tools/models/gen_carbine.py` and `tools/animations/gen_carbine.py`) is the example of a gun fed by magazines (see [Magazines](#magazines)).

| What | Shotgun file (resources under `common/src/main/resources/`) | Mosin-Nagant file |
|---|---|---|
| Registration | `common/src/main/java/io/github/trini3/tff/testgun/TestShotgun.java` | `.../testgun/TestMosin.java` |
| Stats | `data/shotgun/tff/gun/shotgun.json`, `data/shotgun/tff/ammo/buckshot.json`, `data/shotgun/tff/attachment/scope.json` | `data/mosin/tff/gun/mosin_nagant.json`; its rounds are [shared ammo](SHARED_AMMO.md), in the repository's `ammo/` folder |
| Item model | `assets/shotgun/items/shotgun.json` | `assets/mosin/items/mosin_nagant.json` |
| Part models | `assets/shotgun/models/item/shotgun_*.json`, `scope_on_shotgun.json` | `assets/mosin/models/item/mosin_nagant_*.json` (split by `tools/models/gen_mosin_parts.py`) |
| Display transforms | `assets/shotgun/models/item/shotgun.json` (the whole, unsplit model) | `assets/mosin/models/item/mosin_nagant.json` |
| Animation | `assets/shotgun/tff/animations/shotgun.json` | `assets/mosin/tff/animations/mosin_nagant.json`, written by `tools/animations/gen_mosin_nagant.py` |

Positions are in model pixels (the numbers in a model's elements, 16 to a block) and angles in
degrees. Guns are modelled like any held item: lying along the Z axis, muzzle toward -Z (north), Y up.

## 1. Register the items

```java
public static final Supplier<GunItem> RIFLE = TffApi.registerGun(Identifier.fromNamespaceAndPath("mymod", "rifle"));
public static final Supplier<Item> RIFLE_ROUND = TffApi.registerItem(Identifier.fromNamespaceAndPath("mymod", "rifle_round"), p -> p);
// Only for guns fed by magazines:
public static final Supplier<MagazineItem> RIFLE_MAGAZINE = TffApi.registerMagazine(Identifier.fromNamespaceAndPath("mymod", "rifle_magazine"));
```

Call these from your mod initializer. `registerGun` makes a gun item whose stats come from
`data/mymod/tff/gun/rifle.json`: it stacks to 1, doesn't swing, and aiming slows the player to half
walking speed. To point it at another definition or change its item properties, use
`registerGun(itemId, definitionId, properties -> ...)`. Ammo and attachments are plain items, which
`registerItem` makes. Both list the item in the Firearms creative tab, in call order
(`addToCreativeTab` lists any other item).

Before making a round, decide whether guns of other packs could fire it too. If so, make it
[shared ammo](SHARED_AMMO.md) instead: every pack brings a copy, the game only ever has one, and it
needs no Java.

New kinds of projectile (explosive, incendiary, ...) are registered with
`TffApi.registerProjectileBehavior(id, behavior)`, implementing `ProjectileBehavior` (`tick`,
`onHitEntity`, `onHitBlock`; server side only). Ammo picks one by id.

## 2. Stats (data)

Guns, ammo and attachments are datapack registries: a datapack can retune any gun without code,
and they are synced to clients, so the shooter's client predicts its own shots and reloads.

### Gun: `data/<ns>/tff/gun/<name>.json`

| Field | Default | Meaning |
|---|---|---|
| `ammo` | required | Ammo ids the gun takes. A reload loads what the gun's load plan says, or else the first one in this list the shooter has rounds of (see [More than one ammo type](#more-than-one-ammo-type) and [Load plans](#load-plans)). [Shared rounds](SHARED_AMMO.md) that no installed pack brings are ignored |
| `capacity` | required | Rounds when full (1 to 1024), for a gun loaded from the inventory. A gun fed by magazines holds what its magazine holds instead (plus its chamber), and uses `capacity` when the config turns magazines off |
| `feed.type` | `direct` | `direct`: reloads take rounds straight from the inventory. `magazine`: reloads swap in a magazine item (see [Magazines](#magazines)) |
| `feed.magazines` | none | Magazine ids the gun takes, best first (magazine feed only, at least one) |
| `feed.chamber` | true | Magazine feed: whether the gun holds a round in its chamber on top of the magazine (closed bolt). `false` for open-bolt guns, where every round is in the magazine |
| `feed.eject` | `inventory` | Where the magazine taken out goes: `inventory` (dropped at the feet when full) or `ground` |
| `fire_mode` | `semi` | `semi`: one shot per click. `auto`: keeps firing while held |
| `fire_interval` | 10 | Fewest ticks between shots |
| `action.mode` | `automatic` | `automatic`: the gun readies the next round itself. `manual`: after every shot the next click works the action (a bolt or a pump) instead of firing |
| `action.ticks` | 10 | How long working a manual action takes |
| `action.sounds` | none | Sound cues timed from the start of working the action |
| `reload.mode` | `magazine` | `magazine`: every missing round goes in at the end. `per_round`: one round after `ticks`, then one every `round_ticks`, and a shot interrupts it (tube magazines, a bolt action's internal magazine) |
| `reload.ticks` | required | Length of the whole reload (magazine) or of the first round (per round) |
| `reload.round_ticks` | 10 | Length of each further round (per round only) |
| `reload.end_ticks` | 0 | Per round only: length of a closing step after the last round, such as pushing a bolt home. With one, a click during the reload skips to it instead of firing |
| `reload.sounds` | none | Sound cues timed from the start of the reload |
| `reload.round_sounds` | none | Sound cues timed from the start of each further round (per round only) |
| `reload.end_sounds` | none | Sound cues timed from the start of the closing step |
| `reload.empty.ticks`, `reload.empty.sounds` | the reload's | Replace `ticks` and `sounds` for an empty reload: one that starts with no round chambered (fired dry, or a spent case in a manual action), so it also has to chamber one. Its clip is `reload_empty` (see [Chambered and empty reloads](#chambered-and-empty-reloads)) |
| `spread.hip`, `spread.aim` | 4, 1 | Half-angle of the shot cone in degrees, from the hip and aiming. With a patterned ammo it moves the whole pattern instead (see below) |
| `recoil.pitch` | 2 | Upward camera kick per shot, in degrees |
| `recoil.yaw` | 0.5 | Largest sideways kick, in degrees (random direction) |
| `recoil.recovery` | 0.4 | Share of the upward kick that settles back by itself (0 to 1) |
| `aim.zoom` | 0.85 | Field of view multiplier while aiming (1 = no zoom) |
| `aim.recoil_factor` | 0.6 | Recoil multiplier while aiming |
| `sounds.fire`, `sounds.dry_fire` | none | Played for every shot, and when the trigger is pulled on an empty gun |
| `muzzle.particle` | `{"type": "minecraft:smoke"}` | Smoke particle, any particle type |
| `muzzle.count`, `muzzle.speed` | 4, 0.02 | Particles per shot (0 = no smoke) and how fast they drift |
| `damage_multiplier`, `velocity_multiplier` | 1, 1 | Scale the ammo's damage and speed |
| `attachments` | none | Accepted attachments per slot, e.g. `{"scope": ["mymod:rifle_scope"]}` |
| `loads` | none | Ready-made load plans the switch-ammo key offers, such as a tracer every few rounds (see [Load plans](#load-plans)) |

A sound is written `{"sound_id": "mymod:item.rifle.fire"}`, naming any sound in your
`sounds.json`. A sound cue looks like this:

```json
{"tick": 19, "sound": {"sound_id": "minecraft:entity.item_frame.add_item"}, "volume": 0.6, "pitch": 1.4}
```

`volume` is 0 to 4 (default 1) and `pitch` 0.5 to 2 (default 1, plus a little random spread). The
server plays cues for everyone nearby and the shooter's client plays them straight away, on the
same tick. Put them on the moments the reload animation shows: tick = seconds × 20.

### Manual actions

A gun with `"action": {"mode": "manual"}` keeps the case of every shot in until the shooter works
the action: the click after a shot plays the `cycle` clip and the `action.sounds` for
`action.ticks`, and only the click after that fires. Putting the gun away halfway leaves the case
in, and a reload opens the action anyway, so it clears it too. The Mosin-Nagant's:

```json
"action": {"mode": "manual", "ticks": 16, "sounds": [
  {"tick": 2, "sound": {"sound_id": "mosin:item.mosin_nagant.bolt_open"}},
  {"tick": 8, "sound": {"sound_id": "mosin:item.mosin_nagant.bolt_close"}}]},
"reload": {"mode": "per_round", "ticks": 24, "round_ticks": 12, "end_ticks": 12, ...}
```

Its reload opens the bolt and loads the first round (24 ticks), loads the others one at a time (12
each), and closes the bolt when the rifle is full or the shooter runs out of rounds (12). A click
while loading closes the bolt on the rounds already in. The shooter's client tells the server what
it showed the click doing (fire, work the action or close), and the server only does that, so a
client a little out of step never fires a round it showed as working the bolt.

### Ammo: `data/<ns>/tff/ammo/<name>.json`

| Field | Default | Meaning |
|---|---|---|
| `item` | required | Item used up when reloading, one per round |
| `behavior` | `tff:bullet` | Registered projectile behaviour. `tff:bullet` damages what it hits and stops at blocks |
| `pellets` | 1, or the pattern's size | Projectiles per shot (buckshot has several) |
| `pattern` | none | A fixed spot for every pellet, in degrees off the aim (see below) |
| `damage` | required | Damage per projectile at close range |
| `min_damage` | `damage` | Damage per projectile at `falloff_end` and beyond |
| `falloff_start`, `falloff_end` | 16, 48 | Distance in blocks where damage starts to drop, and where it reaches `min_damage` |
| `speed` | 6 | Starting speed in blocks per tick |
| `gravity` | 0.01 | Downward acceleration in blocks per tick squared |
| `drag` | 0.99 | Share of its speed a projectile keeps each tick (1 = no drag) |
| `lifetime` | 60 | Ticks before the projectile disappears |
| `pierce` | 0 | Extra entities it passes through |
| `tracer` | none | Makes the rounds tracers that glow in flight (see [Tracers](#tracers)) |
| `hud_sprite` | `tff:hud/ammo/rifle_round` | GUI sprite of one round in the [ammo display](#ammo-display). `tff:hud/ammo/shotgun_shell` is the other one built in |

Every pellet counts: bullet damage skips the hurt cooldown, so 9 pellets of 5 damage deal 45.
Bullets hit exact hitboxes. Vanilla widens every target by up to 0.3 blocks for arrows that have
flown a few ticks, which would quietly spread a pattern's reach at range, so the framework doesn't.

**Spread or pattern.** Without a `pattern`, each pellet lands somewhere random inside the gun's
spread cone. With one, the pellets keep the pattern's shape and the gun's spread only moves where
the whole pattern lands, so aimed shots (`spread.aim` 0) put it exactly on the crosshair. Each
entry is either one point, `[right, up]` in degrees as the shooter sees it, or a ring of evenly
spaced points. A ring's first point sits `rotation` degrees clockwise from straight up. The
shotgun's buckshot is one centre pellet and a ring of eight, none of them straight up, down, left
or right:

```json
"pattern": [
  [0, 0],
  {"ring": 8, "radius": 0.65, "rotation": 22.5}
]
```

A pattern's size is the pellet count, so leave `pellets` out (a value that disagrees is an error).
To size one, work out where it lands: a point `a` degrees off the aim is `distance × tan(a)`
blocks off at the target. A zombie is 0.6 blocks wide and 1.95 tall.

### More than one ammo type

A gun can take several ammo types, such as the Mosin-Nagant's ball and tracer rounds:

```json
"ammo": ["tff_ammo:762x54r", "tff_ammo:762x54r_tracer"]
```

- Every round is tracked with its kind: its ammo type and, for tracer ammo, the colour it burns in
  (see [Coloured tracer rounds](#coloured-tracer-rounds)). A reload puts its rounds on top of the
  ones already loaded, and the top round fires first, like a real magazine: two ball rounds
  topped up with three tracers fire the three tracers first.
- What a reload loads is the gun's [load plan](#load-plans). Without one it loads the first type
  in the list the shooter has rounds of.
- The [ammo display](#ammo-display) next to the hotbar shows every round in the gun in firing
  order. The gun's tooltip only says how many ("3 / 5 rounds") and names the load plan
  ("Loads: 1 in 2: ...").
- There is no unloading yet: rounds already in stay until they are fired.

### Load plans

A load plan is the order reloads load rounds in: a list of rounds in firing order that repeats.
The first entry is the first shot from a full gun. Each place in the gun always gets the same
entry, counted from the top of a full gun, so a gun topped up after a few shots gets back the
kinds those shots took out, and the order holds however firing and reloading mix. For a gun that
holds 5:

| Plan | A full gun fires |
|---|---|
| `[ball]` | ball, ball, ball, ball, ball |
| `[ball, ball, tracer]` | ball, ball, tracer, ball, ball: a tracer every 3rd round |
| `[ball, ball, ball, ball, tracer]` | the last round is a tracer, so the shooter sees the gun run dry |
| `[tracer, green tracer, blue tracer]` | red-orange, green, blue, red-orange, green |

When the shooter has none of the round a place wants, the reload loads the same ammo in another
colour (its own colour first), then the plan's other kinds, then any type the gun takes, so a plan
never stops a reload while the shooter has ammo. Players in creative load exactly the plan, for
free. A magazine reload takes its rounds from as many stacks as it needs.

Players set the plan in game:

- The switch-ammo key (N, under Controls > Firearms) goes through each kind of round the player
  carries (each colour of tracer on its own), then the gun's ready-made `loads` whose ammo types
  they carry, then their own custom plan. With none of the gun's ammo, or in creative, it goes
  through every type the gun takes, in each colour its ammo offers (see `colors` in
  [Tracers](#tracers)), and every ready-made load.
- The load plan key (M) opens the load plan screen: **One Kind**, **Every N** (a tracer every N
  rounds, with the tracer and the rounds in between to pick) or **Custom** (any order, slot by
  slot, up to the gun's capacity (a magazine's, for a gun fed by magazines) or 30 slots,
  repeating if shorter). Left click a round to go to the next kind, right click to go back. The
  bottom row draws what a full gun (or magazine) fires, first shot on the left, with the
  [ammo display](#ammo-display)'s sprites. **Done** sets the plan and keeps it as the gun's custom
  plan, which the switch key then also offers.

A gun's `loads` list holds its ready-made plans. Each is written either as `rounds` (any order) or
as `every` with `tracer` and `fill`, with an optional `name` (a text component) to show instead of
a description of the rounds. The Mosin-Nagant's:

```json
"loads": [
  {"every": 2, "tracer": "tff_ammo:762x54r_tracer", "fill": "tff_ammo:762x54r"},
  {
    "name": {"translate": "load.mosin.last_round_tracer"},
    "rounds": ["tff_ammo:762x54r", "tff_ammo:762x54r", "tff_ammo:762x54r", "tff_ammo:762x54r", "tff_ammo:762x54r_tracer"]
  }
]
```

A round is written as the ammo id, or with a colour as
`{"ammo": "tff_ammo:762x54r_tracer", "color": "#3AFF4A"}`. Loads may only use ammo from the gun's
`ammo` list, and no more rounds than its capacity. Without a name, a load shows as "1 in 2:
7.62x54R Tracer Round, rest 7.62x54R Round" for the `every` shape, or "custom load (5 rounds)".
Code can set a plan with `GunLogic.setLoadPlan(player, plan, custom)`.

### Magazines

A gun's `feed` says where its reloads take rounds from. By default (`direct`) they come straight
from the shooter's inventory, as for the test shotgun and Mosin-Nagant. With `"type": "magazine"`
the gun takes detachable magazine items instead, and a reload swaps one in:

```json
"capacity": 31,
"feed": {"type": "magazine", "magazines": ["mymod:rifle_magazine", "mymod:rifle_drum"]},
"reload": {"mode": "magazine", "ticks": 40, "empty": {"ticks": 52}}
```

- A reload takes the magazine with the most rounds the shooter carries, as long as it holds more
  than the one in the gun still does (empty magazines never go in). Only magazines in the gun's
  list count, and only if the gun fires every round in them.
- The old magazine comes out with the rounds it still holds, in their order, and goes into the
  inventory (or onto the ground with `"eject": "ground"`). Nothing is lost on a partial reload.
- With a chamber (the default), a reload with a round chambered keeps it on top of the new
  magazine: a 30-round magazine makes 31. An empty reload chambers the new magazine's top round,
  so the gun holds 30. Open-bolt guns (`"chamber": false`) keep every round in the magazine.
- Magazine guns need `"reload": {"mode": "magazine"}`: the swap is one step.
- Players in creative get a free magazine of the gun's first type, filled by its load plan, when
  they carry none. The magazine they swapped out is then not handed back.
- The rounds still carry their kind (ammo type and tracer colour), so a magazine loaded with a
  tracer every 3rd round fires that way.

Players fill magazines like vanilla items:

- Hold use with a magazine in hand: one round goes in every `fill_ticks`, by the load plan of a
  gun they carry that takes it (the one in the other hand first, then the first in the inventory),
  so the N key and the M screen (see [Load plans](#load-plans)) also decide how magazines are filled.
- In an inventory, like a bundle: left click ammo onto a magazine, or a magazine onto ammo, to push
  in as many rounds as fit, on top. Right click instead to push in just one round, which is how to
  hand-load any order (say, a blue tracer, two ball rounds, a green tracer) without a load plan.
  Right click a magazine with an empty cursor to take its top rounds of one kind back out, which is
  how to unload.

**Packs and configs.** A pack chooses per gun: magazine-fed guns in one content branch, guns
loaded from the inventory in another. A server can also turn magazines off for every gun with
`"magazines": false` in `config/tff.json`: magazine guns then load rounds straight from the
inventory and hold their `capacity`, so give magazine guns a `capacity` that matches their
magazine (plus one with a chamber). Switching the setting hands back a magazine in the gun, and any
rounds that no longer fit, to the player.

#### Magazine: `data/<ns>/tff/magazine/<name>.json`

| Field | Default | Meaning |
|---|---|---|
| `item` | required | The magazine item, registered with `TffApi.registerMagazine(id)` (stacks to 1, keeps its rounds in the `tff:magazine_contents` component) |
| `capacity` | required | Rounds it holds (1 to 1024) |
| `ammo` | required | Ammo ids it takes. A gun only takes a magazine whose rounds it all fires |
| `fill_ticks` | 4 | Ticks per round when filling it by holding use |
| `fill_sound` | bundle insert | Played for every round pushed in by hand |
| `swap_sound` | none | Played when a reload takes it. Most guns time their own `reload.sounds` instead |

Held, it shows its rounds in the [ammo display](#ammo-display), with what filling it pushes in
next. Its tooltip says how many rounds it holds and its item bar shows how full it is.
`tff:ammo` in an item model counts its rounds (for icons that show it full or empty).

#### Chambered and empty reloads

Every reload knows whether the gun had a live round chambered when it started. One that didn't
is an **empty reload**: the gun was fired dry (or a manual action still holds the spent case), so
the reload also has to chamber a round, which usually takes longer, sounds different and has its
own animation (racking the slide or bolt). `reload.empty` gives it its own `ticks` and `sounds`,
and the `reload_empty` clip plays instead of `reload`. Both work for any gun, magazine-fed or not,
and fall back to the normal reload when left out. In code, `GunLogic.chambered(gun, state)` says
whether a round is chambered, `GunLogic.magazineRounds(gun, state)` how many are in the magazine,
and `GunState#reloadEmpty()` which kind of reload is under way.

Reloads with part of the load left work like this:

- Loaded from the inventory, the rounds still in the gun stay, and the reload tops it up on top of
  them, place by place by the load plan (see [Load plans](#load-plans)).
- Fed by magazines, the old magazine keeps its rounds and comes back to the player, as above.

### Tracers

An ammo file with a `tracer` object makes tracer rounds: the bullet trails a glowing streak with a
white-hot core and a bright burning head, the way a real tracer's burning base looks. The
Mosin-Nagant's tracer round:

```json
"tracer": {"color": "#FF4A1C", "length": 16, "light": 9}
```

| Field | Default | Meaning |
|---|---|---|
| `color` | `#FF4A1C` | Colour of the glow, as `#RRGGBB`; the core burns closer to white. Most real tracers burn red-orange (strontium); some armies use green (barium) or white |
| `length` | 10 | Longest streak, in blocks (0.5 to 64). It is shorter for the first few blocks after the muzzle. About the round's `speed` (how far it flies in a tick) looks like what the eye sees of a real tracer |
| `size` | 1 | Scales the streak's width and the glow at its head (0.1 to 8) |
| `light` | 9 | Light level (0 to 15) the tracer casts on what it passes, with LambDynamicLights installed. 0 for none |
| `burn_ticks` | 0 | Ticks the tracer burns before it goes out, fading over the last 3. 0 burns for the whole flight |
| `colors` | none | Other colours to offer for this ammo, as `#RRGGBB` (up to 32): the creative tab has a stack of the round in each, and players with none of the gun's ammo can pick them with the switch key. Rounds can burn in any colour, offered or not |

- Give a tracer the same ballistics as the ball round it goes with, so it shows where those land.
- Tracers are drawn with vanilla's `eyes` render type (what spider and enderman eyes use): full
  bright and see-through. Shader packs run it through their glowing-eyes program, so tracers glow
  and bloom there too, with no custom shaders or GL state. Widths never drop below a pixel or two,
  so a distant tracer stays a bright line.
- The streak starts at the gun's muzzle and closes onto the bullet's real path (which starts at the
  eye, so shots hit the crosshair) over the first 12 blocks. When a tracer hits a block it stops
  there, the streak runs into the hit point and a few sparks fly.
- From the shooter's own view a tracer runs straight away from them, so after the first moment
  only its burning head shows, like a real one.
- Tracers are their own entity type, `tff:tracer`, which players see from up to 16 chunks away.
  Clients fly them themselves with the ammo's gravity and drag.
- The light needs [LambDynamicLights](https://modrinth.com/mod/lambdynamiclights) on the client.
  Each player can turn it off with `tracer_lights` in `config/tff.json` if it costs frames; the
  streak still glows. LambDynamicLights reads `assets/tff/dynamiclights/entity/tracer.json`.

#### Coloured tracer rounds

A tracer round can burn in another colour than its ammo's: the round item's `minecraft:dyed_color`
component sets it. Rounds of one ammo in different colours are different kinds of round: they
stack apart, load and fire apart, and one magazine can hold several colours. The Mosin's tracer
rounds:

- are coloured in a crafting table: eight rounds around a dye make eight rounds of that colour
  (green, yellow, orange, white, blue, cyan, purple or pink; lime, light blue and magenta dye work
  too). Red dye takes the colour off again, back to the ammo's own red-orange. The recipes are
  written by `tools/recipes/gen_tracer_dye_recipes.py`; copy it for your own rounds.
- show their colour on the bullet tip of their icon. The item model has the round without its tip
  as `layer0` and a grey tip as `layer1`, tinted with a `minecraft:dye` tint whose default is the
  ammo's own colour (as a signed ARGB int, `-46564` for `#FF4A1C`):

  ```json
  "tints": [{"type": "minecraft:constant", "value": -1}, {"type": "minecraft:dye", "default": -46564}]
  ```
- can be given with a command: `/give @p tff_ammo:762x54r_tracer_round[minecraft:dyed_color=3866442] 16`
  (3866442 is `#3AFF4A`, green).

Names say the colour as a word picked from its hue, drawn in the colour itself: "7.62x54R Tracer
Round (green)". Rounds in the ammo's own colour have no word. Only tracer ammo has colours: a dyed
ball round loads as a plain one.

### Ammo display

While a player holds a gun, a strip next to the hotbar (right of it, past the off hand slot or
attack indicator when one is there) shows every place in the gun with the round in it, in firing
order: the first to fire on the left, with a small arrow over it. Places keep their spot, like the
inside of a magazine, so fired rounds leave empty places on the left. The rest of the strip:

- Empty places show, faded, the round the next reload puts there: what the load plan wants, or
  with no plan the kind the reload would load first. Guns fed by magazines show none (which
  magazine goes in next isn't known until it does).
- A gun fed by magazines shows its chamber on the left, set apart by a line, then the magazine in
  it. With no magazine in, only the chamber shows.
- On the right, an icon of what the next reload takes: the kind of round, with how many rounds
  of every type the gun takes the player carries, or the fullest spare magazine, with how many
  spare magazines with rounds the player carries. Creative players get the icon without a count.
- Holding a magazine shows its rounds the same way, with what filling it pushes in next (by the
  load plan of a gun the player carries that takes it).
- More than 16 places take two rows. Past 32, the strip shows 20 places (two rows of 10) from the
  next round on, and the count ("37/50"), so it still fits beside the hotbar.

The load plan screen (M) draws its "a full gun fires" row with the same sprites. Each client can
turn the strip off with `ammo_display` in `config/tff.json`.

Every sprite is a vanilla GUI sprite in `assets/<ns>/textures/gui/sprites/`, so a resource pack can
redraw any of it, and an ammo type can bring its own with `hud_sprite`:

| Sprite | Meaning |
|---|---|
| `<sprite>` | A round, drawn at its own size. The built-in rifle round is 5×14 pixels and the shotgun shell 7×14; rounds of different sizes in one strip are lined up at the bottom |
| `<sprite>_empty` | The empty place under it, the same size. Missing, the rifle round's is used |
| `<sprite>_tip` | Tracer ammo only: drawn over the round in grey and tinted with the round's tracer colour, so each colour shows. Missing, no tip is drawn |
| `tff:hud/ammo/background` | The frame, a nine-slice (16×16, 4-pixel border) |
| `tff:hud/ammo/next` | The arrow over the next round (7×5) |

To give the sprites other names, write `hud_sprite` out in full:
`{"sprite": "mymod:hud/slug", "empty": "mymod:hud/slug_empty", "tip": "mymod:hud/slug_tip"}`.
The built-in sprites are drawn by `tools/textures/gen_hud_ammo.py`.

### Attachment: `data/<ns>/tff/attachment/<name>.json`

| Field | Default | Meaning |
|---|---|---|
| `item` | required | Item fitted at the Attachment Bench |
| `slot` | required | `scope` (the only slot so far) |
| `zoom` | the gun's | Replaces the gun's `aim.zoom` while fitted |
| `aim_spread_multiplier` | 1 | Multiplies the aimed spread |
| `recoil_multiplier` | 1 | Multiplies recoil while aiming |
| `overlay` | none | Gives a spyglass-style view while aiming in first person: a texture id, read as `<ns>:textures/<path>.png`. It covers the screen, the gun is hidden and mouse speed follows the zoom. `minecraft:misc/spyglass_scope` reuses the spyglass's own |
| `reticle` | none | Texture drawn over the overlay |

The gun has to list the attachment under `attachments`, and its item model needs a part that
shows it (see below).

## 3. Models

### Part models

Split the gun into one ordinary item model per moving part (body, bolt, magazine, ...), all in the
same model space so that they line up when drawn together. Don't move elements while splitting:
moving parts is the animation's job. `tools/models/gen_shotgun_parts.py` does this for the shotgun
by copying elements from the single resource-pack model by index. Things that only show up during
an animation, like the shotgun's shell, are part models too, and so are attachments, modelled
where they sit on the gun (`scope_on_shotgun.json`).

### Display transforms

One model holds the display transforms for the whole gun: the item model's `transforms`. It can be
the complete, unsplit model, which then still works as a plain static item. Its
`firstperson_righthand` entry sets the hold:

- Keep `rotation` at `[0, 0, 0]`. The gun then lies parallel to the view direction, and perspective
  makes it point at the crosshair from the lower right, the way most shooters and gun mods hold a
  long gun. Fine-tune the angle with the `root` bone's rest rotation instead (the shotgun turns 3°
  in toward the middle).
- `translation` places the gun and `scale` sizes it. At scale 1 the gun is drawn at the same scale
  as the player's arms. The shotgun's `[0.96, 5.22, -6.88]` at scale 1 puts the grip about 0.6
  blocks right of, 0.45 below and 0.85 in front of the eye.
- Leave out `firstperson_lefthand`: left-handed players get the right-handed setup mirrored.

The other entries (`thirdperson_righthand`, `gui`, `ground`, `fixed`) work as for any item. In third
person the player holds a gun with vanilla's crossbow pose (the bow pose while aiming), arms out in
front, so a `thirdperson_righthand` rotation near `[0, 0, 0]` points the gun along the arm. The test
guns use `[3, -11, 0]`, which levels it and turns it back toward straight ahead, with the
`translation` putting the grip in the hand. A resource pack's transform made for vanilla's normal
held-item pose points the gun up at the sky instead. `tools/preview/thirdperson.py mymod:rifle --out
third.png` draws the player holding the gun from the side, the front and above.

### Item model: `assets/<ns>/items/<gun>.json`

```json
{
  "model": {
    "type": "tff:gun",
    "transforms": "mymod:item/rifle",
    "animation": "mymod:rifle",
    "parts": [
      {"model": "mymod:item/rifle_body"},
      {"model": "mymod:item/rifle_bolt", "bone": "bolt"},
      {"model": "mymod:item/rifle_iron_sight", "hidden_by": ["mymod:rifle_scope"]},
      {"model": "mymod:item/scope_on_rifle", "attachment": "mymod:rifle_scope", "sight": {"position": [8, 12, 6]}},
      {"model": "tff:item/muzzle_flash", "flash": true}
    ],
    "sight": {"position": [8, 10.5, 6]},
    "muzzle": {"position": [8, 9, -12]}
  }
}
```

| Field | Default | Meaning |
|---|---|---|
| `transforms` | required | Model whose display transforms (and inventory lighting) the gun uses |
| `animation` | none | Animation id: `mymod:rifle` is `assets/mymod/tff/animations/rifle.json`. Without one the gun is drawn still, with no arms |
| `parts` | required | The parts, drawn in order |
| `sight` | none | Eye point while aiming. Without one, aiming doesn't line up the sights |
| `muzzle` | none | Barrel tip, where the flash and smoke come from |
| `flash_ticks` | 2 | How long the flash shows after a shot (0 to 20) |
| `arms` | true | Whether the player's arms are drawn in first person |

A point (`sight`, `muzzle`) is `{"bone": "barrel", "position": [x, y, z]}` in model pixels. It moves
with its bone, `gun` by default.

| Part field | Default | Meaning |
|---|---|---|
| `model` | required | Item model drawn for the part |
| `bone` | `gun` | Animation bone the part follows |
| `attachment` | none | Only shown while this attachment is fitted |
| `hidden_by` | none | Hidden while any of these attachments is fitted (iron sights under a scope) |
| `flash` | false | A muzzle flash, only shown just after a shot |
| `sight` | none | Eye point while aiming, used instead of the gun's while this attachment part shows |
| `magazine` | none | A magazine part: `true` for any magazine, or a magazine id to show only that one (an extended magazine). Shown while a magazine is in the gun and during reloads, so the reload clip can swap it. Guns loaded from the inventory always show `true` parts and those of their first magazine |

**Flash.** `tff:item/muzzle_flash` is a ready-made pixel-art flash. A custom one is modelled with
its base on the model centre (8, 8, 8) and the flame toward -Z. It is moved to the `muzzle` point
and turned by a quarter turn and sized a little differently for every shot.

**Sights.** In the settled `aim` pose the gun is slid sideways and up so that the `sight` point sits
on the crosshair. Put the point where the eye would be, looking along the sights. The shotgun's
sits just above its hammer, because the single centred hammer would block the front bead otherwise.

**Model properties.** A `tff:gun` model can sit inside vanilla's `select`, `condition` and
`range_dispatch` item models like any other, for example to give a gun a different inventory icon
while it's empty. The framework adds the properties `tff:reloading` and `tff:aiming` (conditions),
`tff:has_magazine` (condition: a magazine is in, or the gun is loaded from the inventory),
`tff:reload_progress` (0 to 1) and `tff:ammo` (rounds loaded, also in a magazine item) for `range_dispatch`, and
`tff:attachment` (select, with `"slot": "scope"`, giving the fitted attachment's id).

## 4. Animation: `assets/<ns>/tff/animations/<name>.json`

```json
{
  "bones": {
    "root": {"pivot": [8, 4, 13]},
    "gun": {"parent": "root", "pivot": [8, 4, 13]},
    "bolt": {"parent": "gun", "pivot": [9, 8, 10]},
    "right_arm": {"parent": "gun", "pivot": [8.3, 4, 13], "rotation": [58, 35, 0]},
    "left_arm": {"parent": "gun", "pivot": [8, 3, 1], "rotation": [49, -38, 0]}
  },
  "clips": {
    "idle": {"loop": true, "length": 4, "bones": {"root": {"rotation": {
      "0": [0, 0, 0], "2": {"value": [0.4, 0, 0.2], "easing": "in_out_sine"}, "4": {"value": [0, 0, 0], "easing": "in_out_sine"}}}}},
    "aim": {"bones": {"root": {"position": [0, 0, 10]}}},
    "fire": {"length": 0.4, "bones": {"root": {"rotation": {
      "0": [0, 0, 0], "0.04": {"value": [8, 0, 0], "easing": "out_quad"}, "0.4": {"value": [0, 0, 0], "easing": "out_back"}}}}},
    "reload": {"length": 1.5, "bones": {"bolt": {"position": {
      "0.2": [0, 0, 0], "0.3": {"value": [0, 0, 3], "easing": "out_quad"}, "1.2": [0, 0, 3], "1.3": {"value": [0, 0, 0], "easing": "in_quad"}}}}}
  }
}
```

### Bones

| Field | Default | Meaning |
|---|---|---|
| `parent` | none | Parent bone, which the bone moves with |
| `pivot` | `[0, 0, 0]` | Point that rotation and scale happen around |
| `position`, `rotation`, `scale` | `[0, 0, 0]`, `[0, 0, 0]`, `[1, 1, 1]` | Rest pose; clips add to it |
| `view_only` | false | Only moves in first person (see below) |

A bone's transform is `translate(position) · translate(pivot) · rotate(rotation) · scale(scale) ·
translate(-pivot)`, on top of its parent's. Positive X rotation raises the muzzle, positive Y turns
it left and positive Z rolls the top to the left (applied X first, then Y, then Z). +Z is toward the
player. A scale of 0 on any axis hides the bone and its children.

Names the framework knows:

- `root`: the whole first-person view model. The hold angle, idle sway, aiming, sprinting and the
  fire kick move it.
- `gun`: the gun itself, child of `root`. Parts follow it by default, and the right arm usually
  hangs on it, so the gun and the hand on its grip move together (the shotgun tilts it to reload).
- `right_arm`, `left_arm`: the player's arms, drawn in first person with their skin, slim arms and
  sleeves. The middle of the hand sits on the bone's pivot. With no rotation the arm points
  straight ahead (hand toward -Z, shoulder toward +Z) with the back of the forearm up, and rotating
  the bone swings it around the hand: positive X drops the shoulder end, positive Y moves it right.
  Arm size is the display scale times the bone's scale, where 1 is vanilla's size: the shotgun's
  display scale is 1, so its arm bones need no scale, while a gun shown at 0.85 would give them
  1.18. Parent an arm to the part its hand holds: the shotgun's left arm
  is a child of the barrel and rides along when the barrel opens. Minecraft's arms are thick and
  only 12 pixels long, so keep the cut shoulder end below the bottom of the screen in every clip.

`root`, `gun`, the arms and any bone with `"view_only": true` only move in first person. In third
person, in the inventory and on the ground they sit exactly on their parent, while the other bones
(a bolt, a barrel that opens) animate everywhere. Mark a part view-only when it leaves the gun in
first person, like a round the hand brings in: in third person the player model's arms keep
vanilla's crossbow pose, so the round would float beside the player.

### Clips

The framework plays clips by name. All are optional.

| Clip | When |
|---|---|
| `idle` | Always, as a looping sway (a quarter of it while aiming) |
| `aim` | Blended in while aiming down sights |
| `sprint` | Blended in while sprinting |
| `loaded`, `empty` | Held while the gun has rounds, or none (a slide locked back, a hammer down) |
| `fire` | Once per shot. `fire_aim` replaces it while aiming; without one, `fire` plays at 60% while aiming |
| `dry_fire` | Once per trigger pull on an empty gun |
| `cycle` | While working a manual action, stretched over `action.ticks`. `cycle_aim` replaces it while aiming, if there is one |
| `reload` | During a reload, stretched over `reload.ticks` |
| `reload_empty` | Instead of `reload` for an empty reload (no round chambered), stretched over `reload.empty.ticks`. Without it, `reload` plays |
| `reload_round` | For each further round of a `per_round` reload, stretched over `round_ticks`. Without it, `reload` plays again |
| `reload_end` | During the closing step of a reload (`end_ticks`), stretched over it |

Clips add up by weight: a fire kick plays on top of whatever pose the gun is in. Positions and
rotations add, scales multiply. A clip that doesn't loop holds its last frame, so a clip of
constant values is simply a pose (that is how `aim` and `sprint` usually look). Give the `reload`
clip a `length` of `reload.ticks / 20` seconds, so its keyframe times are real seconds and line up
with the sound cues (the shotgun's is 1.8 for 36 ticks). When a reload step is cut short (a click
closes the bolt mid-round), its clip fades out over 0.2 seconds while the next one fades in.

A clip has `length` in seconds (defaults to its last keyframe), `loop` (default false) and
`bones`, which maps bone names to `position`, `rotation` and `scale` channels. A channel is a
constant `[x, y, z]`, or keyframes: an object of `"<seconds>": value`, where a value is `[x, y, z]`
or `{"value": [x, y, z], "easing": "out_quad"}`. The easing shapes the way into that keyframe from
the one before. Before the first keyframe and after the last, the value holds.

Easings: `linear` (the default), `step`, `catmullrom`, `in_sine`, `out_sine`, `in_out_sine`,
`in_quad`, `out_quad`, `in_out_quad`, `in_cubic`, `out_cubic`, `in_out_cubic`, `in_back`,
`out_back`, `in_out_back` and `out_bounce`. An `ease_` prefix is fine. Keyframes in Blockbench's
Bedrock style (`{"post": [x, y, z], "lerp_mode": "catmullrom"}`) are read too, but check their
rotation directions against the ones above.

### Style

Simple Animated Guns is the reference for looks and Techguns for kicks, flashes and reloads. In
practice that means:

- Few keyframes, short holds and plain easings: `out_quad` into a move, `in_quad` into a stop,
  `out_back` for a small overshoot when something snaps home. No wobble beyond the slow idle sway.
- Big, readable moves. Tilt the gun so the action faces the camera, open it, swap the round or
  magazine, close it, settle. The shotgun's reload takes 1.8 seconds.
- A kick is a quick jump up and back (about 0.04 s) and a slower settle (0.3 to 0.4 s). The camera
  recoil from the gun's `recoil` stats does the rest.
- Keep parts blocky and textures on the pixel grid. The arms are the player's own skin.

## 5. Trying it out

- `python3 tools/preview/viewmodel.py mymod:rifle --out hip.png` draws the first-person view
  without launching the game: flat-coloured boxes with the crosshair and the hotbar marked, through
  the same transforms as the game. Add `--aim 1`, `--sprint 1`, `--fire 0.04` (seconds since the
  shot), `--reload 0.5` (progress), `--attachment mymod:rifle_scope`, or `--reload-sheet 12` for a
  sheet of reload frames. `--sheet cycle` (or `reload`, `reload_round`, `reload_end`) with
  `--frames 12` draws a sheet of any of those clips. It needs numpy and Pillow and reads files under
  `common/src/main/resources`.
- In game, F3+T reloads animation files along with the models, so keyframes can be tuned without
  restarting.
- `./gradlew :fabric:runClientGameTest` plays the shotgun's and the Mosin-Nagant's in-game tests, and
  one for ammo types and tracers, and saves screenshots of every animation (see [KNOWN_ISSUES.md](KNOWN_ISSUES.md) for running it in the
  cloud). Copy one for a new gun.
- A part whose `bone` isn't in the animation file is drawn still. A missing or broken animation
  file leaves the whole gun still and without arms, and the log says what failed to load.

## Headshots

A bullet that hits a head does the server config's `headshot_multiplier` times its damage (1.5 by
default, in `config/tff.json`; 1 turns headshots off), and throws crit sparks if `headshot_sparks`
is on. Head files, `data/<ns>/tff/head/<name>.json`,
say where heads are. The framework ships them for every vanilla mob in `data/tff/tff/head/`; a mod
that adds mobs adds its own.

```json
{
	"entities": ["minecraft:cow", "minecraft:mooshroom"],
	"boxes": [
		{"from": [-5, 16, 6.5], "to": [5, 32, 24]}
	]
}
```

| Field | Default | Meaning |
|---|---|---|
| `entities` | required | A mob id, a list of them, or a `#tag` |
| `boxes` | required | Head boxes, each from one corner to the opposite one. An empty list means the mob has no head (slimes, ghasts) |
| `baby_boxes` | `boxes`, shrunk | Boxes for babies, for mobs whose babies have a model of their own with a bigger head |

- Boxes are in pixels from the middle of the mob's feet: `x` to its left, `y` up and `z` forward,
  the way its body faces. They turn with the body and are written for the mob at its normal size
  (for `baby_boxes`, the baby's). On a bigger or smaller mob, such as one with the scale attribute,
  a baby without `baby_boxes` or a crouching player, they stretch with its hitbox.
- What counts is the point where the bullet first touches the hitbox, and that point is always on
  the hitbox's surface. So a box has to reach past the hitbox on every side the head can be shot
  from. The zombie's box covers the whole width of its hitbox from 24 px up and goes past the top,
  so shots from the front, back, sides and above all count. A cow's head sticks out in front of its
  hitbox, so its box starts just inside the front face and only hits on that face count.
- Numbers come from the mob's model: a model point at height `y` (pivot included) is `24 - y`
  pixels above the feet, and the model's `-z` is forward. Multiply by the renderer's scale if it
  scales the model (a wither is drawn at 2x).
- A mob in no head file is taken to have its head on top: everything from a little below its eyes
  (12 % of its height) up. The ender dragon's head part always counts. Mobs that are sleeping,
  swimming, crawling, gliding with elytra or riptide-spinning take no headshots.
- If two files list the same mob, the one whose id sorts last wins. A datapack can override a file
  by adding its own under a later name, or replace it by using the same id
  (`data/tff/tff/head/humanoid.json` for zombies and skeletons).
