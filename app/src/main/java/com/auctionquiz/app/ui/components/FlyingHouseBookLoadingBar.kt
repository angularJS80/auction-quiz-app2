package com.auctionquiz.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.auctionquiz.app.ui.theme.IconBookPurple
import com.auctionquiz.app.ui.theme.IconBookPurpleLight
import com.auctionquiz.app.ui.theme.IconCloudBlue
import com.auctionquiz.app.ui.theme.IconHouseRoof
import com.auctionquiz.app.ui.theme.IconHouseRoofHighlight
import com.auctionquiz.app.ui.theme.IconHouseWall
import com.auctionquiz.app.ui.theme.IconHouseWallShade
import com.auctionquiz.app.ui.theme.IconOutline
import com.auctionquiz.app.ui.theme.IconPageShadow
import com.auctionquiz.app.ui.theme.IconPageWhite
import kotlin.math.PI
import kotlin.math.sin

/**
 * Custom loading indicator depicting the 365경매퀴즈 house riding an open flying book
 * across a rounded progress track with drifting clouds and wind trails.
 */
@Composable
fun FlyingHouseBookLoadingBar(
  progress: Int,
  isHtmlLoading: Boolean,
  contentDescriptionText: String,
  modifier: Modifier = Modifier,
) {
  val infiniteTransition = rememberInfiniteTransition(label = "flying_book_transition")

  // Wing-like page flap & vertical bobbing
  val flapPhase by
    infiniteTransition.animateFloat(
      initialValue = 0f,
      targetValue = (2f * PI).toFloat(),
      animationSpec =
        infiniteRepeatable(
          animation = tween(durationMillis = 900, easing = LinearEasing),
          repeatMode = RepeatMode.Restart,
        ),
      label = "page_flap_phase",
    )

  // Parallax clouds scrolling right-to-left
  val cloudScroll by
    infiniteTransition.animateFloat(
      initialValue = 0f,
      targetValue = 1f,
      animationSpec =
        infiniteRepeatable(
          animation = tween(durationMillis = 3600, easing = LinearEasing),
          repeatMode = RepeatMode.Restart,
        ),
      label = "cloud_scroll",
    )

  // Forward glide used once HTML finishes loading and we wait for onWebAppReady
  val indeterminateGlide by
    infiniteTransition.animateFloat(
      initialValue = 0.08f,
      targetValue = 0.94f,
      animationSpec =
        infiniteRepeatable(
          animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
          repeatMode = RepeatMode.Restart,
        ),
      label = "indeterminate_glide",
    )

  val animatedProgress by
    animateFloatAsState(
      targetValue = (progress.coerceIn(0, 100) / 100f).coerceAtLeast(0.08f),
      animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
      label = "determinate_progress",
    )

  val activeFraction = if (isHtmlLoading) animatedProgress else indeterminateGlide
  val trackColor = MaterialTheme.colorScheme.surfaceVariant
  val trailStartColor = IconBookPurple
  val trailEndColor = IconHouseRoof
  val sparkleColor = MaterialTheme.colorScheme.secondary

  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    modifier =
      modifier
        .fillMaxWidth()
        .widthIn(max = 280.dp)
        .semantics { contentDescription = contentDescriptionText },
  ) {
    Box(modifier = Modifier.fillMaxWidth().height(104.dp)) {
      Canvas(modifier = Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val trackHeight = 8.dp.toPx()
        val trackTop = h - trackHeight - 2.dp.toPx()
        val trackCorner = CornerRadius(trackHeight / 2f, trackHeight / 2f)

        // Soft sky glow behind flight area
        drawOval(
          color = IconCloudBlue.copy(alpha = 0.35f),
          topLeft = Offset(w * 0.08f, h * 0.14f),
          size = Size(w * 0.84f, h * 0.62f),
        )

        // Drifting background clouds (parallax)
        val cloud1X = ((1.15f - cloudScroll * 1.35f) % 1.35f).let { if (it < -0.2f) it + 1.35f else it } * w
        val cloud2X =
          ((1.65f - cloudScroll * 1.35f) % 1.35f).let { if (it < -0.2f) it + 1.35f else it } * w
        drawMiniCloud(center = Offset(cloud1X, h * 0.24f), scale = 0.88f)
        drawMiniCloud(center = Offset(cloud2X, h * 0.48f), scale = 0.64f)

        // Sprite dimensions & animated flight offsets
        val spriteW = 74.dp.toPx()
        val spriteH = 64.dp.toPx()
        val horizontalPadding = spriteW * 0.42f
        val usableWidth = (w - horizontalPadding * 2f).coerceAtLeast(1f)
        val spriteCenterX = horizontalPadding + usableWidth * activeFraction

        val bobOffset = sin(flapPhase) * 4.5.dp.toPx()
        val flapAmount = sin(flapPhase)
        val tiltDegrees = 5.5f + flapAmount * 2.5f
        val spriteCenterY = trackTop - spriteH * 0.56f + bobOffset

        // Progress track background
        drawRoundRect(
          color = trackColor,
          topLeft = Offset(0f, trackTop),
          size = Size(w, trackHeight),
          cornerRadius = trackCorner,
        )

        // Progress trail directly under the flying house-on-book
        val fillWidth = (spriteCenterX).coerceIn(trackHeight, w)
        drawRoundRect(
          brush =
            Brush.horizontalGradient(
              colors = listOf(trailStartColor, trailEndColor),
              startX = 0f,
              endX = fillWidth,
            ),
          topLeft = Offset(0f, trackTop),
          size = Size(fillWidth, trackHeight),
          cornerRadius = trackCorner,
        )

        // Subtle wind speed streaks & sparkles trailing behind the flying book
        val trailAlpha = 0.45f + 0.35f * ((flapAmount + 1f) / 2f)
        drawWindTrail(
          origin = Offset(spriteCenterX - spriteW * 0.48f, spriteCenterY + spriteH * 0.14f),
          trailLength = 28.dp.toPx(),
          sparkleColor = sparkleColor,
          alpha = trailAlpha,
          phase = flapPhase,
        )

        // Flying house riding the open book
        translate(left = spriteCenterX - spriteW / 2f, top = spriteCenterY - spriteH / 2f) {
          rotate(degrees = tiltDegrees, pivot = Offset(spriteW / 2f, spriteH / 2f)) {
            drawHouseOnFlyingBook(
              spriteW = spriteW,
              spriteH = spriteH,
              flapAmount = flapAmount,
            )
          }
        }
      }
    }
    Spacer(modifier = Modifier.height(2.dp))
  }
}

private fun DrawScope.drawMiniCloud(center: Offset, scale: Float) {
  val strokeW = 1.8.dp.toPx() * scale
  val r = 10.dp.toPx() * scale
  val cloudPath =
    Path().apply {
      moveTo(center.x - r * 1.45f, center.y + r * 0.55f)
      lineTo(center.x + r * 1.45f, center.y + r * 0.55f)
      cubicTo(
        center.x + r * 1.95f,
        center.y + r * 0.55f,
        center.x + r * 1.95f,
        center.y - r * 0.25f,
        center.x + r * 1.25f,
        center.y - r * 0.25f,
      )
      cubicTo(
        center.x + r * 1.2f,
        center.y - r * 1.05f,
        center.x + r * 0.15f,
        center.y - r * 1.15f,
        center.x - r * 0.2f,
        center.y - r * 0.5f,
      )
      cubicTo(
        center.x - r * 0.75f,
        center.y - r * 0.85f,
        center.x - r * 1.35f,
        center.y - r * 0.45f,
        center.x - r * 1.25f,
        center.y + r * 0.05f,
      )
      cubicTo(
        center.x - r * 1.75f,
        center.y + r * 0.05f,
        center.x - r * 1.85f,
        center.y + r * 0.55f,
        center.x - r * 1.45f,
        center.y + r * 0.55f,
      )
      close()
    }
  drawPath(path = cloudPath, color = IconPageWhite.copy(alpha = 0.92f))
  drawPath(
    path = cloudPath,
    color = IconOutline.copy(alpha = 0.65f),
    style = Stroke(width = strokeW, join = StrokeJoin.Round, cap = StrokeCap.Round),
  )
}

private fun DrawScope.drawWindTrail(
  origin: Offset,
  trailLength: Float,
  sparkleColor: Color,
  alpha: Float,
  phase: Float,
) {
  val lineStroke = 2.dp.toPx()
  val dashShift = sin(phase) * 3.dp.toPx()

  drawLine(
    color = IconCloudBlue.copy(alpha = alpha),
    start = Offset(origin.x - trailLength + dashShift, origin.y - 6.dp.toPx()),
    end = Offset(origin.x - 4.dp.toPx() + dashShift, origin.y - 6.dp.toPx()),
    strokeWidth = lineStroke,
    cap = StrokeCap.Round,
  )
  drawLine(
    color = sparkleColor.copy(alpha = alpha * 0.75f),
    start = Offset(origin.x - trailLength * 0.78f - dashShift * 0.5f, origin.y + 3.dp.toPx()),
    end = Offset(origin.x - 2.dp.toPx() - dashShift * 0.5f, origin.y + 3.dp.toPx()),
    strokeWidth = lineStroke * 0.85f,
    cap = StrokeCap.Round,
  )
  drawLine(
    color = IconHouseRoof.copy(alpha = alpha * 0.55f),
    start = Offset(origin.x - trailLength * 0.5f + dashShift * 0.3f, origin.y + 11.dp.toPx()),
    end = Offset(origin.x - 6.dp.toPx() + dashShift * 0.3f, origin.y + 11.dp.toPx()),
    strokeWidth = lineStroke * 0.7f,
    cap = StrokeCap.Round,
  )

  // Tiny floating sparkle dot
  drawCircle(
    color = sparkleColor.copy(alpha = alpha),
    radius = 2.dp.toPx(),
    center = Offset(origin.x - trailLength * 0.9f, origin.y + 9.dp.toPx() - dashShift * 0.4f),
  )
  drawCircle(
    color = IconHouseRoof.copy(alpha = alpha * 0.8f),
    radius = 1.6.dp.toPx(),
    center = Offset(origin.x - trailLength * 1.15f, origin.y - 1.dp.toPx() + dashShift * 0.4f),
  )
}

private fun DrawScope.drawHouseOnFlyingBook(
  spriteW: Float,
  spriteH: Float,
  flapAmount: Float,
) {
  val strokeW = 2.2.dp.toPx()
  val outlineStroke = Stroke(width = strokeW, join = StrokeJoin.Round, cap = StrokeCap.Round)
  val cx = spriteW * 0.5f
  val wingLift = flapAmount * spriteH * 0.085f

  // --- 1. Purple Open Book Cover ---
  val coverTopY = spriteH * 0.56f
  val coverBottomY = spriteH * 0.86f
  val bookCoverPath =
    Path().apply {
      moveTo(cx - spriteW * 0.36f, coverTopY + wingLift * 0.65f)
      lineTo(cx - spriteW * 0.47f, coverBottomY + wingLift * 0.4f)
      lineTo(cx - spriteW * 0.075f, coverBottomY)
      arcTo(
        rect =
          Rect(
            left = cx - spriteW * 0.085f,
            top = coverBottomY - spriteH * 0.09f,
            right = cx + spriteW * 0.085f,
            bottom = coverBottomY + spriteH * 0.11f,
          ),
        startAngleDegrees = 180f,
        sweepAngleDegrees = -180f,
        forceMoveTo = false,
      )
      lineTo(cx + spriteW * 0.47f, coverBottomY + wingLift * 0.4f)
      lineTo(cx + spriteW * 0.36f, coverTopY + wingLift * 0.65f)
      close()
    }
  drawPath(path = bookCoverPath, color = IconBookPurple)
  // Subtle left cover highlight strip
  val leftCoverHighlight =
    Path().apply {
      moveTo(cx - spriteW * 0.36f, coverTopY + wingLift * 0.65f)
      lineTo(cx - spriteW * 0.44f, coverBottomY + wingLift * 0.4f)
      lineTo(cx - spriteW * 0.35f, coverBottomY + wingLift * 0.3f)
      lineTo(cx - spriteW * 0.28f, coverTopY + wingLift * 0.5f)
      close()
    }
  drawPath(path = leftCoverHighlight, color = IconBookPurpleLight)
  drawPath(path = bookCoverPath, color = IconOutline, style = outlineStroke)

  // --- 2. Open White Pages (flapping like wings) ---
  val spineTopY = spriteH * 0.50f
  val spineBottomY = spriteH * 0.80f

  val leftPagePath =
    Path().apply {
      moveTo(cx, spineTopY)
      quadraticTo(
        cx - spriteW * 0.23f,
        spriteH * 0.38f + wingLift * 1.15f,
        cx - spriteW * 0.40f,
        spriteH * 0.72f + wingLift * 0.7f,
      )
      quadraticTo(
        cx - spriteW * 0.18f,
        spriteH * 0.68f + wingLift * 0.35f,
        cx,
        spineBottomY,
      )
      close()
    }
  drawPath(path = leftPagePath, color = IconPageWhite)
  // Subtle inner page crease shadow
  val leftShadow =
    Path().apply {
      moveTo(cx, spineBottomY)
      quadraticTo(
        cx - spriteW * 0.18f,
        spriteH * 0.68f + wingLift * 0.35f,
        cx - spriteW * 0.40f,
        spriteH * 0.72f + wingLift * 0.7f,
      )
      quadraticTo(
        cx - spriteW * 0.20f,
        spriteH * 0.60f + wingLift * 0.45f,
        cx,
        spineBottomY - spriteH * 0.06f,
      )
      close()
    }
  drawPath(path = leftShadow, color = IconPageShadow)
  drawPath(path = leftPagePath, color = IconOutline, style = outlineStroke)

  val rightPagePath =
    Path().apply {
      moveTo(cx, spineTopY)
      quadraticTo(
        cx + spriteW * 0.23f,
        spriteH * 0.38f + wingLift * 1.15f,
        cx + spriteW * 0.40f,
        spriteH * 0.72f + wingLift * 0.7f,
      )
      quadraticTo(
        cx + spriteW * 0.18f,
        spriteH * 0.68f + wingLift * 0.35f,
        cx,
        spineBottomY,
      )
      close()
    }
  drawPath(path = rightPagePath, color = IconPageWhite)
  val rightShadow =
    Path().apply {
      moveTo(cx, spineBottomY)
      quadraticTo(
        cx + spriteW * 0.18f,
        spriteH * 0.68f + wingLift * 0.35f,
        cx + spriteW * 0.40f,
        spriteH * 0.72f + wingLift * 0.7f,
      )
      quadraticTo(
        cx + spriteW * 0.20f,
        spriteH * 0.60f + wingLift * 0.45f,
        cx,
        spineBottomY - spriteH * 0.06f,
      )
      close()
    }
  drawPath(path = rightShadow, color = IconPageShadow)
  drawPath(path = rightPagePath, color = IconOutline, style = outlineStroke)

  // Center spine divider line
  drawLine(
    color = IconOutline,
    start = Offset(cx, spineTopY),
    end = Offset(cx, spineBottomY),
    strokeWidth = strokeW,
    cap = StrokeCap.Round,
  )

  // --- 3. Cute House Riding on Top of the Book ---
  val wallLeft = cx - spriteW * 0.16f
  val wallWidth = spriteW * 0.32f
  val wallTop = spriteH * 0.28f
  val wallBottom = spriteH * 0.56f
  val wallHeight = wallBottom - wallTop

  // House body (peach/cream with right-side shade)
  drawRoundRect(
    color = IconHouseWall,
    topLeft = Offset(wallLeft, wallTop),
    size = Size(wallWidth, wallHeight),
    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
  )
  drawRoundRect(
    color = IconHouseWallShade,
    topLeft = Offset(cx, wallTop),
    size = Size(wallWidth * 0.5f, wallHeight),
    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
  )
  drawRoundRect(
    color = IconOutline,
    topLeft = Offset(wallLeft, wallTop),
    size = Size(wallWidth, wallHeight),
    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
    style = outlineStroke,
  )

  // Crisp white door
  val doorW = wallWidth * 0.34f
  val doorH = wallHeight * 0.54f
  val doorLeft = cx - doorW / 2f
  val doorTop = wallBottom - doorH
  drawRoundRect(
    color = IconPageWhite,
    topLeft = Offset(doorLeft, doorTop),
    size = Size(doorW, doorH),
    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
  )
  drawRoundRect(
    color = IconOutline,
    topLeft = Offset(doorLeft, doorTop),
    size = Size(doorW, doorH),
    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
    style = outlineStroke,
  )

  // Coral-red pitched roof
  val roofPeakY = spriteH * 0.08f
  val roofBaseY = spriteH * 0.31f
  val roofHalfW = spriteW * 0.245f
  val roofPath =
    Path().apply {
      moveTo(cx, roofPeakY)
      quadraticTo(cx + roofHalfW * 0.14f, roofPeakY + spriteH * 0.02f, cx + roofHalfW, roofBaseY - spriteH * 0.03f)
      quadraticTo(cx + roofHalfW + spriteW * 0.025f, roofBaseY + spriteH * 0.015f, cx + roofHalfW - spriteW * 0.03f, roofBaseY + spriteH * 0.015f)
      lineTo(cx - roofHalfW + spriteW * 0.03f, roofBaseY + spriteH * 0.015f)
      quadraticTo(cx - roofHalfW - spriteW * 0.025f, roofBaseY + spriteH * 0.015f, cx - roofHalfW, roofBaseY - spriteH * 0.03f)
      quadraticTo(cx - roofHalfW * 0.14f, roofPeakY + spriteH * 0.02f, cx, roofPeakY)
      close()
    }
  drawPath(path = roofPath, color = IconHouseRoof)
  // Soft highlight along upper-left roof slope
  drawLine(
    color = IconHouseRoofHighlight,
    start = Offset(cx - spriteW * 0.03f, roofPeakY + spriteH * 0.055f),
    end = Offset(cx - roofHalfW * 0.72f, roofBaseY - spriteH * 0.045f),
    strokeWidth = 3.dp.toPx(),
    cap = StrokeCap.Round,
  )
  drawPath(path = roofPath, color = IconOutline, style = outlineStroke)
}
