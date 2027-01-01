package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.components.formatBytes
import com.paftacad.cadcore.DwgInspectionResult
import com.paftacad.cadcore.DwgReaderRegistry

@Composable
fun DwgWarningScreen(
  inspection: DwgInspectionResult.UnsupportedFormat,
  onBack: () -> Unit,
  onOpenConvertedDxfOrPdf: () -> Unit,
  onShareToExternalConverter: (String) -> Unit,
) {
  BackHandler(onBack = onBack)
  val colors = MaterialTheme.colorScheme

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(colors.background)
      .windowInsetsPadding(WindowInsets.safeDrawing),
  ) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .widthIn(max = 680.dp)
        .align(Alignment.TopCenter)
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
      ) {
        IconButton(onClick = onBack, modifier = Modifier.testTag("dwg_back_button")) {
          Icon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
            contentDescription = "Geri",
            tint = colors.onBackground,
          )
        }
        Spacer(Modifier.width(4.dp))
        Text(
          text = "DWG Uyumluluk Raporu",
          style = MaterialTheme.typography.titleLarge,
          color = colors.onBackground,
        )
      }

      // Honest Warning Header Card
      Surface(
        shape = RoundedCornerShape(20.dp),
        color = colors.secondaryContainer,
        border = BorderStroke(1.dp, colors.secondary.copy(alpha = 0.45f)),
      ) {
        Row(
          modifier = Modifier.padding(18.dp),
          verticalAlignment = Alignment.Top,
        ) {
          Box(
            modifier = Modifier
              .size(44.dp)
              .clip(CircleShape)
              .background(colors.secondary.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = Icons.Outlined.WarningAmber,
              contentDescription = null,
              tint = colors.secondary,
              modifier = Modifier.size(24.dp),
            )
          }
          Spacer(Modifier.width(14.dp))
          Column {
            Text(
              text = "Doğrudan DWG Geometrisi Desteklenmiyor",
              style = MaterialTheme.typography.titleMedium,
              color = colors.onSecondaryContainer,
              fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
              text = inspection.reason,
              style = MaterialTheme.typography.bodyMedium,
              color = colors.onSecondaryContainer.copy(alpha = 0.9f),
            )
          }
        }
      }

      // Parsed Real Binary Header Telemetry
      Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.outlineVariant),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text = "Okunan İkili Başlık (Magic Header)",
            style = MaterialTheme.typography.titleSmall,
            color = colors.primary,
          )
          MetaRow("Dosya", inspection.fileName)
          MetaRow("Sürüm Kodu", "${inspection.rawHeaderCode} (${inspection.version.releaseLabel})")
          MetaRow("Boyut", formatBytes(inspection.fileSizeBytes))
          MetaRow("İlk 16 Bayt (Hex)", inspection.headerHexPreview)
          MetaRow("Aktif Adaptör", DwgReaderRegistry.activeReader().adapterName)
        }
      }

      // Primary actions
      Button(
        onClick = onOpenConvertedDxfOrPdf,
        modifier = Modifier
          .fillMaxWidth()
          .height(52.dp)
          .testTag("open_converted_dxf_pdf_button"),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
      ) {
        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text("Dönüştürülmüş DXF / PDF ile Aç", style = MaterialTheme.typography.labelLarge)
      }

      OutlinedButton(
        onClick = { onShareToExternalConverter(inspection.sourceUri) },
        modifier = Modifier
          .fillMaxWidth()
          .height(48.dp)
          .testTag("share_dwg_external_button"),
        shape = RoundedCornerShape(14.dp),
      ) {
        Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Harici Dönüştürücüye Gönder")
      }

      // Recommendations Card
      Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.outlineVariant),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              imageVector = Icons.Outlined.Info,
              contentDescription = null,
              tint = colors.primary,
              modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
              text = "Önerilen Dönüşüm Akışı",
              style = MaterialTheme.typography.titleSmall,
              color = colors.onSurface,
            )
          }
          inspection.recommendedActions.forEachIndexed { idx, tip ->
            Row(verticalAlignment = Alignment.Top) {
              Text(
                text = "${idx + 1}.",
                style = MaterialTheme.typography.labelMedium,
                color = colors.primary,
                modifier = Modifier.width(20.dp),
              )
              Text(
                text = tip,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
              )
            }
          }
        }
      }

      // License Transparency Card
      Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.outlineVariant),
      ) {
        Row(
          modifier = Modifier.padding(16.dp),
          verticalAlignment = Alignment.Top,
        ) {
          Icon(
            imageVector = Icons.Outlined.VerifiedUser,
            contentDescription = null,
            tint = colors.tertiary,
            modifier = Modifier.size(20.dp),
          )
          Spacer(Modifier.width(12.dp))
          Column {
            Text(
              text = "Modüler Lisans Sınırı (GPL-Free)",
              style = MaterialTheme.typography.titleSmall,
              color = colors.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
              text = inspection.licenseNote,
              style = MaterialTheme.typography.bodyMedium,
              color = colors.onSurfaceVariant,
            )
          }
        }
      }
      Spacer(Modifier.height(16.dp))
    }
  }
}

@Composable
private fun MetaRow(label: String, value: String) {
  val colors = MaterialTheme.colorScheme
  Column {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = colors.onSurfaceVariant,
    )
    Text(
      text = value,
      style = MaterialTheme.typography.labelMedium,
      color = colors.onSurface,
    )
  }
}
