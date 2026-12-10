package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.game.AssetPackManifest
import com.example.game.GameUiState
import com.example.ui.theme.BanglaCrimson
import com.example.ui.theme.BanglaEmerald
import com.example.ui.theme.BanglaGold
import com.example.ui.theme.BanglaTeal
import com.example.ui.theme.HudBorder
import com.example.ui.theme.HudSurfaceDark
import com.example.ui.theme.HudTextSecondary
import java.util.Locale

/**
 * Mandatory first-launch download gate: shown until every required asset
 * pack (AssetPackManifest) is downloaded and installed. The game cannot
 * start before this completes; on error it offers a retry button.
 */
@Composable
fun AssetDownloadGate(
  state: GameUiState,
  onRetry: () -> Unit,
) {
  val totalMb = AssetPackManifest.totalSizeBytes / 1_000_000.0
  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(Brush.verticalGradient(listOf(BanglaTeal, BanglaGold))),
    contentAlignment = Alignment.Center,
  ) {
    Column(
      modifier = Modifier
        .widthIn(max = 520.dp)
        .fillMaxWidth()
        .padding(24.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
      Text(
        text = "JO LAND",
        style = MaterialTheme.typography.displaySmall,
        color = Color.White,
        fontWeight = FontWeight.Black,
      )
      Text(
        text = "রোদেলা বাংলাদেশের ওপেন ওয়ার্ল্ড",
        style = MaterialTheme.typography.titleMedium,
        color = Color.White,
        fontWeight = FontWeight.SemiBold,
      )

      Surface(
        shape = RoundedCornerShape(18.dp),
        color = HudSurfaceDark,
        border = BorderStroke(1.5.dp, BanglaGold.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(20.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(
              imageVector = Icons.Default.CloudDownload,
              contentDescription = null,
              tint = BanglaGold,
              modifier = Modifier.size(28.dp),
            )
            Text(
              text = "গেমের ডেটা ডাউনলোড",
              style = MaterialTheme.typography.titleLarge,
              color = Color.White,
              fontWeight = FontWeight.Bold,
            )
          }

          Text(
            text = "খেলা শুরু করার আগেই সব প্যাক ডাউনলোড করতে হবে। " +
              "মোট প্রায় ${String.format(Locale.US, "%.1f", totalMb)} MB — Wi-Fi ব্যবহারের পরামর্শ দিচ্ছি।",
            style = MaterialTheme.typography.bodyMedium,
            color = HudTextSecondary,
          )

          for (pack in AssetPackManifest.requiredPacks) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = pack.titleBn,
                  style = MaterialTheme.typography.bodyLarge,
                  color = Color.White,
                  fontWeight = FontWeight.SemiBold,
                )
                Text(
                  text = pack.descBn,
                  style = MaterialTheme.typography.labelMedium,
                  color = HudTextSecondary,
                )
              }
              Text(
                text = if (state.assetDownloadProgress >= 1f) "✓ সম্পন্ন" else String.format(Locale.US, "%.1f MB", pack.sizeBytes / 1_000_000.0),
                style = MaterialTheme.typography.labelLarge,
                color = BanglaGold,
                fontWeight = FontWeight.Bold,
              )
            }
          }

          LinearProgressIndicator(
            progress = { state.assetDownloadProgress },
            modifier = Modifier
              .fillMaxWidth()
              .height(8.dp),
            color = BanglaGold,
            trackColor = Color(0x33FFFFFF),
          )

          Text(
            text = state.assetDownloadStatus.ifBlank { "ডাউনলোডের জন্য অপেক্ষা করা হচ্ছে..." },
            style = MaterialTheme.typography.bodyMedium,
            color = HudTextSecondary,
          )

          if (state.assetDownloadError != null) {
            Text(
              text = state.assetDownloadError,
              style = MaterialTheme.typography.bodyMedium,
              color = BanglaCrimson,
              fontWeight = FontWeight.SemiBold,
            )
            Button(
              onClick = onRetry,
              colors = ButtonDefaults.buttonColors(containerColor = BanglaEmerald),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text(
                text = "আবার ডাউনলোড করুন",
                color = Color.White,
                fontWeight = FontWeight.Bold,
              )
            }
          }

          Text(
            text = "ডাউনলোড শেষ হলেই গেম শুরু হবে",
            style = MaterialTheme.typography.labelMedium,
            color = BanglaGold,
            fontWeight = FontWeight.Bold,
          )
        }
      }
    }
  }
}
