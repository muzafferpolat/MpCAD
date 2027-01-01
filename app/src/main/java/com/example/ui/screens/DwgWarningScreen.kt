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
import com.paftacad.cadcore.DefaultDwgInspector
import com.paftacad.cadcore.DwgErrorCode
import com.paftacad.cadcore.DwgNativeBridge
import com.paftacad.cadcore.DwgParseResult

@Composable
fun DwgWarningScreen(
  parseResult: DwgParseResult,
  onBack: () -> Unit,
  onOpenConvertedDxfOrPdf: () -> Unit,
  onShareToExternalConverter: (String, String) -> Unit,
) {
  BackHandler(onBack = onBack)
  val colors = MaterialTheme.colorScheme

  val fileName: String
  val sourceUri: String
  val versionText: String
  val rawHeaderCode: String
  val hexPreview: String
  val fileSizeBytes: Long
  val errorCode: DwgErrorCode
  val headerTitle: String
  val reason: String
  val adapterName: String
  val licenseNote: String
  val recommendedActions: List<String>

  when (parseResult) {
    is DwgParseResult.UnsupportedOrFailed -> {
      fileName = parseResult.fileName
      sourceUri = parseResult.sourceUri
      rawHeaderCode = parseResult.rawHeaderCode
      versionText = "${parseResult.rawHeaderCode} (${parseResult.version.releaseLabel})"
      hexPreview = parseResult.headerHexPreview
      fileSizeBytes = parseResult.fileSizeBytes
      errorCode = parseResult.errorCode
      headerTitle = when (parseResult.errorCode) {
        DwgErrorCode.UNSUPPORTED_VERSION -> "DWG Sürümü Desteklenmiyor"
        DwgErrorCode.NATIVE_LIBRARY_DISABLED -> "Native LibreDWG Etkin Değil"
        else -> "Doğrudan DWG Okunamadı"
      }
      reason = parseResult.reason
      adapterName = parseResult.adapterName
      licenseNote = parseResult.licenseNote
      recommendedActions = parseResult.recommendedActions
    }
    is DwgParseResult.FileTooLarge -> {
      fileName = parseResult.fileName
      sourceUri = parseResult.sourceUri
      rawHeaderCode = parseResult.rawHeaderCode
      versionText = "${parseResult.rawHeaderCode} (${parseResult.version.releaseLabel})"
      hexPreview = parseResult.headerHexPreview
      fileSizeBytes = parseResult.fileSizeBytes
      errorCode = DwgErrorCode.FILE_TOO_LARGE
      headerTitle = "DWG Dosyası Çok Büyük (${formatBytes(parseResult.maxSupportedBytes)} Üstü)"
      reason = parseResult.reason
      adapterName = parseResult.adapterName
      licenseNote = DefaultDwgInspector.LICENSE_NOTE
      recommendedActions = parseResult.recommendedActions
    }
    is DwgParseResult.Corrupted -> {
      fileName = parseResult.fileName
      sourceUri = ""
      rawHeaderCode = "—"
      versionText = "Geçersiz / Bozuk Başlık"
      hexPreview = "—"
      fileSizeBytes = 0L
      errorCode = parseResult.errorCode
      headerTitle = "DWG Başlığı Okunamadı"
      reason = parseResult.reason
      adapterName = "MpCAD DWG Köprüsü"
      licenseNote = DefaultDwgInspector.LICENSE_NOTE
      recommendedActions = DefaultDwgInspector.DEFAULT_RECOMMENDATIONS
    }
    is DwgParseResult.Success -> return
  }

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
              text = headerTitle,
              style = MaterialTheme.typography.titleMedium,
              color = colors.onSecondaryContainer,
              fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
              text = reason,
              style = MaterialTheme.typography.bodyMedium,
              color = colors.onSecondaryContainer.copy(alpha = 0.9f),
            )
            Spacer(Modifier.height(8.dp))
            Surface(
              shape = RoundedCornerShape(8.dp),
              color = colors.secondary.copy(alpha = 0.2f),
            ) {
              Text(
                text = "HATA KODU: ${errorCode.name} (${errorCode.nativeCode})",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSecondaryContainer,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
              )
            }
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
            text = "DWG Okuyucu & Başlık Telemetrisi",
            style = MaterialTheme.typography.titleSmall,
            color = colors.primary,
          )
          MetaRow("Dosya", fileName)
          MetaRow("Sürüm Kodu", versionText)
          if (fileSizeBytes > 0L) MetaRow("Boyut", formatBytes(fileSizeBytes))
          if (rawHeaderCode != "—") MetaRow("İlk 16 Bayt (Hex)", hexPreview)
          MetaRow("Aktif Adaptör", adapterName)
          MetaRow("Native JNI Köprüsü", DwgNativeBridge.backendVersion())
        }
      }

      // Primary actions preserved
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

      if (sourceUri.isNotBlank()) {
        OutlinedButton(
          onClick = { onShareToExternalConverter(sourceUri, fileName) },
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
          recommendedActions.forEachIndexed { idx, tip ->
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
              text = "İzole LibreDWG JNI Mimarisi",
              style = MaterialTheme.typography.titleSmall,
              color = colors.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
              text = licenseNote,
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
