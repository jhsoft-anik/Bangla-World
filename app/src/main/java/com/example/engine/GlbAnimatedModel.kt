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
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Generic skinned GLB model with glTF animation clip playback.
 *
 * Parses the skin (joints + inverse bind matrices), JOINTS_0/WEIGHTS_0 and
 * animation clips (translation/rotation/scale channels, LINEAR/STEP and
 * CUBICSPLINE-approximated-as-linear), CPU-skinned exactly like
 * [GlbCharacterModel] but posed from sampled clip data instead of procedural
 * bone rotations. The model is normalized to a target height or length,
 * centred on XZ and grounded at Y=0 (front = +Z unless yaw correction given).
 * MUST be loaded/updated on the GL thread.
 */
class GlbAnimatedModel private constructor(
  private val asset: PreparedAnimatedAsset,
  private val gpuPrimitives: List<GlbGpuAnimatedPrimitive>,
  private val glTextureIds: IntArray,
  private val normMat: FloatArray,
) {
  private val poseTrans = FloatArray(asset.nodeCount * 3)
  private val poseRot = FloatArray(asset.nodeCount * 4)
  private val poseScale = FloatArray(asset.nodeCount * 3)
  private val poseLocalMats = FloatArray(asset.nodeCount * 16)
  private val poseGlobalMats = FloatArray(asset.nodeCount * 16)
  private val skinMats3x4 = FloatArray(asset.skinJointNodes.size * 12)
  private val tmpVec = FloatArray(4)
  private val tmpOut = FloatArray(4)
  private val tmpMat = FloatArray(16)
  private val tmpMat2 = FloatArray(16)
  private val sampleValue = FloatArray(4)

  fun clipNames(): List<String> = asset.clips.map { it.name }

  /** First exact clip match for the preferences, else first substring match, else null. */
  fun findClip(preferences: List<String>): String? {
    for (pref in preferences) {
      asset.clips.firstOrNull { it.name == pref }?.let { return it.name }
    }
    for (pref in preferences) {
      asset.clips.firstOrNull { it.name.contains(pref, ignoreCase = true) }?.let { return it.name }
    }
    return asset.clips.firstOrNull()?.name
  }

  fun updatePoseAndSkin(clipName: String?, timeSec: Float) {
    System.arraycopy(asset.bindTrans, 0, poseTrans, 0, poseTrans.size)
    System.arraycopy(asset.bindRot, 0, poseRot, 0, poseRot.size)
    System.arraycopy(asset.bindScale, 0, poseScale, 0, poseScale.size)

    val clip = asset.clips.firstOrNull { it.name == clipName } ?: asset.clips.firstOrNull()
    if (clip != null && clip.duration > 0f) {
      var t = timeSec % clip.duration
      if (t < 0f) t += clip.duration
      for (ch in clip.channels) {
        sampleChannel(ch, t)
        val n = ch.nodeIndex
        when (ch.path) {
          "translation" -> {
            val o = n * 3
            poseTrans[o] = sampleValue[0]; poseTrans[o + 1] = sampleValue[1]; poseTrans[o + 2] = sampleValue[2]
          }
          "rotation" -> {
            val o = n * 4
            poseRot[o] = sampleValue[0]; poseRot[o + 1] = sampleValue[1]; poseRot[o + 2] = sampleValue[2]; poseRot[o + 3] = sampleValue[3]
          }
          "scale" -> {
            val o = n * 3
            poseScale[o] = sampleValue[0]; poseScale[o + 1] = sampleValue[1]; poseScale[o + 2] = sampleValue[2]
          }
        }
      }
    }

    // Local matrices from (possibly animated) TRS.
    for (i in 0 until asset.nodeCount) {
      val off = i * 16
      Matrix.setIdentityM(poseLocalMats, off)
      val t3 = i * 3
      Matrix.translateM(poseLocalMats, off, poseTrans[t3], poseTrans[t3 + 1], poseTrans[t3 + 2])
      val r4 = i * 4
      val rotMat = quatToMat4(poseRot[r4], poseRot[r4 + 1], poseRot[r4 + 2], poseRot[r4 + 3])
      Matrix.multiplyMM(tmpMat, 0, poseLocalMats, off, rotMat, 0)
      System.arraycopy(tmpMat, 0, poseLocalMats, off, 16)
      Matrix.scaleM(poseLocalMats, off, poseScale[t3], poseScale[t3 + 1], poseScale[t3 + 2])
    }

    // Globals (normalization applied at roots), parent before child.
    for (idx in asset.nodeOrder) {
      val parent = asset.nodeParent[idx]
      val off = idx * 16
      if (parent < 0) {
        Matrix.multiplyMM(poseGlobalMats, off, normMat, 0, poseLocalMats, off)
      } else {
        Matrix.multiplyMM(poseGlobalMats, off, poseGlobalMats, parent * 16, poseLocalMats, off)
      }
    }

    // Skin matrices = global[joint] * inverseBind (packed 3x4).
    val jointNodes = asset.skinJointNodes
    val ibm = asset.inverseBindMats
    for (j in jointNodes.indices) {
      val nOff = jointNodes[j] * 16
      Matrix.multiplyMM(tmpMat, 0, poseGlobalMats, nOff, ibm, j * 16)
      val sOff = j * 12
      skinMats3x4[sOff + 0] = tmpMat[0]; skinMats3x4[sOff + 1] = tmpMat[4]; skinMats3x4[sOff + 2] = tmpMat[8]; skinMats3x4[sOff + 3] = tmpMat[12]
      skinMats3x4[sOff + 4] = tmpMat[1]; skinMats3x4[sOff + 5] = tmpMat[5]; skinMats3x4[sOff + 6] = tmpMat[9]; skinMats3x4[sOff + 7] = tmpMat[13]
      skinMats3x4[sOff + 8] = tmpMat[2]; skinMats3x4[sOff + 9] = tmpMat[6]; skinMats3x4[sOff + 10] = tmpMat[10]; skinMats3x4[sOff + 11] = tmpMat[14]
    }

    // CPU skinning into dynamic VBOs (same scheme as GlbCharacterModel).
    for (prim in gpuPrimitives) {
      val p = prim.prep
      val bp = p.basePos; val bn = p.baseNorm; val jnts = p.joints; val wts = p.weights
      val out = prim.skinnedFloats
      val sm = skinMats3x4
      for (v in 0 until p.vertexCount) {
        val v3 = v * 3
        val px = bp[v3]; val py = bp[v3 + 1]; val pz = bp[v3 + 2]
        val nx = bn[v3]; val ny = bn[v3 + 1]; val nz = bn[v3 + 2]
        val v4 = v * 4
        val w0 = wts[v4]
        var m00 = 0f; var m01 = 0f; var m02 = 0f; var m03 = 0f
        var m10 = 0f; var m11 = 0f; var m12 = 0f; var m13 = 0f
        var m20 = 0f; var m21 = 0f; var m22 = 0f; var m23 = 0f
        var wsum = 0f
        for (k in 0..3) {
          val w = wts[v4 + k]
          if (w <= 0.0005f) continue
          wsum += w
          val s0 = jnts[v4 + k] * 12
          m00 += sm[s0] * w; m01 += sm[s0 + 1] * w; m02 += sm[s0 + 2] * w; m03 += sm[s0 + 3] * w
          m10 += sm[s0 + 4] * w; m11 += sm[s0 + 5] * w; m12 += sm[s0 + 6] * w; m13 += sm[s0 + 7] * w
          m20 += sm[s0 + 8] * w; m21 += sm[s0 + 9] * w; m22 += sm[s0 + 10] * w; m23 += sm[s0 + 11] * w
        }
        if (wsum <= 1e-6f) {
          val s0 = jnts[v4] * 12
          m00 = sm[s0]; m01 = sm[s0 + 1]; m02 = sm[s0 + 2]; m03 = sm[s0 + 3]
          m10 = sm[s0 + 4]; m11 = sm[s0 + 5]; m12 = sm[s0 + 6]; m13 = sm[s0 + 7]
          m20 = sm[s0 + 8]; m21 = sm[s0 + 9]; m22 = sm[s0 + 10]; m23 = sm[s0 + 11]
        } else {
          val inv = 1f / wsum
          m00 *= inv; m01 *= inv; m02 *= inv; m03 *= inv
          m10 *= inv; m11 *= inv; m12 *= inv; m13 *= inv
          m20 *= inv; m21 *= inv; m22 *= inv; m23 *= inv
        }
        val o6 = v * 6
        out[o6] = m00 * px + m01 * py + m02 * pz + m03
        out[o6 + 1] = m10 * px + m11 * py + m12 * pz + m13
        out[o6 + 2] = m20 * px + m21 * py + m22 * pz + m23
        out[o6 + 3] = m00 * nx + m01 * ny + m02 * nz
        out[o6 + 4] = m10 * nx + m11 * ny + m12 * nz
        out[o6 + 5] = m20 * nx + m21 * ny + m22 * nz
      }
      prim.skinnedBuffer.clear()
      prim.skinnedBuffer.put(out)
      prim.skinnedBuffer.position(0)
      GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, prim.posNormVbo)
      GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, out.size * 4, prim.skinnedBuffer)
    }
    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
  }

  private fun sampleChannel(ch: AnimatedChannel, t: Float) {
    val sampler = ch.sampler
    val times = sampler.times
    val values = sampler.values
    val comps = if (ch.path == "rotation") 4 else 3
    sampleValue.fill(0f)
    if (times.isEmpty() || values.isEmpty()) return
    fun valueAt(keyIdx: Int) {
      val base = if (sampler.interpolation == "CUBICSPLINE") (keyIdx * 3 + 1) * comps else keyIdx * comps
      for (c in 0 until comps) {
        sampleValue[c] = if (base + c < values.size) values[base + c] else 0f
      }
    }
    if (t <= times[0]) { valueAt(0); return }
    if (t >= times[times.size - 1]) { valueAt(times.size - 1); return }
    var lo = 0
    var hi = times.size - 1
    while (lo + 1 < hi) {
      val mid = (lo + hi) / 2
      if (times[mid] <= t) lo = mid else hi = mid
    }
    // lo is the segment start (times[lo] <= t < times[lo+1]) for monotonic times.
    if (times[lo] > t) lo = 0
    val t0 = times[lo]; val t1 = times[lo + 1]
    val alpha = if (t1 > t0) ((t - t0) / (t1 - t0)).coerceIn(0f, 1f) else 0f
    if (sampler.interpolation == "STEP" || alpha <= 0f) { valueAt(lo); return }
    if (alpha >= 1f) { valueAt(lo + 1); return }
    val startBase = if (sampler.interpolation == "CUBICSPLINE") (lo * 3 + 1) * comps else lo * comps
    val endBase = if (sampler.interpolation == "CUBICSPLINE") ((lo + 1) * 3 + 1) * comps else (lo + 1) * comps
    if (ch.path == "rotation") {
      var q1x = values.getOrElse(startBase) { 0f }; var q1y = values.getOrElse(startBase + 1) { 0f }
      var q1z = values.getOrElse(startBase + 2) { 0f }; var q1w = values.getOrElse(startBase + 3) { 1f }
      var q2x = values.getOrElse(endBase) { q1x }; var q2y = values.getOrElse(endBase + 1) { q1y }
      var q2z = values.getOrElse(endBase + 2) { q1z }; var q2w = values.getOrElse(endBase + 3) { q1w }
      var dot = q1x * q2x + q1y * q2y + q1z * q2z + q1w * q2w
      if (dot < 0f) { q2x = -q2x; q2y = -q2y; q2z = -q2z; q2w = -q2w; dot = -dot }
      if (dot > 0.9995f) {
        var rx = q1x + alpha * (q2x - q1x); var ry = q1y + alpha * (q2y - q1y)
        var rz = q1z + alpha * (q2z - q1z); var rw = q1w + alpha * (q2w - q1w)
        val len = sqrt(rx * rx + ry * ry + rz * rz + rw * rw).coerceAtLeast(1e-6f)
        sampleValue[0] = rx / len; sampleValue[1] = ry / len; sampleValue[2] = rz / len; sampleValue[3] = rw / len
      } else {
        val theta = acos(dot.coerceIn(-1f, 1f))
        val sinTheta = sin(theta).coerceAtLeast(1e-6f)
        val a = sin((1f - alpha) * theta) / sinTheta
        val b = sin(alpha * theta) / sinTheta
        sampleValue[0] = a * q1x + b * q2x; sampleValue[1] = a * q1y + b * q2y
        sampleValue[2] = a * q1z + b * q2z; sampleValue[3] = a * q1w + b * q2w
      }
    } else {
      for (c in 0 until comps) {
        val v0 = values.getOrElse(startBase + c) { 0f }
        val v1 = values.getOrElse(endBase + c) { v0 }
        sampleValue[c] = v0 + alpha * (v1 - v0)
      }
    }
  }

  fun draw(shader: TexturedShaderProgram) {
    if (glTextureIds.isEmpty()) return
    for (prim in gpuPrimitives) {
      val texId = glTextureIds.getOrElse(prim.prep.textureIdx) { glTextureIds[0] }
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
    if (glTextureIds.isNotEmpty()) GLES20.glDeleteTextures(glTextureIds.size, glTextureIds, 0)
  }

  private class GlbGpuAnimatedPrimitive(
    val prep: PreparedAnimatedPrimitive,
    val posNormVbo: Int,
    val uvVbo: Int,
    val indexVbo: Int,
    val indexCount: Int,
    val indexType: Int,
    val skinnedFloats: FloatArray,
    val skinnedBuffer: java.nio.FloatBuffer,
  ) {
    fun dispose() {
      GLES20.glDeleteBuffers(3, intArrayOf(posNormVbo, uvVbo, indexVbo), 0)
    }
  }

  private class PreparedAnimatedPrimitive(
    val basePos: FloatArray,
    val baseNorm: FloatArray,
    val uvs: FloatArray,
    val joints: IntArray,
    val weights: FloatArray,
    val indices: IntArray,
    val vertexCount: Int,
    val textureIdx: Int,
  )

  private class AnimatedSampler(
    val times: FloatArray,
    val values: FloatArray,
    val interpolation: String,
  )

  private class AnimatedChannel(
    val nodeIndex: Int,
    val path: String,
    val sampler: AnimatedSampler,
  )

  private class AnimatedClip(
    val name: String,
    val duration: Float,
    val channels: List<AnimatedChannel>,
  )

  private class PreparedAnimatedAsset(
    val primitives: List<PreparedAnimatedPrimitive>,
    val textures: List<GlbCpuTexture>,
    val nodeCount: Int,
    val nodeOrder: IntArray,
    val nodeParent: IntArray,
    val bindTrans: FloatArray,
    val bindRot: FloatArray,
    val bindScale: FloatArray,
    val skinJointNodes: IntArray,
    val inverseBindMats: FloatArray,
    val clips: List<AnimatedClip>,
    val normMat: FloatArray,
  )

  companion object {
    private const val GLB_MAGIC = 0x46546C67
    private const val CHUNK_JSON = 0x4E4F534A
    private const val CHUNK_BIN = 0x004E4942
    private const val TAG = "BanglaWorldGLBA"

    fun loadFromAsset(
      context: Context,
      assetPath: String,
      targetHeight: Float? = null,
      targetLength: Float? = null,
      yawCorrectionDeg: Float = 0f,
    ): GlbAnimatedModel? {
      return runCatching {
        val bytes = context.assets.open(assetPath).use { it.readBytes() }
        val prepared = parseGlbBytes(bytes, targetHeight, targetLength, yawCorrectionDeg)
        uploadToGpu(prepared)
      }.onFailure {
        Log.e(TAG, "Failed to load animated GLB $assetPath", it)
      }.getOrNull()
    }

    private fun uploadToGpu(prepared: PreparedAnimatedAsset): GlbAnimatedModel {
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
        val vbos = IntArray(3)
        GLES20.glGenBuffers(3, vbos, 0)
        val skinnedFloats = FloatArray(p.vertexCount * 6)
        for (v in 0 until p.vertexCount) {
          val v3 = v * 3
          val o6 = v * 6
          skinnedFloats[o6] = p.basePos[v3]
          skinnedFloats[o6 + 1] = p.basePos[v3 + 1]
          skinnedFloats[o6 + 2] = p.basePos[v3 + 2]
          skinnedFloats[o6 + 3] = p.baseNorm[v3]
          skinnedFloats[o6 + 4] = p.baseNorm[v3 + 1]
          skinnedFloats[o6 + 5] = p.baseNorm[v3 + 2]
        }
        val skinnedBuf = ByteBuffer.allocateDirect(skinnedFloats.size * 4)
          .order(ByteOrder.nativeOrder()).asFloatBuffer()
          .apply { put(skinnedFloats); position(0) }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbos[0])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, skinnedFloats.size * 4, skinnedBuf, GLES20.GL_DYNAMIC_DRAW)

        val uvBuf = ByteBuffer.allocateDirect(p.uvs.size * 4)
          .order(ByteOrder.nativeOrder()).asFloatBuffer()
          .apply { put(p.uvs); position(0) }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbos[1])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, p.uvs.size * 4, uvBuf, GLES20.GL_STATIC_DRAW)

        val maxIndex = p.indices.maxOrNull() ?: 0
        val indexType: Int
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, vbos[2])
        if (maxIndex <= 0xFFFF) {
          indexType = GLES20.GL_UNSIGNED_SHORT
          val shortIndices = ShortArray(p.indices.size) { p.indices[it].toShort() }
          val idxBuf = ByteBuffer.allocateDirect(shortIndices.size * 2)
            .order(ByteOrder.nativeOrder()).asShortBuffer()
            .apply { put(shortIndices); position(0) }
          GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, shortIndices.size * 2, idxBuf, GLES20.GL_STATIC_DRAW)
        } else {
          indexType = GLES20.GL_UNSIGNED_INT
          val idxBuf = ByteBuffer.allocateDirect(p.indices.size * 4)
            .order(ByteOrder.nativeOrder()).asIntBuffer()
            .apply { put(p.indices); position(0) }
          GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, p.indices.size * 4, idxBuf, GLES20.GL_STATIC_DRAW)
        }
        GlbGpuAnimatedPrimitive(p, vbos[0], vbos[1], vbos[2], p.indices.size, indexType, skinnedFloats, skinnedBuf)
      }
      GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
      GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
      return GlbAnimatedModel(prepared, gpuPrims, texIds, prepared.normMat)
    }

    private fun parseGlbBytes(
      bytes: ByteArray,
      targetHeight: Float?,
      targetLength: Float?,
      yawCorrectionDeg: Float,
    ): PreparedAnimatedAsset {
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

      val nodeParent = IntArray(nodeCount) { -1 }
      val bindTrans = FloatArray(nodeCount * 3)
      val bindRot = FloatArray(nodeCount * 4) { i -> if (i % 4 == 3) 1f else 0f }
      val bindScale = FloatArray(nodeCount * 3) { 1f }
      for (i in 0 until nodeCount) {
        val nd = nodesArr.getJSONObject(i)
        nd.optJSONArray("children")?.let { ch ->
          for (c in 0 until ch.length()) nodeParent[ch.getInt(c)] = i
        }
        val tOff = i * 3
        val rOff = i * 4
        if (nd.has("matrix")) {
          val m = nd.getJSONArray("matrix")
          val mv = FloatArray(16) { m.getDouble(it).toFloat() }
          bindTrans[tOff] = mv[12]; bindTrans[tOff + 1] = mv[13]; bindTrans[tOff + 2] = mv[14]
          val sx = sqrt(mv[0] * mv[0] + mv[1] * mv[1] + mv[2] * mv[2]).coerceAtLeast(1e-6f)
          val sy = sqrt(mv[4] * mv[4] + mv[5] * mv[5] + mv[6] * mv[6]).coerceAtLeast(1e-6f)
          val sz = sqrt(mv[8] * mv[8] + mv[9] * mv[9] + mv[10] * mv[10]).coerceAtLeast(1e-6f)
          bindScale[tOff] = sx; bindScale[tOff + 1] = sy; bindScale[tOff + 2] = sz
          val q = matToQuat(
            mv[0] / sx, mv[4] / sy, mv[8] / sz,
            mv[1] / sx, mv[5] / sy, mv[9] / sz,
            mv[2] / sx, mv[6] / sy, mv[10] / sz,
          )
          bindRot[rOff] = q[0]; bindRot[rOff + 1] = q[1]; bindRot[rOff + 2] = q[2]; bindRot[rOff + 3] = q[3]
        } else {
          nd.optJSONArray("translation")?.let { t ->
            bindTrans[tOff] = t.getDouble(0).toFloat(); bindTrans[tOff + 1] = t.getDouble(1).toFloat(); bindTrans[tOff + 2] = t.getDouble(2).toFloat()
          }
          nd.optJSONArray("rotation")?.let { r ->
            bindRot[rOff] = r.getDouble(0).toFloat(); bindRot[rOff + 1] = r.getDouble(1).toFloat()
            bindRot[rOff + 2] = r.getDouble(2).toFloat(); bindRot[rOff + 3] = r.getDouble(3).toFloat()
          }
          nd.optJSONArray("scale")?.let { s ->
            bindScale[tOff] = s.getDouble(0).toFloat(); bindScale[tOff + 1] = s.getDouble(1).toFloat(); bindScale[tOff + 2] = s.getDouble(2).toFloat()
          }
        }
      }
      // Topological order (parent before child).
      val nodeOrder = IntArray(nodeCount)
      val visited = BooleanArray(nodeCount)
      var cursor = 0
      fun visit(idx: Int) {
        if (visited[idx]) return
        val p = nodeParent[idx]
        if (p >= 0 && !visited[p]) visit(p)
        visited[idx] = true
        nodeOrder[cursor++] = idx
      }
      for (i in 0 until nodeCount) visit(i)

      // Skin (required for animated playback).
      val skinsArr = root.getJSONArray("skins")
      val skinObj = skinsArr.getJSONObject(0)
      val jointsArr = skinObj.getJSONArray("joints")
      val skinJointNodes = IntArray(jointsArr.length()) { jointsArr.getInt(it) }
      val ibmAccIdx = skinObj.getInt("inverseBindMatrices")
      val inverseBindMats = readFloatAccessor(accessors.getJSONObject(ibmAccIdx), bufferViews, binBuf, 16)

      // Materials & textures (embedded images / baseColorFactor, same rules as static loader).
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
        if (alphaFactor < 0.05f) { matSkip[mi] = true; continue }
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
              decodeScaledBitmap(bin, bv.optInt("byteOffset", 0), bv.getInt("byteLength"), maxDim = 1024)
            } else null
            if (bmp != null) {
              val newIdx = cpuTextures.size
              cpuTextures.add(GlbCpuTexture(bmp.width, bmp.height, bmp, 0xFFFFFFFF.toInt()))
              imgIdxToTexIdx[imgIdx] = newIdx
              matToTexIdx[mi] = newIdx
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

      // Mesh primitives with skinning attributes.
      val meshesArr = root.optJSONArray("meshes") ?: JSONArray()
      val primitives = mutableListOf<PreparedAnimatedPrimitive>()
      for (mi in 0 until meshesArr.length()) {
        val primsArr = meshesArr.getJSONObject(mi).getJSONArray("primitives")
        for (pi in 0 until primsArr.length()) {
          val prim = primsArr.getJSONObject(pi)
          if (prim.optInt("mode", 4) != 4) continue
          val matIdx = prim.optInt("material", -1)
          if (matIdx in matSkip.indices && matSkip[matIdx]) continue
          val attrs = prim.getJSONObject("attributes")
          val posAcc = accessors.getJSONObject(attrs.getInt("POSITION"))
          val vertCount = posAcc.getInt("count")
          if (vertCount <= 0 || !prim.has("indices")) continue
          val pos = readFloatAccessor(posAcc, bufferViews, binBuf, 3)
          val norm = if (attrs.has("NORMAL")) {
            readFloatAccessor(accessors.getJSONObject(attrs.getInt("NORMAL")), bufferViews, binBuf, 3)
          } else {
            FloatArray(vertCount * 3) { idx -> if (idx % 3 == 1) 1f else 0f }
          }
          val uvs = if (attrs.has("TEXCOORD_0")) {
            readFloatAccessor(accessors.getJSONObject(attrs.getInt("TEXCOORD_0")), bufferViews, binBuf, 2)
          } else {
            FloatArray(vertCount * 2)
          }
          val joints = if (attrs.has("JOINTS_0")) {
            readInt4Accessor(accessors.getJSONObject(attrs.getInt("JOINTS_0")), bufferViews, binBuf, skinJointNodes.size)
          } else {
            IntArray(vertCount * 4)
          }
          val weights = if (attrs.has("WEIGHTS_0")) {
            readWeightsAccessor(accessors.getJSONObject(attrs.getInt("WEIGHTS_0")), bufferViews, binBuf)
          } else {
            FloatArray(vertCount * 4) { idx -> if (idx % 4 == 0) 1f else 0f }
          }
          val indices = readIndicesAsInt(accessors.getJSONObject(prim.getInt("indices")), bufferViews, binBuf)
          primitives.add(
            PreparedAnimatedPrimitive(
              basePos = pos, baseNorm = norm, uvs = uvs, joints = joints, weights = weights,
              indices = indices, vertexCount = vertCount,
              textureIdx = if (matIdx in matToTexIdx.indices) matToTexIdx[matIdx] else 0,
            )
          )
        }
      }
      require(primitives.isNotEmpty()) { "No drawable primitives" }

      // Animation clips.
      val clips = mutableListOf<AnimatedClip>()
      val animsArr = root.optJSONArray("animations") ?: JSONArray()
      for (ai in 0 until animsArr.length()) {
        val anim = animsArr.getJSONObject(ai)
        val samplersArr = anim.getJSONArray("samplers")
        val samplers = mutableListOf<AnimatedSampler>()
        var duration = 0f
        for (si in 0 until samplersArr.length()) {
          val sObj = samplersArr.getJSONObject(si)
          val times = readFloatAccessor(accessors.getJSONObject(sObj.getInt("input")), bufferViews, binBuf, 1)
          if (times.isNotEmpty()) duration = max(duration, times[times.size - 1])
          val outAcc = accessors.getJSONObject(sObj.getInt("output"))
          val comps = when (outAcc.optString("type", "VEC3")) {
            "VEC4" -> 4
            "VEC2" -> 2
            else -> 3
          }
          val values = readFloatAccessor(outAcc, bufferViews, binBuf, comps)
          samplers.add(AnimatedSampler(times, values, sObj.optString("interpolation", "LINEAR")))
        }
        val channels = mutableListOf<AnimatedChannel>()
        val channelsArr = anim.optJSONArray("channels") ?: JSONArray()
        for (ci in 0 until channelsArr.length()) {
          val chObj = channelsArr.getJSONObject(ci)
          val target = chObj.getJSONObject("target")
          val nodeIdx = target.optInt("node", -1)
          val samplerIdx = chObj.optInt("sampler", -1)
          if (nodeIdx in 0 until nodeCount && samplerIdx in samplers.indices) {
            channels.add(AnimatedChannel(nodeIdx, target.optString("path", "translation"), samplers[samplerIdx]))
          }
        }
        clips.add(AnimatedClip(anim.optString("name", "clip$ai"), duration, channels))
      }

      // Bind-pose skinned bounds -> normalization matrix.
      val localMats = FloatArray(nodeCount * 16)
      for (i in 0 until nodeCount) {
        val off = i * 16
        Matrix.setIdentityM(localMats, off)
        val t3 = i * 3
        Matrix.translateM(localMats, off, bindTrans[t3], bindTrans[t3 + 1], bindTrans[t3 + 2])
        val r4 = i * 4
        val rotMat = quatToMat4(bindRot[r4], bindRot[r4 + 1], bindRot[r4 + 2], bindRot[r4 + 3])
        val tmp = FloatArray(16)
        Matrix.multiplyMM(tmp, 0, localMats, off, rotMat, 0)
        System.arraycopy(tmp, 0, localMats, off, 16)
        Matrix.scaleM(localMats, off, bindScale[t3], bindScale[t3 + 1], bindScale[t3 + 2])
      }
      val globalMats = FloatArray(nodeCount * 16)
      for (idx in nodeOrder) {
        val p = nodeParent[idx]
        val off = idx * 16
        if (p < 0) {
          System.arraycopy(localMats, off, globalMats, off, 16)
        } else {
          Matrix.multiplyMM(globalMats, off, globalMats, p * 16, localMats, off)
        }
      }
      val skinMats = FloatArray(skinJointNodes.size * 12)
      val tmpJoint = FloatArray(16)
      for (j in skinJointNodes.indices) {
        Matrix.multiplyMM(tmpJoint, 0, globalMats, skinJointNodes[j] * 16, inverseBindMats, j * 16)
        val sOff = j * 12
        skinMats[sOff + 0] = tmpJoint[0]; skinMats[sOff + 1] = tmpJoint[4]; skinMats[sOff + 2] = tmpJoint[8]; skinMats[sOff + 3] = tmpJoint[12]
        skinMats[sOff + 4] = tmpJoint[1]; skinMats[sOff + 5] = tmpJoint[5]; skinMats[sOff + 6] = tmpJoint[9]; skinMats[sOff + 7] = tmpJoint[13]
        skinMats[sOff + 8] = tmpJoint[2]; skinMats[sOff + 9] = tmpJoint[6]; skinMats[sOff + 10] = tmpJoint[10]; skinMats[sOff + 11] = tmpJoint[14]
      }
      var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
      var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
      for (p in primitives) {
        for (v in 0 until p.vertexCount) {
          val v3 = v * 3
          val v4 = v * 4
          var x = 0f; var y = 0f; var z = 0f
          var wsum = 0f
          for (k in 0..3) {
            val w = p.weights[v4 + k]
            if (w <= 0.0005f) continue
            wsum += w
            val s0 = p.joints[v4 + k] * 12
            x += (skinMats[s0] * p.basePos[v3] + skinMats[s0 + 1] * p.basePos[v3 + 1] + skinMats[s0 + 2] * p.basePos[v3 + 2] + skinMats[s0 + 3]) * w
            y += (skinMats[s0 + 4] * p.basePos[v3] + skinMats[s0 + 5] * p.basePos[v3 + 1] + skinMats[s0 + 6] * p.basePos[v3 + 2] + skinMats[s0 + 7]) * w
            z += (skinMats[s0 + 8] * p.basePos[v3] + skinMats[s0 + 9] * p.basePos[v3 + 1] + skinMats[s0 + 10] * p.basePos[v3 + 2] + skinMats[s0 + 11]) * w
          }
          if (wsum <= 1e-6f) continue
          x /= wsum; y /= wsum; z /= wsum
          if (x < minX) minX = x
          if (x > maxX) maxX = x
          if (y < minY) minY = y
          if (y > maxY) maxY = y
          if (z < minZ) minZ = z
          if (z > maxZ) maxZ = z
        }
      }
      if (minX == Float.MAX_VALUE) { minX = 0f; minY = 0f; minZ = 0f; maxX = 1f; maxY = 1f; maxZ = 1f }
      val sizeX = maxX - minX
      val sizeY = maxY - minY
      val sizeZ = maxZ - minZ
      val scale = when {
        targetHeight != null -> targetHeight / sizeY.coerceAtLeast(0.001f)
        targetLength != null -> targetLength / sizeZ.coerceAtLeast(0.001f)
        else -> targetLength ?: 1.8f / sizeY.coerceAtLeast(0.001f)
      }
      val centerX = (minX + maxX) * 0.5f
      val centerZ = (minZ + maxZ) * 0.5f
      // norm = Scale * RotY(yaw) * Translate(-centerX, -minY, -centerZ)
      val normMat = FloatArray(16)
      Matrix.setIdentityM(normMat, 0)
      Matrix.scaleM(normMat, 0, scale, scale, scale)
      if (abs(yawCorrectionDeg) > 0.001f) {
        val rot = FloatArray(16)
        Matrix.setIdentityM(rot, 0)
        Matrix.rotateM(rot, 0, yawCorrectionDeg, 0f, 1f, 0f)
        val tmp = FloatArray(16)
        Matrix.multiplyMM(tmp, 0, normMat, 0, rot, 0)
        System.arraycopy(tmp, 0, normMat, 0, 16)
      }
      Matrix.translateM(normMat, 0, -centerX, -minY, -centerZ)

      return PreparedAnimatedAsset(
        primitives = primitives,
        textures = cpuTextures,
        nodeCount = nodeCount,
        nodeOrder = nodeOrder,
        nodeParent = nodeParent,
        bindTrans = bindTrans,
        bindRot = bindRot,
        bindScale = bindScale,
        skinJointNodes = skinJointNodes,
        inverseBindMats = inverseBindMats,
        clips = clips,
        normMat = normMat,
      )
    }

    private fun decodeScaledBitmap(bytes: ByteArray, offset: Int, length: Int, maxDim: Int): Bitmap? {
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeByteArray(bytes, offset, length, bounds)
      if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
      var sample = 1
      while ((bounds.outWidth / sample) > maxDim || (bounds.outHeight / sample) > maxDim) sample *= 2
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
        else -> comps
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

    private fun readInt4Accessor(acc: JSONObject, bufferViews: JSONArray, buf: ByteBuffer, maxJoint: Int): IntArray {
      val count = acc.getInt("count")
      val compType = acc.getInt("componentType")
      val elemBytes = if (compType == 5121) 4 else 8
      val (base, stride) = accessorOffsetAndStride(acc, bufferViews, elemBytes)
      val out = IntArray(count * 4)
      val upper = (maxJoint - 1).coerceAtLeast(0)
      for (i in 0 until count) {
        buf.position(base + i * stride)
        for (c in 0 until 4) {
          val v = if (compType == 5121) (buf.get().toInt() and 0xFF) else (buf.getShort().toInt() and 0xFFFF)
          out[i * 4 + c] = v.coerceIn(0, upper)
        }
      }
      return out
    }

    private fun readWeightsAccessor(acc: JSONObject, bufferViews: JSONArray, buf: ByteBuffer): FloatArray {
      // WEIGHTS_0 is VEC4; reuse the generic float reader (handles normalized ints).
      return readFloatAccessor(acc, bufferViews, buf, 4)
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

    /** Rotation matrix (row-major r00..r22) to quaternion (x,y,z,w). */
    private fun matToQuat(
      r00: Float, r01: Float, r02: Float,
      r10: Float, r11: Float, r12: Float,
      r20: Float, r21: Float, r22: Float,
    ): FloatArray {
      val trace = r00 + r11 + r22
      return when {
        trace > 0f -> {
          val s = sqrt(trace + 1f) * 2f
          floatArrayOf((r21 - r12) / s, (r02 - r20) / s, (r10 - r01) / s, 0.25f * s)
        }
        r00 > r11 && r00 > r22 -> {
          val s = sqrt(1f + r00 - r11 - r22) * 2f
          floatArrayOf(0.25f * s, (r01 + r10) / s, (r02 + r20) / s, (r21 - r12) / s)
        }
        r11 > r22 -> {
          val s = sqrt(1f + r11 - r00 - r22) * 2f
          floatArrayOf((r01 + r10) / s, 0.25f * s, (r12 + r21) / s, (r02 - r20) / s)
        }
        else -> {
          val s = sqrt(1f + r22 - r00 - r11) * 2f
          floatArrayOf((r02 + r20) / s, (r12 + r21) / s, 0.25f * s, (r10 - r01) / s)
        }
      }
    }
  }
}
                       