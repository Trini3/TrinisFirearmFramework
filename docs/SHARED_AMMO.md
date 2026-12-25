# Sharing ammo between gun packs

When guns of several packs fire the same round, the packs share it: one item, one recipe, one set of
stats, however many of those packs are installed. The framework doesn't hold a list of rounds. Each
pack brings the rounds its own guns fire, so a pack works on its own, only ammo that is in use shows
up in the game, and a pack update can add new ammo without an update of the framework.

## How it works

- A shared round belongs to no pack. It is one folder in `ammo/` with a version number, and its files
  are in the `tff_ammo` namespace.
- Every pack whose guns fire the round keeps a copy of that folder. The build
  (`gradle/shared-ammo.gradle`) turns each folder into a tiny mod inside the pack's jar.
- The mod loader never loads the same mod twice. When several installed packs bring the round, it
  loads only the copy with the highest version, so updating one pack updates the round for all.
- The framework registers the round's item, so shared rounds need no Java.

The 7.62x54R rounds in this repository are the example: the test Mosin-Nagant and the test carbine
both fire them, and neither owns them.

## Adding a round to a pack

**If another pack already has it,** copy its folder from `ammo/` as it is, and list the round in
your gun:

```json
"ammo": ["tff_ammo:762x54r"]
```

**If it is new,** make the folder. For a 9x19 round:

```
ammo/9x19/
  shared.json                                   {"name": "9x19 Round", "version": 1}
  data/tff_ammo/tff/ammo/9x19.json              stats, with "item": "tff_ammo:9x19_round"
  data/tff_ammo/recipe/9x19_round.json
  assets/tff_ammo/items/9x19_round.json
  assets/tff_ammo/models/item/9x19_round.json
  assets/tff_ammo/textures/item/9x19_round.png
  assets/tff_ammo/lang/en_us.json               {"item.tff_ammo.9x19_round": "9x19 Round"}
```

The stats are the usual ammo file (see [GUNS.md](GUNS.md#ammo-datanstffammonamejson)).
`shared.json` is only read by the build; its name is the one shown in the mod list.

Two packs only share a round if both call it the same. Name the folder and the ammo file by the
round's usual designation, in lower case and without dots: `9x19`, `762x54r`, `556x45`,
`12ga_buckshot`. Variants add a word: `762x54r_tracer`, `762x54r_ap`.

## Rules

- **Start from the newest copy of a folder, and raise `version` by one whenever anything in it
  changes.** Otherwise players can end up with another pack's old copy.
- **Never rename or remove a round, item or recipe** once a pack with it is out. Players have them in
  their worlds, and other packs' guns name them.
- **A round's stats count for every pack.** For a gun that should hit harder or shoot faster with the
  same round, use its `damage_multiplier` and `velocity_multiplier`.
- **One folder per round,** variants included, so packs can take just the ones they need. If a recipe
  uses another shared round (the tracer's uses the ball round), bring that folder too.
- **Give each round a recipe of its own.** When two recipes fit the same crafting grid, the game only
  makes one of them.
- **Don't register the item in Java.** The framework registers every item a shared ammo file names,
  and a second registration stops the game.
- **Delete the folders none of your guns use,** such as the test rounds in a pack without the test
  guns.

## Rounds that only other packs bring

A gun may also list shared rounds its own pack doesn't bring, such as an armour-piercing variant from
another pack. While no installed pack brings the round, the gun ignores it: it isn't offered by the
switch key or the Load Plan screen, and ready-made loads that use it are left out. It works as soon
as a pack with the round is installed. List your own round first: a gun without a load plan loads the
first round in its `ammo` list that the shooter carries.

## Magazines, and ammo that isn't shared

- Magazines that fit guns of several packs work the same way: a folder in `ammo/` with a
  `data/tff_ammo/tff/magazine/<folder name>.json` and the item's assets.
- Ammo that only makes sense in one pack stays in that pack's own namespace, with
  `TffApi.registerItem` as in [GUNS.md](GUNS.md#1-register-the-items). The test shotgun's shell is
  done that way. Moving it to `tff_ammo` later changes its id, so decide before the pack is out.

## Packs with a build of their own

Packs can only be installed side by side when each is a mod of its own, with its own id in
`fabric.mod.json` and `"depends": {"tff": "*"}`. To share ammo, such a pack needs one file from this
repository, `gradle/shared-ammo.gradle`, applied after Loom, and the `ammo/` folder next to its root
`build.gradle`:

```groovy
plugins { id 'net.fabricmc.fabric-loom' version '1.19.4' }
apply from: 'gradle/shared-ammo.gradle'
```
