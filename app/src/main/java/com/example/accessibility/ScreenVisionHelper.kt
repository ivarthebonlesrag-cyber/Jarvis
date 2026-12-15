package com.example.accessibility

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.Base64
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class OcrBlockInfo(
    val text: String,
    val bounds: Rect,
)

object ScreenVisionHelper {

  private val recognizer by lazy {
    TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
  }

  /**
   * Runs on-device ML Kit OCR on the captured screen bitmap with a strict 2-second timeout.
   * Safe when running in unit tests without Play Services by catching initialization errors.
   */
  suspend fun extractOcrBlocks(bitmap: Bitmap): List<OcrBlockInfo> =
      withContext(Dispatchers.Default) {
        withTimeoutOrNull(2_000L) {
          suspendCancellableCoroutine { cont ->
            try {
              val image = InputImage.fromBitmap(bitmap, 0)
              recognizer.process(image)
                  .addOnSuccessListener { result ->
                    val out = mutableListOf<OcrBlockInfo>()
                    val seen = HashSet<String>()
                    for (block in result.textBlocks) {
                      for (line in block.lines) {
                        val txt = line.text.trim()
                        val box = line.boundingBox ?: continue
                        if (txt.isNotEmpty() && box.width() > 4 && box.height() > 4) {
                          val key = "${txt.lowercase()}|${box.left / 16},${box.top / 16}"
                          if (seen.add(key)) {
                            out.add(OcrBlockInfo(text = txt.take(80), bounds = box))
                          }
                        }
                      }
                    }
                    if (cont.isActive) cont.resume(out)
                  }
                  .addOnFailureListener {
                    if (cont.isActive) cont.resume(emptyList())
                  }
            } catch (_: Throwable) {
              if (cont.isActive) cont.resume(emptyList())
            }
          }
        } ?: emptyList()
      }

  /**
   * Draws numbered bounding boxes for elements onto a scaled JPEG copy of the screenshot
   * and returns Base64 JPEG string for multimodal vision models.
   */
  suspend fun encodeAnnotatedScreenshot(
      source: Bitmap,
      nodes: List<ScreenNodeInfo>,
      maxWidthPx: Int = 960,
  ): String? =
      withContext(Dispatchers.Default) {
        runCatching {
          val srcW = source.width.coerceAtLeast(1)
          val srcH = source.height.coerceAtLeast(1)
          val scale = if (srcW > maxWidthPx) maxWidthPx.toFloat() / srcW else 1f
          val dstW = (srcW * scale).toInt().coerceAtLeast(1)
          val dstH = (srcH * scale).toInt().coerceAtLeast(1)

          val annotated = Bitmap.createScaledBitmap(source, dstW, dstH, true)
          val canvas = Canvas(annotated)

          val boxPaint =
              Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 3f
              }
          val badgeBgPaint =
              Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
              }
          val badgeTextPaint =
              Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 24f
                isFakeBoldText = true
              }

          nodes.take(60).forEach { node ->
            val rect = parseBounds(node.boundsSummary) ?: return@forEach
            val l = (rect.left * scale).coerceIn(0f, (dstW - 2).toFloat())
            val t = (rect.top * scale).coerceIn(0f, (dstH - 2).toFloat())
            val r = (rect.right * scale).coerceIn(l + 2f, dstW.toFloat())
            val b = (rect.bottom * scale).coerceIn(t + 2f, dstH.toFloat())

            val color =
                when {
                  node.editable -> Color.rgb(34, 197, 94) // green
                  node.clickable -> Color.rgb(99, 102, 241) // indigo
                  node.className == "OcrText" -> Color.rgb(245, 158, 11) // amber
                  else -> Color.rgb(148, 163, 184) // slate
                }
            boxPaint.color = color
            badgeBgPaint.color = color

            canvas.drawRect(l, t, r, b, boxPaint)

            val label = "${node.index}"
            val tw = badgeTextPaint.measureText(label)
            val badgeW = tw + 12f
            val badgeH = 28f
            val bx = l.coerceAtMost((dstW - badgeW).coerceAtLeast(0f))
            val by = (t - badgeH).let { if (it < 0f) t else it }
            canvas.drawRect(bx, by, bx + badgeW, by + badgeH, badgeBgPaint)
            canvas.drawText(label, bx + 6f, by + 21f, badgeTextPaint)
          }

          val out = ByteArrayOutputStream()
          annotated.compress(Bitmap.CompressFormat.JPEG, 72, out)
          if (annotated !== source) annotated.recycle()
          Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }.getOrNull()
      }

  fun parseBounds(boundsSummary: String): Rect? {
    val parts = boundsSummary.split(",").mapNotNull { it.trim().toIntOrNull() }
    if (parts.size != 4) return null
    return Rect(parts[0], parts[1], parts[2], parts[3])
  }
}
