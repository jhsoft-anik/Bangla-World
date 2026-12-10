---
name: JO Land Game Dev
description: Project workflow for the JO Land Android open-world game — custom OpenGL engine, GLB city/vehicles, Bangladesh landmarks. Use for any JO Land feature, asset, city, vehicle, or gameplay change.
---

# JO Land Game Development

JO Land is a native Android (Kotlin + Jetpack Compose) low-poly open-world game
with a hand-written OpenGL ES engine (no Unity/Godot). Repo:
`github.com/jhsoft-anik/Bangla-World`, local copy in `Bangla-World/`.
ApplicationId stays unchanged across renames (updates must install in place).

## Architecture map

- `engine/BanglaWorldRenderer.kt` — render loop, vehicle/NPC/traffic drawing,
  GLB vehicle + animated life + city drawing (textured pass).
- `engine/DhakaWorldBuilder.kt` — procedural world: terrain, roads, bridges,
  Bangladesh landmarks (Sangsad, Lalbagh, Ahsan Manzil, Hatirjheel, Baitul
  Mukarram, stadium, airport, metro...), districts, colliders, `getTerrainHeight`.
- `engine/GlbStaticModel.kt` — static GLB loader (vehicles/buildings/props).
- `engine/GlbAnimatedModel.kt` — skinned GLB + animation clip playback.
- `engine/GlbCharacterModel.kt` — player hero GLB (procedural bone posing);
  **canonical source for quaternion/matrix and skinning code — copy from it
  and diff-check sign/order before reusing elsewhere.**
- `engine/GlbCityCatalog.kt` — measured native dims + categories for city GLBs.
- `engine/DynamicEntities.kt` — procedural vehicle/weapon meshes (fallbacks).
- `game/GameModels.kt` — `VehicleType`, weapons, catalog (landmarks, missions,
  properties, heist spots). `game/GameViewModel.kt` — economy/missions/wanted.
- `game/GitHubUpdater.kt` — in-app update check against GitHub Releases.

## Hard rules (learned the hard way)

1. **Batch big updates, then build once.** Accumulate a whole phase locally;
   push + CI once per big update. No push-per-small-fix (GitHub Actions
   minutes are limited). Review compile risks thoroughly before pushing —
   there is no local Android SDK, CI is the compiler.
2. **Landmarks stay.** Bangladesh heritage structures and their mission
   coordinates are never removed or moved by GLB city work. GLB fills the
   generic city around them.
3. **Every GLB gets a procedural fallback.** If a GLB fails to parse/load,
   the old procedural mesh must still render. Loaders return null on failure.
4. **Ground-snap everything.** Models are normalized (ground at Y=0) and
   placed at `getTerrainHeight(x,z)`. Real footprint AABB colliders for
   buildings/props; keep the `road network has zero collider overlaps`
   unit test green (check roads with padding before placing).
5. **Never trust a model's orientation or scale.** Analyse first (see the
   `glb-pipeline` skill): front direction, scale family, origin, skins/clips.
6. **Curate assets.** Dedupe by MD5/name, skip off-theme or duplicate
   variants, downscale huge textures. APK budget matters; big optional
   packs belong in on-demand downloads, not the base APK.
7. **User-supplied files are read-only.** Copy curated files into
   `app/src/main/assets/...` with safe filenames; never modify uploads.
8. **Check licenses** for models from unknown sources before public release.
9. **Git FS quirk (sdcard):** if `git add` silently misses an edit, stage via
   stdin: `git hash-object -w --stdin < file`, then
   `git update-index --cacheinfo 100644,<hash>,<path>`; verify with
   `git show :<path> | grep <marker>` before committing.
10. **Signing:** CI uses the `DEBUG_KEYSTORE_BASE64` GitHub Secret (stable
    key). Never rotate it casually — updates must keep installing in place.
    Local backup (never share/delete):
    `/storage/emulated/0/Game Own/bangla-world-debug.keystore`.

## Verification checklist before each push

- Kotlin: imports for every maths call, exhaustive `when (VehicleType)`,
  no unresolved references, named-arg names match loader signatures.
- GLB: front direction verified, scale normalized, origin grounded,
  collider footprint matches visual footprint.
- Tests that CI will run: app-name string, road-collider overlap, catalog.
- `git status` clean of `.env`, keystores, build outputs; staged blobs
  verified for edited files (see rule 9).
