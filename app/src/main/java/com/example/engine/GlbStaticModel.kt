package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Generic static (non-skinned) GLB model loader for vehicles/buildings/props.
 *
 * Unlike [GlbCharacterModel] this does NOT require a skin and does not look for
 * humanoid bones. It walks the glTF scene graph, bakes each node's global
 * transform (translation/rotation/scale or matrix) into the vertex positions,
 * then normalizes the whole model so that:
 *  - the Z size (forward length) equals [targetLength],
 *  - X/Z are centered on 0,
 *  - the lowest point sits on Y = 0 (ground).
 *
 * Model conventions expected by the game: forward = +Z, up = +Y (glTF default).
 * Use [yawCorrectionDeg] when a source model faces a different direction
 * (e.g. +X or -Z) to rotate it onto +Z.
 *
 * Supported: binary GLB v2, embedded (bufferView) PNG/JPEG textures,
 * baseColorFactor materials, missing NORMAL (flat face normals computed),
 * missing TEXCOORD_0 (zeros). Not supported: external textures, animations,
 * skinning, vertex COLOR_0. Primitives with > 65535 vertices fall back to
 * GL_UNSIGNED_INT indices which need the OES_element_index_uint extension.
 */
class GlbStaticModel private constructor(
  private val gpuPrimitives: List<GlbGpuStaticPrimitive>,
  private val glTextureIds: IntArray,
  /** Normalized size in metres (after target length/height scaling). */
  val sizeX: Float,
  val sizeY: Float,
  val sizeZ: Float,
) {
  val hasWheels: Boolean = gpuPrimitives.any { it.prep.isWheel }

  /**
   * Rotates wheel primitives (source nodes named *Wheel*) around their axle
   * (local X axis through each wheel's centre). Call on the GL thread right
   * before [draw] for the vehicle instance using this shared model.
   */
  fun updateWheelSpin(angleRad: Float) {
    if (!hasWheels) return
    val c = cos(angleRad)
    val s = sin(angleRad)
    for (prim in gpuPrimitives) {
      if (!prim.prep.isWheel) continue
      val base = prim.wheelBasePos ?: continue
      val bn = prim.wheelBaseNorm ?: continue
      val out = prim.wheelFloats ?: continue
      val buf = prim.wheelBuffer ?: continue
      val center = prim.prep.wheelCenter
      for (v in 0 until prim.prep.positions.size / 3) {
        val v3 = v * 3
        val ry = base[v3 + 1] - center[1]
        val rz = base[v3 + 2] - center[2]
        val o6 = v * 6
        out[o6] = base[v3]
        out[o6 + 1] = center[1] + c * ry - s * rz
        out[o6 + 2] = center[2] + s * ry + c * rz
        val ny = bn[v3 + 1]
        val nz = bn[v3 + 2]
        out[o6 + 3] = bn[v3]
        out[o6 + 4] = c * ny - s * nz
        out[o6 + 5] = s * ny + c * nz
      }
      buf.clear()
      buf.put(out)
      buf.position(0)
      GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, prim.posNormVbo)
      GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, out.size * 4, buf)
    }
    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
  }

  fun draw(shader: TexturedShaderProgram) {
    if (glTextureIds.isEmpty()) return
    for (prim in gpuPrimitives) {
      val texId = glTextureIds.getOrElse(prim.textureIdx) { glTextureIds[0] }
      GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)

      GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, prim.posNormVbo)
      if (shader.aPosLoc >= 0) {
        GLES20.glEnableVertexAttribArray(shader.aPosLoc)
        GLES20.glVertexAttribPointer(shader.aPosLoc, 3, GLES20.GL_FLOAT, false, 6 * 4, 0)
      }
      if (shader.aNormalLoc >= 0) {
        GLES20.glEnableVertexAttribArray(shader.aNormalLoc)
        GLES20.glVertexAttribPointer(shader.aNormalLoc, 3, GLES20.GL_FLOAT, false, 6 * 4, 3 * 4)
      }

      GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, prim.uvVbo)
      if (shader.aUvLoc >= 0) {
        GLES20.glEnableVertexAttribArray(shader.aUvLoc)
        GLES20.glVertexAttribPointer(shader.aUvLoc, 2, GLES20.GL_FLOAT, false, 2 * 4, 0)
      }

      GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, prim.indexVbo)
      GLES20.glDrawElements(GLES20.GL_TRIANGLES, prim.indexCount, prim.indexType, 0)
    }
    GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
  }

  fun dispose() {
    for (p in gpuPrimitives) p.dispose()
    if (glTextureIds.isNotEmpty()) {
      GLES20.glDeleteTextures(glTextureIds.size, glTextureIds, 0)
    }
  }

  private class GlbGpuStaticPrimitive(
    val posNormVbo: Int,
    val uvVbo: Int,
    val indexVbo: Int,
    val indexCount: Int,
    val indexType: Int,
    val textureIdx: Int,
    val prep: PreparedStaticPrimitive,
    val wheelBasePos: FloatArray? = null,
    val wheelBaseNorm: FloatArray? = null,
    val wheelFloats: FloatArray? = null,
    val wheelBuffer: java.nio.FloatBuffer? = null,
  ) {
    fun dispose() {
      GLES20.glDeleteBuffers(3, intArrayOf(posNormVbo, uvVbo, indexVbo), 0)
    }
  }

  private class PreparedStaticPrimitive(
    var positions: FloatArray, // vertexCount * 3, baked + normalized
    var normals: FloatArray,   // vertexCount * 3
    val uvs: FloatArray,       // vertexCount * 2
    val indices: IntArray,
    val textureIdx: Int,
    val nodeName: String = "",
    val isWheel: Boolean = false,
    var wheelCenter: FloatArray = FloatArray(3),
  )

  private class PreparedStaticModel(
    val primitives: List<PreparedStaticPrimitive>,
    val textures: List<GlbCpuTexture>,
    val sizeX: Float,
    val sizeY: Float,
    val sizeZ: Float,
  )

  companion object {
    private const val GLB_MAGIC = 0x46546C67
    private const val CHUNK_JSON = 0x4E4F534A
    private const val CHUNK_BIN = 0x004E4942
    private const val TAG = "BanglaWorldGLB"

    /**
     * Parses [assetPath] from assets and uploads it to the GPU.
     * MUST be called on the GL thread (it creates GL textures/buffers).
     * Returns null on any failure; callers should fall back to procedural meshes.
     */
    fun loadFromAsset(
      context: Context,
      assetPath: String,
      targetLength: Float = 4f,
      yawCorrectionDeg: Float = 0f,
      targetHeight: Float? = null,
      onlyMeshIndex: Int? = null,
    ): GlbStaticModel? {
      val bytes = runCatching {
        context.assets.open(assetPath).use { it.readBytes() }
      }.onFailure {
        Log.e(TAG, "Failed to open GLB asset $assetPath", it)
      }.getOrNull() ?: return null
      return loadFromBytes(bytes, targetLength, yawCorrectionDeg, targetHeight, onlyMeshIndex)
    }

    /** Loads a GLB from a downloaded asset-pack file (on-demand packs). */
    fun loadFromFile(
      file: java.io.File,
      targetLength: Float = 4f,
      yawCorrectionDeg: Float = 0f,
      targetHeight: Float? = null,
      onlyMeshIndex: Int? = null,
    ): GlbStaticModel? {
      val bytes = runCatching { file.readBytes() }.onFailure {
        Log.e(TAG, "Failed to read GLB file ${file.path}", it)
      }.getOrNull() ?: return null
      return loadFromBytes(bytes, targetLength, yawCorrectionDeg, targetHeight, onlyMeshIndex)
    }

    private fun loadFromBytes(
      bytes: ByteArray,
      targetLength: Float,
      yawCorrectionDeg: Float,
      targetHeight: Float?,
      onlyMeshIndex: Int?,
    ): GlbStaticModel? {
      return runCatching {
        val prepared = parseGlbBytes(bytes, targetLength, targetHeight, yawCorrectionDeg, onlyMeshIndex)
        uploadToGpu(prepared)
      }.onFailure {
        Log.e(TAG, "Failed to load static GLB bytes", it)
      }.getOrNull()
    }

    private fun uploadToGpu(prepared: PreparedStaticModel): GlbStaticModel {
      val texIds = IntArray(prepared.textures.size)
      GLES20.glGenTextures(texIds.size, texIds, 0)
      for (i in prepared.textures.indices) {
        val tex = prepared.textures[i]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texIds[i])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_REPEAT)
        val bmp = tex.bitmap
        if (bmp != null) {
          GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
          GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
          bmp.recycle()
          tex.bitmap = null
        } else {
          val fallback = Bitmap.createBitmap(intArrayOf(tex.fallbackColorRgb), 1, 1, Bitmap.Config.ARGB_8888)
          GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, fallback, 0)
          GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
          fallback.recycle()
        }
      }
      GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)

      val gpuPrims = prepared.primitives.map { p ->
        val closedVbos = IntArray(3)
        GLES20.glGenBuffers(3, closedVbos, 0)

        val vertexCount = p.positions.size / 3
        val posNorm = FloatArray(vertexCount * 6)
        for (v in 0 until vertexCount) {
          val v3 = v * 3
          val o6 = v * 6
          posNorm[o6] = p.positions[v3]
          posNorm[o6 + 1] = p.positions[v3 + 1]
          posNorm[o6 + 2] = p.positions[v3 + 2]
          posNorm[o6 + 3] = p.normals[v3]
          posNorm[o6 + 4] = p.normals[v3 + 1]
          posNorm[o6 + 5] = p.normals[v3 + 2]
        }
        val posNormBuf = ByteBuffer.allocateDirect(posNorm.size * 4)
          .order(ByteOrder.nativeOrder())
          .asFloatBuffer()
          .apply { put(posNorm); position(0) }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, closedVbos[0])
        GLES20.glBufferData(
          GLES20.GL_ARRAY_BUFFER, posNorm.size * 4, posNormBuf,
          if (p.isWheel) GLES20.GL_DYNAMIC_DRAW else GLES20.GL_STATIC_DRAW,
        )
        val wheelFloats = if (p.isWheel) posNorm.copyOf() else null
        val wheelBuffer = if (p.isWheel) {
          ByteBuffer.allocateDirect(posNorm.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
            .apply { put(posNorm); position(0) }
        } else {
          null
        }

        val uvBuf = ByteBuffer.allocateDirect(p.uvs.size * 4)
          .order(ByteOrder.nativeOrder())
          .asFloatBuffer()
          .apply { put(p.uvs); position(0) }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, closedVbos[1])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, p.uvs.size * 4, uvBuf, GLES20.GL_STATIC_DRAW)

        val maxIndex = p.indices.maxOrNull() ?: 0
        val indexType: Int
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, closedVbos[2])
        if (maxIndex <= 0xFFFF) {
          indexType = GLES20.GL_UNSIGNED_SHORT
          val shortIndices = ShortArray(p.indices.size) { p.indices[it].toShort() }
          val idxBuf = ByteBuffer.allocateDirect(shortIndices.size * 2)
            .order(ByteOrder.nativeOrder())
            .asShortBuffer()
            .apply { put(shortIndices); position(0) }
          GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, shortIndices.size * 2, idxBuf, GLES20.GL_STATIC_DRAW)
        } else {
          indexType = GLES20.GL_UNSIGNED_INT
          val idxBuf = ByteBuffer.allocateDirect(p.indices.size * 4)
            .order(ByteOrder.nativeOrder())
            .asIntBuffer()
            .apply { put(p.indices); position(0) }
          GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, p.indices.size * 4, idxBuf, GLES20.GL_STATIC_DRAW)
        }

        GlbGpuStaticPrimitive(
          posNormVbo = closedVbos[0],
          uvVbo = closedVbos[1],
          indexVbo = closedVbos[2],
          indexCount = p.indices.size,
          indexType = indexType,
          textureIdx = p.textureIdx,
          prep = p,
          wheelBasePos = if (p.isWheel) p.positions.copyOf() else null,
          wheelBaseNorm = if (p.isWheel) p.normals.copyOf() else null,
          wheelFloats = wheelFloats,
          wheelBuffer = wheelBuffer,
        )
      }
      GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
      GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
      return GlbStaticModel(gpuPrims, texIds, prepared.sizeX, prepared.sizeY, prepared.sizeZ)
    }

    private fun parseGlbBytes(
      bytes: ByteArray,
      targetLength: Float,
      targetHeight: Float?,
      yawCorrectionDeg: Float,
      onlyMeshIndex: Int?,
    ): PreparedStaticModel {
      val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
      val magic = header.getInt()
      val version = header.getInt()
      val totalLength = header.getInt()
      require(magic == GLB_MAGIC && version == 2) { "Unsupported GLB header" }

      var jsonString: String? = null
      var binBytes: ByteArray? = null
      var offset = 12
      while (offset + 8 <= minOf(totalLength, bytes.size)) {
        header.position(offset)
        val chunkLen = header.getInt()
        val chunkType = header.getInt()
        val dataStart = offset + 8
        if (chunkType == CHUNK_JSON) {
          jsonString = String(bytes, dataStart, chunkLen, Charsets.UTF_8)
        } else if (chunkType == CHUNK_BIN) {
          binBytes = bytes.copyOfRange(dataStart, dataStart + chunkLen)
        }
        offset = dataStart + chunkLen
      }
      val root = JSONObject(requireNotNull(jsonString) { "Missing JSON chunk" })
      val bin = requireNotNull(binBytes) { "Missing BIN chunk" }
      val binBuf = ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN)

      val bufferViews = root.getJSONArray("bufferViews")
      val accessors = root.getJSONArray("accessors")
      val nodesArr = root.getJSONArray("nodes")
      val nodeCount = nodesArr.length()
      val meshesArr = root.optJSONArray("meshes") ?: JSONArray()

      // ---- Nodes: parents + global matrices ----
      val nodeParent = IntArray(nodeCount) { -1 }
      for (i in 0 until nodeCount) {
        val nd = nodesArr.getJSONObject(i)
        nd.optJSONArray("children")?.let { ch ->
          for (c in 0 until ch.length()) nodeParent[ch.getInt(c)] = i
        }
      }
      val globalMats = Array(nodeCount) { FloatArray(16) }
      val globalDone = BooleanArray(nodeCount)
      fun localMatrix(node: JSONObject): FloatArray {
        val mat = FloatArray(16)
        if (node.has("matrix")) {
          val mArr = node.getJSONArray("matrix")
          for (k in 0 until 16) mat[k] = mArr.getDouble(k).toFloat()
          return mat
        }
        Matrix.setIdentityM(mat, 0)
        node.optJSONArray("translation")?.let { t ->
          Matrix.translateM(mat, 0, t.getDouble(0).toFloat(), t.getDouble(1).toFloat(), t.getDouble(2).toFloat())
        }
        node.optJSONArray("rotation")?.let { r ->
          val rotMat = quatToMat4(
            r.getDouble(0).toFloat(), r.getDouble(1).toFloat(),
            r.getDouble(2).toFloat(), r.getDouble(3).toFloat(),
          )
          val tmp = FloatArray(16)
          Matrix.multiplyMM(tmp, 0, mat, 0, rotMat, 0)
          System.arraycopy(tmp, 0, mat, 0, 16)
        }
        node.optJSONArray("scale")?.let { s ->
          Matrix.scaleM(mat, 0, s.getDouble(0).toFloat(), s.getDouble(1).toFloat(), s.getDouble(2).toFloat())
        }
        return mat
      }
      fun computeGlobal(idx: Int, depth: Int) {
        if (globalDone[idx] || depth > 64) return
        val local = localMatrix(nodesArr.getJSONObject(idx))
        val p = nodeParent[idx]
        if (p >= 0) {
          computeGlobal(p, depth + 1)
          Matrix.multiplyMM(globalMats[idx], 0, globalMats[p], 0, local, 0)
        } else {
          System.arraycopy(local, 0, globalMats[idx], 0, 16)
        }
        globalDone[idx] = true
      }
      for (i in 0 until nodeCount) computeGlobal(i, 0)

      // ---- Materials & textures ----
      val materialsArr = root.optJSONArray("materials") ?: JSONArray()
      val texturesArr = root.optJSONArray("textures") ?: JSONArray()
      val imagesArr = root.optJSONArray("images") ?: JSONArray()

      val cpuTextures = mutableListOf(GlbCpuTexture(1, 1, null, 0xFFFFFFFF.toInt()))
      val imgIdxToTexIdx = HashMap<Int, Int>()
      val colorToTexIdx = HashMap<Int, Int>()
      fun colorTexture(argb: Int): Int {
        colorToTexIdx[argb]?.let { return it }
        val idx = cpuTextures.size
        cpuTextures.add(GlbCpuTexture(1, 1, null, argb))
        colorToTexIdx[argb] = idx
        return idx
      }
      val matToTexIdx = IntArray(materialsArr.length()) { 0 }
      val matSkip = BooleanArray(materialsArr.length())
      for (mi in 0 until materialsArr.length()) {
        val mat = materialsArr.getJSONObject(mi)
        val pbr = mat.optJSONObject("pbrMetallicRoughness")
        val factor = pbr?.optJSONArray("baseColorFactor")
        val alphaFactor = if (factor != null && factor.length() >= 4) factor.getDouble(3).toFloat() else 1f
        if (alphaFactor < 0.05f) {
          matSkip[mi] = true
          continue
        }
        val bct = pbr?.optJSONObject("baseColorTexture")
        if (bct != null && texturesArr.length() > 0) {
          val texIdx = bct.getInt("index")
          val imgIdx = texturesArr.getJSONObject(texIdx).optInt("source", -1)
          val existing = imgIdxToTexIdx[imgIdx]
          if (existing != null) {
            matToTexIdx[mi] = existing
          } else {
            val imgObj = if (imgIdx in 0 until imagesArr.length()) imagesArr.getJSONObject(imgIdx) else null
            val uri = imgObj?.optString("uri", "") ?: ""
            val bmp = if (imgObj != null && uri.isEmpty() && imgObj.has("bufferView")) {
              val bv = bufferViews.getJSONObject(imgObj.getInt("bufferView"))
              val bvOff = bv.optInt("byteOffset", 0)
              val bvLen = bv.getInt("byteLength")
              decodeScaledBitmap(bin, bvOff, bvLen, maxDim = 1024)
            } else null
            if (bmp != null) {
              val newIdx = cpuTextures.size
              cpuTextures.add(GlbCpuTexture(bmp.width, bmp.height, bmp, 0xFFFFFFFF.toInt()))
              imgIdxToTexIdx[imgIdx] = newIdx
              matToTexIdx[mi] = newIdx
            } else {
              if (uri.isNotEmpty()) Log.w(TAG, "External GLB texture '$uri' not supported, using white")
              matToTexIdx[mi] = 0
            }
          }
        } else if (factor != null && factor.length() >= 3) {
          val r = (factor.getDouble(0).coerceIn(0.0, 1.0) * 255.0).toInt()
          val g = (factor.getDouble(1).coerceIn(0.0, 1.0) * 255.0).toInt()
          val b = (factor.getDouble(2).coerceIn(0.0, 1.0) * 255.0).toInt()
          val a = (alphaFactor.coerceIn(0f, 1f) * 255f).toInt()
          matToTexIdx[mi] = colorTexture((a shl 24) or (r shl 16) or (g shl 8) or b)
        }
      }

      // ---- Scene traversal: bake every mesh primitive into model space ----
      val preparedPrims = mutableListOf<PreparedStaticPrimitive>()
      var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
      var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE

      val tmpVec = FloatArray(4)
      val tmpOut = FloatArray(4)

      fun processMesh(meshIdx: Int, globalMat: FloatArray, nodeName: String) {
        if (onlyMeshIndex != null && meshIdx != onlyMeshIndex) return
        if (meshIdx !in 0 until meshesArr.length()) return
        val mesh = meshesArr.getJSONObject(meshIdx)
        val primsArr = mesh.getJSONArray("primitives")
        for (pi in 0 until primsArr.length()) {
          val prim = primsArr.getJSONObject(pi)
          if (prim.optInt("mode", 4) != 4) continue // triangles only
          val matIdx = prim.optInt("material", -1)
          if (matIdx in matSkip.indices && matSkip[matIdx]) continue
          val attrs = prim.getJSONObject("attributes")
          val posAcc = accessors.getJSONObject(attrs.getInt("POSITION"))
          val vertCount = posAcc.getInt("count")
          if (vertCount <= 0 || !prim.has("indices")) continue

          val rawPos = readFloatAccessor(posAcc, bufferViews, binBuf, 3)
          var positions = FloatArray(vertCount * 3)
          for (v in 0 until vertCount) {
            val v3 = v * 3
            tmpVec[0] = rawPos[v3]; tmpVec[1] = rawPos[v3 + 1]; tmpVec[2] = rawPos[v3 + 2]; tmpVec[3] = 1f
            Matrix.multiplyMV(tmpOut, 0, globalMat, 0, tmpVec, 0)
            positions[v3] = tmpOut[0]; positions[v3 + 1] = tmpOut[1]; positions[v3 + 2] = tmpOut[2]
            if (tmpOut[0] < minX) minX = tmpOut[0]
            if (tmpOut[0] > maxX) maxX = tmpOut[0]
            if (tmpOut[1] < minY) minY = tmpOut[1]
            if (tmpOut[1] > maxY) maxY = tmpOut[1]
            if (tmpOut[2] < minZ) minZ = tmpOut[2]
            if (tmpOut[2] > maxZ) maxZ = tmpOut[2]
          }

          val uvs = if (attrs.has("TEXCOORD_0")) {
            readFloatAccessor(accessors.getJSONObject(attrs.getInt("TEXCOORD_0")), bufferViews, binBuf, 2)
          } else {
            FloatArray(vertCount * 2)
          }

          var indices = readIndicesAsInt(accessors.getJSONObject(prim.getInt("indices")), bufferViews, binBuf)
          val normals: FloatArray
          if (attrs.has("NORMAL")) {
            val rawNorm = readFloatAccessor(accessors.getJSONObject(attrs.getInt("NORMAL")), bufferViews, binBuf, 3)
            normals = FloatArray(vertCount * 3)
            for (v in 0 until vertCount) {
              val v3 = v * 3
              tmpVec[0] = rawNorm[v3]; tmpVec[1] = rawNorm[v3 + 1]; tmpVec[2] = rawNorm[v3 + 2]; tmpVec[3] = 0f
              Matrix.multiplyMV(tmpOut, 0, globalMat, 0, tmpVec, 0)
              var nx = tmpOut[0]; var ny = tmpOut[1]; var nz = tmpOut[2]
              val len = sqrt(nx * nx + ny * ny + nz * nz)
              if (len > 1e-6f) { nx /= len; ny /= len; nz /= len } else { nx = 0f; ny = 1f; nz = 0f }
              normals[v3] = nx; normals[v3 + 1] = ny; normals[v3 + 2] = nz
            }
          } else {
            // No normals in file (common for simple Poly/Google models):
            // expand to flat-shaded triangles with computed face normals.
            val triCount = indices.size / 3
            val expPos = FloatArray(triCount * 9)
            val expNorm = FloatArray(triCount * 9)
            val expUv = FloatArray(triCount * 6)
            for (t in 0 until triCount) {
              val i0 = indices[t * 3]; val i1 = indices[t * 3 + 1]; val i2 = indices[t * 3 + 2]
              if (i0 !in 0 until vertCount || i1 !in 0 until vertCount || i2 !in 0 until vertCount) continue
              val a3 = i0 * 3; val b3 = i1 * 3; val c3 = i2 * 3
              val ux = positions[b3] - positions[a3]; val uy = positions[b3 + 1] - positions[a3 + 1]; val uz = positions[b3 + 2] - positions[a3 + 2]
              val vx = positions[c3] - positions[a3]; val vy = positions[c3 + 1] - positions[a3 + 1]; val vz = positions[c3 + 2] - positions[a3 + 2]
              var nx = uy * vz - uz * vy; var ny = uz * vx - ux * vz; var nz = ux * vy - uy * vx
              val len = sqrt(nx * nx + ny * ny + nz * nz)
              if (len > 1e-9f) { nx /= len; ny /= len; nz /= len } else { nx = 0f; ny = 1f; nz = 0f }
              val corners = intArrayOf(i0, i1, i2)
              for (k in 0..2) {
                val src3 = corners[k] * 3
                val src2 = corners[k] * 2
                val dst9 = (t * 3 + k) * 3
                val dst6 = (t * 3 + k) * 2
                expPos[dst9] = positions[src3]; expPos[dst9 + 1] = positions[src3 + 1]; expPos[dst9 + 2] = positions[src3 + 2]
                expNorm[dst9] = nx; expNorm[dst9 + 1] = ny; expNorm[dst9 + 2] = nz
                expUv[dst6] = uvs[src2]; expUv[dst6 + 1] = uvs[src2 + 1]
              }
            }
            positions = expPos
            indices = IntArray(triCount * 3) { it }
            preparedPrims.add(
              PreparedStaticPrimitive(
                positions = positions,
                normals = expNorm,
                uvs = expUv,
                indices = indices,
                textureIdx = if (matIdx in matToTexIdx.indices) matToTexIdx[matIdx] else 0,
                nodeName = nodeName,
                isWheel = nodeName.contains("wheel", ignoreCase = true),
              )
            )
            continue
          }

          preparedPrims.add(
            PreparedStaticPrimitive(
              positions = positions,
              normals = normals,
              uvs = uvs,
              indices = indices,
              textureIdx = if (matIdx in matToTexIdx.indices) matToTexIdx[matIdx] else 0,
              nodeName = nodeName,
              isWheel = nodeName.contains("wheel", ignoreCase = true),
            )
          )
        }
      }

      val roots = mutableListOf<Int>()
      val scenesArr = root.optJSONArray("scenes")
      if (scenesArr != null && scenesArr.length() > 0) {
        val sceneIdx = root.optInt("scene", 0).coerceIn(0, scenesArr.length() - 1)
        val sceneNodes = scenesArr.getJSONObject(sceneIdx).optJSONArray("nodes")
        if (sceneNodes != null) {
          for (i in 0 until sceneNodes.length()) roots.add(sceneNodes.getInt(i))
        }
      }
      if (roots.isEmpty()) {
        for (i in 0 until nodeCount) if (nodeParent[i] < 0) roots.add(i)
      }
      val visited = BooleanArray(nodeCount)
      fun visit(idx: Int) {
        if (idx !in 0 until nodeCount || visited[idx]) return
        visited[idx] = true
        val node = nodesArr.getJSONObject(idx)
        if (node.has("mesh")) processMesh(node.getInt("mesh"), globalMats[idx], node.optString("name", ""))
        node.optJSONArray("children")?.let { ch ->
          for (c in 0 until ch.length()) visit(ch.getInt(c))
        }
      }
      for (r in roots) visit(r)

      require(preparedPrims.isNotEmpty()) { "No drawable primitives in GLB" }

      // ---- Optional yaw correction (rotate model onto +Z forward) ----
      if (abs(yawCorrectionDeg) > 0.001f) {
        val rad = Math.toRadians(yawCorrectionDeg.toDouble()).toFloat()
        val c = cos(rad); val s = sin(rad)
        fun rotY(arr: FloatArray) {
          var i = 0
          while (i + 2 < arr.size) {
            val x = arr[i]; val z = arr[i + 2]
            arr[i] = c * x + s * z
            arr[i + 2] = -s * x + c * z
            i += 3
          }
        }
        // Recompute bounds after rotation.
        minX = Float.MAX_VALUE; minY = Float.MAX_VALUE; minZ = Float.MAX_VALUE
        maxX = -Float.MAX_VALUE; maxY = -Float.MAX_VALUE; maxZ = -Float.MAX_VALUE
        for (p in preparedPrims) {
          rotY(p.positions)
          rotY(p.normals)
          var i = 0
          while (i + 2 < p.positions.size) {
            val x = p.positions[i]; val y = p.positions[i + 1]; val z = p.positions[i + 2]
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            if (z < minZ) minZ = z
            if (z > maxZ) maxZ = z
            i += 3
          }
        }
      }

      // ---- Normalize: center XZ, ground at Y=0, Z length = targetLength ----
      val sizeZ = maxZ - minZ
      val sizeX = maxX - minX
      val sizeY = maxY - minY
      val lengthAxis = if (sizeZ > 0.001f) sizeZ else maxOf(sizeX, sizeY, 0.001f)
      val scale = if (targetHeight != null) targetHeight / sizeY.coerceAtLeast(0.001f) else targetLength / lengthAxis
      val centerX = (minX + maxX) * 0.5f
      val centerZ = (minZ + maxZ) * 0.5f
      for (p in preparedPrims) {
        var i = 0
        while (i + 2 < p.positions.size) {
          p.positions[i] = (p.positions[i] - centerX) * scale
          p.positions[i + 1] = (p.positions[i + 1] - minY) * scale
          p.positions[i + 2] = (p.positions[i + 2] - centerZ) * scale
          i += 3
        }
      }
      // Wheel spin centres (normalized space) for axle rotation.
      for (p in preparedPrims) {
        if (!p.isWheel || p.positions.isEmpty()) continue
        var mnX = Float.MAX_VALUE; var mnY = Float.MAX_VALUE; var mnZ = Float.MAX_VALUE
        var mxX = -Float.MAX_VALUE; var mxY = -Float.MAX_VALUE; var mxZ = -Float.MAX_VALUE
        var i = 0
        while (i + 2 < p.positions.size) {
          if (p.positions[i] < mnX) mnX = p.positions[i]
          if (p.positions[i] > mxX) mxX = p.positions[i]
          if (p.positions[i + 1] < mnY) mnY = p.positions[i + 1]
          if (p.positions[i + 1] > mxY) mxY = p.positions[i + 1]
          if (p.positions[i + 2] < mnZ) mnZ = p.positions[i + 2]
          if (p.positions[i + 2] > mxZ) mxZ = p.positions[i + 2]
          i += 3
        }
        p.wheelCenter = floatArrayOf((mnX + mxX) * 0.5f, (mnY + mxY) * 0.5f, (mnZ + mxZ) * 0.5f)
      }

      return PreparedStaticModel(
        preparedPrims,
        cpuTextures,
        sizeX = sizeX * scale,
        sizeY = sizeY * scale,
        sizeZ = sizeZ * scale,
      )
    }

    private fun decodeScaledBitmap(bytes: ByteArray, offset: Int, length: Int, maxDim: Int): Bitmap? {
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeByteArray(bytes, offset, length, bounds)
      if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
      var sample = 1
      while ((bounds.outWidth / sample) > maxDim || (bounds.outHeight / sample) > maxDim) {
        sample *= 2
      }
      val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
      }
      return BitmapFactory.decodeByteArray(bytes, offset, length, opts)
    }

    private fun accessorOffsetAndStride(acc: JSONObject, bufferViews: JSONArray, defaultElemBytes: Int): Pair<Int, Int> {
      val bv = bufferViews.getJSONObject(acc.getInt("bufferView"))
      val base = bv.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0)
      val stride = bv.optInt("byteStride", 0).let { if (it > 0) it else defaultElemBytes }
      return base to stride
    }

    private fun readFloatAccessor(acc: JSONObject, bufferViews: JSONArray, buf: ByteBuffer, comps: Int): FloatArray {
      val count = acc.getInt("count")
      val compType = acc.getInt("componentType")
      val normalized = acc.optBoolean("normalized", false)
      val elemBytes = when (compType) {
        5126 -> 4 * comps
        5125 -> 4 * comps
        5123, 5122 -> 2 * comps
        else -> comps // 5121 / 5120 : 1 byte per component
      }
      val (base, stride) = accessorOffsetAndStride(acc, bufferViews, elemBytes)
      val out = FloatArray(count * comps)
      for (i in 0 until count) {
        buf.position(base + i * stride)
        for (c in 0 until comps) {
          out[i * comps + c] = when (compType) {
            5126 -> buf.getFloat()
            5125 -> {
              val v = buf.getInt().toLong() and 0xFFFFFFFFL
              if (normalized) v.toFloat() / 4294967295f else v.toFloat()
            }
            5123 -> {
              val v = buf.getShort().toInt() and 0xFFFF
              if (normalized) v / 65535f else v.toFloat()
            }
            5122 -> {
              val v = buf.getShort().toInt()
              if (normalized) max(v / 32767f, -1f) else v.toFloat()
            }
            5121 -> {
              val v = buf.get().toInt() and 0xFF
              if (normalized) v / 255f else v.toFloat()
            }
            5120 -> {
              val v = buf.get().toInt()
              if (normalized) (v / 127f).coerceIn(-1f, 1f) else v.toFloat()
            }
            else -> 0f
          }
        }
      }
      return out
    }

    private fun readIndicesAsInt(acc: JSONObject, bufferViews: JSONArray, buf: ByteBuffer): IntArray {
      val count = acc.getInt("count")
      val compType = acc.getInt("componentType")
      val elemBytes = when (compType) {
        5125 -> 4
        5123 -> 2
        else -> 1
      }
      val (base, stride) = accessorOffsetAndStride(acc, bufferViews, elemBytes)
      val out = IntArray(count)
      for (i in 0 until count) {
        buf.position(base + i * stride)
        out[i] = when (compType) {
          5125 -> buf.getInt()
          5123 -> buf.getShort().toInt() and 0xFFFF
          else -> buf.get().toInt() and 0xFF
        }
      }
      return out
    }

    private fun quatToMat4(x: Float, y: Float, z: Float, w: Float): FloatArray {
      val xx = x * x; val yy = y * y; val zz = z * z
      val xy = x * y; val xz = x * z; val yz = y * z
      val wx = w * x; val wy = w * y; val wz = w * z
      return floatArrayOf(
        1f - 2f * (yy + zz), 2f * (xy + wz), 2f * (xz - wy), 0f,
        2f * (xy - wz), 1f - 2f * (xx + zz), 2f * (yz + wx), 0f,
        2f * (xz + wy), 2f * (yz - wx), 1f - 2f * (xx + yy), 0f,
        0f, 0f, 0f, 1f,
      )
    }
  }
}
