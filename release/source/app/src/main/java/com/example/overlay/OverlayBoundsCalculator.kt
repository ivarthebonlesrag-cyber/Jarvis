package com.example.overlay

import kotlin.math.roundToInt

data class OverlayPosition(val x: Int, val y: Int)

object OverlayBoundsCalculator {

  /**
   * Clamps floating bubble coordinates inside visible screen area, keeping safe margin away
   * from status bar and bottom navigation/gesture bar (critical for 720x1600 displays).
   */
  fun clampPosition(
      x: Int,
      y: Int,
      screenWidthPx: Int,
      screenHeightPx: Int,
      bubbleWidthPx: Int,
      bubbleHeightPx: Int,
      topInsetPx: Int = 64,
      bottomInsetPx: Int = 112,
      edgeMarginPx: Int = 12,
  ): OverlayPosition {
    val maxX = (screenWidthPx - bubbleWidthPx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
    val minY = topInsetPx.coerceAtLeast(edgeMarginPx)
    val maxY = (screenHeightPx - bubbleHeightPx - bottomInsetPx).coerceAtLeast(minY)
    return OverlayPosition(
        x = x.coerceIn(edgeMarginPx, maxX),
        y = y.coerceIn(minY, maxY),
    )
  }

  /**
   * Snaps the floating bubble to the nearest horizontal screen edge (left or right).
   */
  fun snapToEdge(
      currentX: Int,
      currentY: Int,
      screenWidthPx: Int,
      screenHeightPx: Int,
      bubbleWidthPx: Int,
      bubbleHeightPx: Int,
      topInsetPx: Int = 64,
      bottomInsetPx: Int = 112,
      edgeMarginPx: Int = 12,
  ): OverlayPosition {
    val centerX = currentX + bubbleWidthPx / 2f
    val targetX =
        if (centerX < screenWidthPx / 2f) {
          edgeMarginPx
        } else {
          (screenWidthPx - bubbleWidthPx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        }
    return clampPosition(
        x = targetX,
        y = currentY,
        screenWidthPx = screenWidthPx,
        screenHeightPx = screenHeightPx,
        bubbleWidthPx = bubbleWidthPx,
        bubbleHeightPx = bubbleHeightPx,
        topInsetPx = topInsetPx,
        bottomInsetPx = bottomInsetPx,
        edgeMarginPx = edgeMarginPx,
    )
  }

  fun computePanelWidthPx(screenWidthPx: Int): Int {
    return (screenWidthPx * 0.88f).roundToInt().coerceIn(280, 960)
  }
}
