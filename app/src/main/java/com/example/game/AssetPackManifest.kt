package com.example.game

/**
 * Mandatory first-launch asset packs. The game cannot start until every
 * pack here is downloaded and installed (see AssetPackDownloader and the
 * download gate in MainActivity). Packs are hosted as assets on a
 * dedicated `assetpacks-v1` GitHub Release of this repository.
 */
object AssetPackManifest {

  const val NATURE_PACK_NAME = "nature-v1"

  data class RequiredPack(
    val name: String,
    val titleBn: String,
    val descBn: String,
    val version: String,
    val url: String,
    val sizeBytes: Long,
  )

  val requiredPacks: List<RequiredPack> = listOf(
    RequiredPack(
      name = NATURE_PACK_NAME,
      titleBn = "প্রকৃতি প্যাক",
      descBn = "সিলেট, বান্দরবান ও গ্রামের নতুন গাছপালা, ঝোপ ও পাথরের পথ",
      version = "1",
      url = "https://github.com/jhsoft-anik/Bangla-World/releases/download/assetpacks-v1/jo-land-nature-v1.zip",
      sizeBytes = 12_013_354L,
    ),
    RequiredPack(
      name = "nature-v2",
      titleBn = "প্রকৃতি প্যাক ২",
      descBn = "আল্টিমেট নেচারের বাড়তি গাছ, পাম, বার্চ, ম্যাপল ও পাথর",
      version = "1",
      url = "https://github.com/jhsoft-anik/Bangla-World/releases/download/assetpacks-v1/jo-land-nature-v2.zip",
      sizeBytes = 19_417_355L,
    ),
  )

  val totalSizeBytes: Long get() = requiredPacks.sumOf { it.sizeBytes }
}
