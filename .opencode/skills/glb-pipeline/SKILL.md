---
name: GLB Pipeline
description: Analyse and integrate .glb assets into JO Land — inventory, scale/front-direction detection, normalization, skins and animation clips, placement with colliders. Use whenever the user supplies GLB/zip model packs.
---

# GLB Asset Pipeline

## 1. Inventory before touching code

- List zip contents (`zipfile` in Python, no extraction needed for names).
- Dedupe against files already in the repo and previous packs by **MD5**
  (same basename can be a different model; same MD5 = same file).
- For every GLB record: file size, vertex/index counts, primitives,
  materials, embedded textures (size + pixel dims), skins, animation names,
  has-NORMAL / has-UV per primitive.
- Extract a working copy to a temp dir for analysis; originals stay untouched.

## 2. Measure world bounds correctly

Bake node globals (translation ∘ quaternion-rotation ∘ scale, parent ∘ local)
and transform actual vertices — never trust accessor min/max alone, and never
trust a single global scale: packs mix scale families (true metres,
Quaternius-style FBX ×100 nodes, "Poly" giant units, toy miniature units).
Record native `sizeX/sizeY/sizeZ` per asset for the catalog.

## 3. Determine the front direction empirically

Pick the method that applies, in this order:

1. **Named wheel nodes** — bake node world centres; `Front*Wheel` positions
   give the forward axis/sign directly.
2. **Longitudinal profile** — bin vertices along the length axis: hood/bow/
   nose ends are low, narrow or tapered; cargo boxes and cockpits sit behind
   the hood; a tank cannon is a thin spike past the hull at the front.
3. **Side-view render** — software-render the baked triangles (orthographic,
   material colours, depth-tested) and look at the silhouette: windshield,
   steering wheel, handlebars, tail fin, bow tip are unmistakable.
4. Characters: T-pose front view + profile for toes/face; same-rig families
   (same exporter) share conventions — verify at least one per family.

Game convention: **front = +Z, up = +Y**. Fix mismatches with the loader's
yaw correction (180° for −Z fronts, ±90° for ±X fronts) and record it in
the loading spec. Always diff any copied quaternion/matrix code against
`GlbCharacterModel.kt` — one swapped sign once flipped every FBX vehicle
upside down.

## 4. Pick the loader

- Static, no skin → `GlbStaticModel` (bakes node transforms; computes flat
  normals when NORMAL is missing; colour-factor materials become 1×1
  textures; embedded textures only).
- Skinned + animation clips → `GlbAnimatedModel` (skin0 is fine when every
  skin in the file shares the same joint list — verify before assuming).
- Player hero rigs (game's own characters) → existing `GlbCharacterModel`.

Normalization modes: vehicles by **length**, buildings/trees/props by
**height** (`targetHeight`), fish by length. Family coherence beats per-model
guesses: scale a whole pack family by one factor via per-asset ref heights.

## 5. Placement in the world

- Ground-snap: `y = getTerrainHeight(x, z)`; loader grounds origins at Y=0.
- Footprint from catalog native dims × (target/native height); swap W/D at
  yaw 90°/270°. Register that exact AABB as the collider.
- Clearance checks before placing: roads (with padding), water, landmarks
  (radius), existing colliders, mission/property points.
- Deterministic hash placement (seeded by grid coords) so builds/tests are
  reproducible. Same model loaded once, drawn many times with per-placement
  matrix scale/yaw; cull by distance (130 m LOW / 200 m otherwise).

## 6. Animation specifics

- Clip names vary (`Idle`, `AnimalArmature|Idle`, `Man_Walk`...): resolve by
  exact match first, then substring preference lists.
- Duplicate clips with/without armature prefix are common — pick plain names.
- Walk clips may contain root translation; patrol movement in the renderer
  plus root motion can double-move. Prefer in-place clips where possible.
- Idle/Eating/Swim loops: loop with modulo duration; phase-offset per
  placement so a herd does not move in sync.
