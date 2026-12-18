# Claim Regen (Fabric, Minecraft 26.3)

Requires Fabric Loader 0.20.1+ and Fabric API. Runs server-side only, so players don't need it installed.

## Commands
- `/claim`: claim the chunk you're standing in (64 per player, ops have no limit)
- `/unclaim`: unclaim it (owner or op)
- `/claim info`: who owns this chunk
- `/claim list`: your claims
- `/claim regennow` (op): regenerate every pending explosion immediately

## What claims do
Any explosion (TNT, creepers, beds, anchors, crystals, fireballs, wither skulls) inside a claimed chunk:
- removes the blocks without dropping anything (so there are no duplicated items)
- after 5 minutes puts every block back exactly as it was: chests and their contents, unopened loot chests,
  furnaces, shulkers, signs, banners, spawners, door halves, torches and so on
- never overwrites anything a player has placed in the crater since
- doesn't hurt item frames, paintings, armor stands, dropped items or chest/hopper minecarts
- bumps any player standing where a block comes back up to free space

Pending regens are saved in `world/data/claimregen.dat`, so they survive restarts.
TNT blocks and fluids are left alone (TNT still chain-reacts and isn't restored).

Change `REGEN_DELAY_TICKS` / `MAX_CLAIMS_PER_PLAYER` in `ClaimRegen.java`, then rebuild with `./gradlew build`.
