package com.example.engine

/**
 * One placed GLB city object (building / prop / tree / rock) in the world.
 * The model is uploaded once at its catalog reference height; [scale] is the
 * per-placement multiplier applied on top (targetHeight / refHeight).
 */
data class GlbPlacement(
  val assetPath: String,
  val x: Float,
  val y: Float,
  val z: Float,
  val yawDeg: Float,
  val scale: Float,
)

/**
 * Catalog entry for one GLB city asset.
 * [nativeW]/[nativeH]/[nativeD] are the raw GLB bounds measured from the files;
 * [refHeight] is the height (metres) the model is normalized to on upload,
 * preserving each pack family's internal proportions.
 */
data class CityAssetSpec(
  val path: String,
  val category: String,
  val nativeW: Float,
  val nativeH: Float,
  val nativeD: Float,
  val refHeight: Float,
)

object GlbCityCatalog {

  val specs: List<CityAssetSpec> = listOf(
    // ---- City Kit skyscrapers (family scale x8) ----
    CityAssetSpec("city/buildings/citykit_sky_a.glb", "SKY", 1.24f, 2.88f, 1.24f, 23f),
    CityAssetSpec("city/buildings/citykit_sky_b.glb", "SKY", 1.24f, 4.48f, 1.24f, 36f),
    CityAssetSpec("city/buildings/citykit_sky_c.glb", "SKY", 1.24f, 4.08f, 1.37f, 33f),
    CityAssetSpec("city/buildings/citykit_sky_d.glb", "SKY", 1.24f, 5.50f, 1.37f, 44f),
    CityAssetSpec("city/buildings/citykit_sky_e.glb", "SKY", 1.24f, 3.15f, 1.24f, 25f),
    CityAssetSpec("city/buildings/citykit_sky_f.glb", "SKY", 1.24f, 4.08f, 1.24f, 33f),
    // ---- City Kit large buildings ----
    CityAssetSpec("city/buildings/citykit_large_a.glb", "LARGE", 2.04f, 1.68f, 1.24f, 13.5f),
    CityAssetSpec("city/buildings/citykit_large_b.glb", "LARGE", 0.84f, 1.68f, 0.84f, 13.5f),
    CityAssetSpec("city/buildings/citykit_large_c.glb", "LARGE", 0.97f, 1.68f, 0.84f, 13.5f),
    CityAssetSpec("city/buildings/citykit_large_d.glb", "LARGE", 1.24f, 1.68f, 1.24f, 13.5f),
    CityAssetSpec("city/buildings/citykit_large_e.glb", "LARGE", 1.24f, 2.08f, 1.34f, 16.5f),
    CityAssetSpec("city/buildings/citykit_large_f.glb", "LARGE", 2.04f, 1.50f, 0.84f, 12f),
    CityAssetSpec("city/buildings/citykit_large_g.glb", "LARGE", 2.32f, 2.48f, 1.82f, 20f),
    // ---- City Kit low / low-wide buildings ----
    CityAssetSpec("city/buildings/citykit_low_a.glb", "LOW", 0.50f, 1.77f, 0.50f, 14f),
    CityAssetSpec("city/buildings/citykit_low_b.glb", "LOW", 0.50f, 1.75f, 0.50f, 14f),
    CityAssetSpec("city/buildings/citykit_low_c.glb", "LOW", 0.50f, 2.22f, 0.50f, 17.5f),
    CityAssetSpec("city/buildings/citykit_low_d.glb", "LOW", 0.50f, 1.85f, 0.50f, 15f),
    CityAssetSpec("city/buildings/citykit_low_f.glb", "LOW", 0.50f, 1.98f, 0.50f, 16f),
    CityAssetSpec("city/buildings/citykit_low_g.glb", "LOW", 0.50f, 2.25f, 0.50f, 18f),
    CityAssetSpec("city/buildings/citykit_low_i.glb", "LOW", 0.50f, 1.75f, 0.50f, 14f),
    CityAssetSpec("city/buildings/citykit_low_j.glb", "LOW", 0.50f, 2.00f, 0.50f, 16f),
    CityAssetSpec("city/buildings/citykit_low_n.glb", "LOW", 0.50f, 2.10f, 0.50f, 17f),
    CityAssetSpec("city/buildings/citykit_lowwide_a.glb", "LOW", 1.00f, 1.15f, 0.50f, 9f),
    CityAssetSpec("city/buildings/citykit_lowwide_b.glb", "LOW", 1.00f, 1.10f, 0.50f, 9f),
    // ---- City Kit small buildings / houses ----
    CityAssetSpec("city/buildings/citykit_small_a.glb", "SMALL", 0.84f, 1.28f, 0.94f, 10f),
    CityAssetSpec("city/buildings/citykit_small_b.glb", "SMALL", 0.84f, 0.88f, 0.94f, 7f),
    CityAssetSpec("city/buildings/citykit_small_c.glb", "SMALL", 0.84f, 1.28f, 0.94f, 10f),
    CityAssetSpec("city/buildings/citykit_small_d.glb", "SMALL", 0.84f, 1.28f, 0.97f, 10f),
    CityAssetSpec("city/buildings/citykit_small_e.glb", "SMALL", 1.64f, 0.88f, 0.97f, 7f),
    CityAssetSpec("city/buildings/citykit_small_f.glb", "SMALL", 0.84f, 1.28f, 0.84f, 10f),
    // ---- City Pack buildings ----
    CityAssetSpec("city/buildings/pack_big_building.glb", "PACK", 4.71f, 5.68f, 4.39f, 12.5f),
    CityAssetSpec("city/buildings/pack_brown_building.glb", "PACK", 2.28f, 4.08f, 2.20f, 9f),
    CityAssetSpec("city/buildings/pack_green_building.glb", "PACK", 2.42f, 3.48f, 1.34f, 8f),
    CityAssetSpec("city/buildings/pack_red_building.glb", "PACK", 2.42f, 3.48f, 1.34f, 8f),
    CityAssetSpec("city/buildings/pack_red_corner.glb", "PACK", 1.33f, 3.47f, 1.34f, 7.5f),
    CityAssetSpec("city/buildings/pack_gb_blank.glb", "PACK", 2.42f, 3.48f, 1.33f, 8f),
    CityAssetSpec("city/buildings/pack_rb_blank.glb", "PACK", 2.42f, 3.48f, 1.33f, 8f),
    CityAssetSpec("city/buildings/pack_pizza_corner.glb", "PACK", 1.33f, 3.47f, 1.34f, 7.5f),
    // ---- Nature ----
    CityAssetSpec("city/nature/citypack_tree.glb", "TREE", 308.41f, 509.09f, 323.74f, 7f),
    CityAssetSpec("city/nature/megakit_tree.glb", "TREE", 3.83f, 9.44f, 3.76f, 7.5f),
    CityAssetSpec("city/nature/outdoor_tree.glb", "TREE", 9.45f, 14.64f, 9.57f, 8.5f),
    CityAssetSpec("city/nature/megakit_pine.glb", "TREE", 6.42f, 8.72f, 6.22f, 8f),
    CityAssetSpec("city/nature/bamboo.glb", "TREE", 7.06f, 10.85f, 6.37f, 6f),
    CityAssetSpec("city/nature/megakit_bush.glb", "BUSH", 1.91f, 1.58f, 1.97f, 1.3f),
    CityAssetSpec("city/nature/megakit_rock.glb", "ROCK", 3.05f, 1.90f, 2.48f, 1.7f),
    CityAssetSpec("city/nature/dune_tile.glb", "DUNE", 30033.8f, 7112.54f, 30000.3f, 3.2f),
    // ---- Downloaded nature pack v1 (packs/nature-v1/nature/*, mandatory gate) ----
    CityAssetSpec("packs/nature-v1/nature/pine2.glb", "PACKTREE", 3.61f, 7.39f, 4.00f, 8f),
    CityAssetSpec("packs/nature-v1/nature/tree2.glb", "PACKTREE", 4.46f, 7.64f, 4.28f, 7.5f),
    CityAssetSpec("packs/nature-v1/nature/deadtree.glb", "PACKTREE", 6.39f, 13.28f, 6.43f, 9f),
    CityAssetSpec("packs/nature-v1/nature/bush_flowers.glb", "BUSH", 1.91f, 1.58f, 1.97f, 1.3f),
    CityAssetSpec("packs/nature-v1/nature/fern.glb", "GROUND", 9.05f, 2.69f, 8.49f, 1.1f),
    CityAssetSpec("packs/nature-v1/nature/plant_big.glb", "GROUND", 1.31f, 0.25f, 1.36f, 0.45f),
    CityAssetSpec("packs/nature-v1/nature/clover.glb", "GROUND", 0.80f, 1.14f, 0.76f, 0.7f),
    CityAssetSpec("packs/nature-v1/nature/mushroom.glb", "GROUND", 0.56f, 0.46f, 0.78f, 0.55f),
    CityAssetSpec("packs/nature-v1/nature/grass.glb", "GROUND", 0.64f, 1.33f, 0.74f, 0.75f),
    CityAssetSpec("packs/nature-v1/nature/tall_grass.glb", "GROUND", 0.90f, 1.87f, 0.99f, 0.9f),
    CityAssetSpec("packs/nature-v1/nature/rock_path.glb", "ROCKPATH", 2.11f, 0.11f, 2.13f, 0.18f),
    // ---- Downloaded nature pack v2 (Ultimate Nature group files, per-mesh variants) ----
    CityAssetSpec("packs/nature-v2/nature/ult_trees.glb#0", "PACKTREE", 4.05f, 6.87f, 2.74f, 7.5f),
    CityAssetSpec("packs/nature-v2/nature/ult_trees.glb#2", "PACKTREE", 5.04f, 5.28f, 2.88f, 7f),
    CityAssetSpec("packs/nature-v2/nature/ult_trees.glb#4", "PACKTREE", 3.10f, 2.98f, 2.57f, 5.5f),
    CityAssetSpec("packs/nature-v2/nature/ult_pines.glb#0", "PACKTREE", 3.31f, 4.30f, 3.29f, 7f),
    CityAssetSpec("packs/nature-v2/nature/ult_pines.glb#2", "PACKTREE", 1.76f, 2.35f, 1.75f, 5f),
    CityAssetSpec("packs/nature-v2/nature/ult_pines.glb#4", "PACKTREE", 3.28f, 6.91f, 2.98f, 8f),
    CityAssetSpec("packs/nature-v2/nature/ult_palms.glb#0", "PACKTREE", 4.47f, 4.67f, 4.22f, 6.5f),
    CityAssetSpec("packs/nature-v2/nature/ult_palms.glb#2", "PACKTREE", 4.75f, 3.65f, 4.95f, 6f),
    CityAssetSpec("packs/nature-v2/nature/ult_palms.glb#4", "PACKTREE", 5.58f, 5.28f, 4.77f, 7f),
    CityAssetSpec("packs/nature-v2/nature/ult_birch.glb#0", "PACKTREE", 3.43f, 5.75f, 2.27f, 7f),
    CityAssetSpec("packs/nature-v2/nature/ult_birch.glb#2", "PACKTREE", 2.78f, 4.21f, 1.84f, 6f),
    CityAssetSpec("packs/nature-v2/nature/ult_birch.glb#4", "PACKTREE", 3.35f, 7.57f, 2.81f, 8.5f),
    CityAssetSpec("packs/nature-v2/nature/ult_maples.glb#0", "PACKTREE", 7.01f, 7.28f, 5.08f, 8f),
    CityAssetSpec("packs/nature-v2/nature/ult_maples.glb#2", "PACKTREE", 8.98f, 6.99f, 6.61f, 8f),
    CityAssetSpec("packs/nature-v2/nature/ult_maples.glb#4", "PACKTREE", 6.23f, 6.64f, 4.90f, 7.5f),
    CityAssetSpec("packs/nature-v2/nature/ult_twisted.glb", "PACKTREE", 9.49f, 15.66f, 9.39f, 9f),
    CityAssetSpec("packs/nature-v2/nature/ult_rocks.glb#0", "GROUPROCK", 0.86f, 2.15f, 0.81f, 1.6f),
    CityAssetSpec("packs/nature-v2/nature/ult_rocks.glb#2", "GROUPROCK", 1.05f, 1.12f, 1.08f, 1.2f),
    CityAssetSpec("packs/nature-v2/nature/ult_rocks.glb#4", "GROUPROCK", 1.29f, 1.69f, 1.32f, 1.5f),
    // ---- Enterable interior furniture (Office Pack, sky-platform rooms) ----
    CityAssetSpec("city/interior/desk.glb", "INTERIOR", 1.25f, 0.43f, 0.62f, 0.75f),
    CityAssetSpec("city/interior/chair.glb", "INTERIOR", 24.17f, 45.17f, 24.05f, 0.95f),
    CityAssetSpec("city/interior/computer.glb", "INTERIOR", 604.61f, 283.62f, 547.24f, 0.55f),
    CityAssetSpec("city/interior/couch_small.glb", "INTERIOR", 2.11f, 1.27f, 1.99f, 0.9f),
    CityAssetSpec("city/interior/table.glb", "INTERIOR", 2.13f, 1.10f, 0.82f, 0.78f),
    CityAssetSpec("city/interior/lamp.glb", "INTERIOR", 0.58f, 1.55f, 0.43f, 1.5f),
    CityAssetSpec("city/interior/shelf.glb", "INTERIOR", 0.38f, 1.88f, 2.11f, 1.8f),
    CityAssetSpec("city/interior/cabinet.glb", "INTERIOR", 0.50f, 0.49f, 0.30f, 1.1f),
    CityAssetSpec("city/interior/book_stack.glb", "INTERIOR", 0.86f, 0.60f, 0.86f, 0.35f),
    CityAssetSpec("city/interior/coffee_table.glb", "INTERIOR", 1.17f, 0.59f, 0.63f, 0.45f),
    // ---- Street props ----
    CityAssetSpec("city/props/prop_traffic_light.glb", "PROP", 5.34f, 4.66f, 1.92f, 4.2f),
    CityAssetSpec("city/props/prop_lamp.glb", "PROP", 0.28f, 0.85f, 0.31f, 3.2f),
    CityAssetSpec("city/props/prop_garden_lamp.glb", "PROP", 0.27f, 0.53f, 0.27f, 3f),
    CityAssetSpec("city/props/prop_stop_sign.glb", "PROP", 8.01f, 230.86f, 75.23f, 2.6f),
    CityAssetSpec("city/props/prop_hydrant.glb", "PROP", 107.06f, 232.62f, 108.58f, 0.75f),
    CityAssetSpec("city/props/prop_trash_can.glb", "PROP", 3.15f, 3.63f, 3.31f, 0.9f),
    CityAssetSpec("city/props/prop_mailbox.glb", "PROP", 0.22f, 0.46f, 0.23f, 1.1f),
    CityAssetSpec("city/props/prop_bus_stop.glb", "PROP", 38.31f, 27.20f, 24.76f, 2.6f),
    CityAssetSpec("city/props/prop_bus_stop_sign.glb", "PROP", 4.00f, 24.23f, 0.93f, 2.8f),
    CityAssetSpec("city/props/prop_flower_pot.glb", "PROP", 0.88f, 1.81f, 0.85f, 0.7f),
    CityAssetSpec("city/props/prop_planter.glb", "PROP", 2.37f, 1.12f, 0.77f, 0.9f),
    CityAssetSpec("city/props/prop_bench.glb", "PROP", 2.51f, 1.62f, 1.23f, 0.95f),
    CityAssetSpec("city/props/prop_cone.glb", "PROP", 0.60f, 0.90f, 0.60f, 0.7f),
    CityAssetSpec("city/props/prop_dumpster.glb", "PROP", 2.44f, 2.03f, 1.30f, 1.3f),
    CityAssetSpec("city/props/prop_box.glb", "PROP", 0.20f, 0.18f, 0.20f, 0.5f),
    CityAssetSpec("city/props/prop_gazebo.glb", "PROP", 5.81f, 6.65f, 5.81f, 3.2f),
    CityAssetSpec("city/props/prop_fountain.glb", "PROP", 1.82f, 2.43f, 1.82f, 2.2f),
    CityAssetSpec("city/props/prop_statue.glb", "PROP", 1.72f, 1.62f, 1.35f, 2.4f),
    CityAssetSpec("city/props/prop_vending.glb", "PROP", 5.04f, 9.71f, 5.26f, 1.9f),
  )

  private val byPath: Map<String, CityAssetSpec> = specs.associateBy { it.path }

  fun specFor(path: String): CityAssetSpec? = byPath[path]

  fun byCategory(category: String): List<CityAssetSpec> = specs.filter { it.category == category }

  /** Footprint (width=X size, depth=Z size) in metres for [spec] scaled to [targetHeight] and yawed by [yawDeg]. */
  fun footprint(spec: CityAssetSpec, targetHeight: Float, yawDeg: Float): Pair<Float, Float> {
    val s = targetHeight / spec.nativeH.coerceAtLeast(0.001f)
    var w = spec.nativeW * s
    var d = spec.nativeD * s
    val y = ((yawDeg % 360f) + 360f) % 360f
    if (y == 90f || y == 270f) {
      val t = w; w = d; d = t
    }
    return w to d
  }
}
