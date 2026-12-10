package com.example.game

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * On-demand asset packs for JO Land: download a zip of GLB assets from a
 * GitHub Release, unzip it safely under filesDir/assetpacks/<name>, and
 * resolve files for the GLB loaders (see GlbStaticModel.loadFromFile).
 * This is the foundation for shipping the large optional packs (nature
 * mega kits, forests, village sets) outside the base APK.
 */
class AssetPackDownloader(private val context: Context) {

  data class PackInfo(
    val name: String,
    val version: String,
    val dir: File,
    val fileCount: Int,
  )

  private val client =
    OkHttpClient.Builder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(120, TimeUnit.SECONDS)
      .followRedirects(true)
      .build()

  private fun safePackName(name: String): String =
    name.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "pack" }

  fun packDir(name: String): File = File(File(context.filesDir, "assetpacks"), safePackName(name))

  fun isInstalled(name: String, version: String): Boolean =
    runCatching { File(packDir(name), "version.txt").readText().trim() == version }
      .getOrDefault(false)

  fun listInstalled(): List<PackInfo> {
    val root = File(context.filesDir, "assetpacks")
    val dirs = root.listFiles()?.filter { it.isDirectory } ?: return emptyList()
    return dirs.mapNotNull { d ->
      val versionFile = File(d, "version.txt")
      if (!versionFile.isFile) return@mapNotNull null
      val version = runCatching { versionFile.readText().trim() }.getOrDefault("")
      val count = d.walkTopDown()
        .filter { it.isFile && it.name != "version.txt" && it.name != "download.tmp.zip" }
        .count()
      PackInfo(d.name, version, d, count)
    }
  }

  /** Resolves a file inside an installed pack, or null if missing/escaping. */
  fun resolveFile(packName: String, relativePath: String): File? {
    val base = packDir(packName)
    val f = File(base, relativePath)
    return if (f.canonicalPath.startsWith(base.canonicalPath) && f.isFile) f else null
  }

  suspend fun downloadPack(
    name: String,
    version: String,
    zipUrl: String,
    onProgress: ((downloadedBytes: Long, totalBytes: Long) -> Unit)? = null,
  ): Result<PackInfo> = withContext(Dispatchers.IO) {
    try {
      Result.success(downloadPackBlocking(name, version, zipUrl, onProgress))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Result.failure(e)
    }
  }

  private fun downloadPackBlocking(
    name: String,
    version: String,
    zipUrl: String,
    onProgress: ((downloadedBytes: Long, totalBytes: Long) -> Unit)?,
  ): PackInfo {
    val dir = packDir(name)
    dir.mkdirs()
    val tmpZip = File(dir, "download.tmp.zip")
    val request = Request.Builder()
      .url(zipUrl)
      .header("User-Agent", "JOLand-AssetPacks")
      .build()
    client.newCall(request).execute().use { res ->
      require(res.isSuccessful) { "HTTP ${res.code}" }
      val body = requireNotNull(res.body) { "Empty response body" }
      val total = body.contentLength().coerceAtLeast(1L)
      var downloaded = 0L
      tmpZip.outputStream().use { out ->
        body.byteStream().use { input ->
          val buf = ByteArray(64 * 1024)
          while (true) {
            val n = input.read(buf)
            if (n == -1) break
            out.write(buf, 0, n)
            downloaded += n
            onProgress?.invoke(downloaded, total)
          }
        }
      }
    }
    val count = unzipSafely(tmpZip, dir)
    tmpZip.delete()
    File(dir, "version.txt").writeText(version)
    return PackInfo(safePackName(name), version, dir, count)
  }

  /**
   * Unzips [zipFile] into [destDir], rejecting entries that would escape
   * the destination (zip-slip). Returns the number of files written.
   */
  internal fun unzipSafely(zipFile: File, destDir: File): Int {
    destDir.mkdirs()
    val destCanon = destDir.canonicalPath
    var count = 0
    ZipInputStream(FileInputStream(zipFile)).use { zis ->
      var entry = zis.nextEntry
      while (entry != null) {
        val outFile = File(destDir, entry.name)
        val outCanon = outFile.canonicalPath
        require(outCanon == destCanon || outCanon.startsWith(destCanon + File.separator)) {
          "Zip entry escapes pack dir: ${entry.name}"
        }
        if (entry.isDirectory) {
          outFile.mkdirs()
        } else {
          outFile.parentFile?.mkdirs()
          FileOutputStream(outFile).use { out -> zis.copyTo(out) }
          count++
        }
        zis.closeEntry()
        entry = zis.nextEntry
      }
    }
    return count
  }
}
