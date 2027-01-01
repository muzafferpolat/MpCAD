package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.data.UserSettings
import com.paftacad.cadcore.CadUnit
import com.paftacad.renderergl.LodPreference

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
  settings: UserSettings,
  onUpdate: ((UserSettings) -> UserSettings) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val colors = MaterialTheme.colorScheme

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = colors.surface,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp)
        .navigationBarsPadding(),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Text(
        text = "Görüntüleyici Ayarları",
        style = MaterialTheme.typography.titleLarge,
        color = colors.onSurface,
      )

      SettingToggleRow(
        title = "Karanlık Çizim Modu",
        subtitle = "OpenGL ES sahnesi ve arayüz için düşük yorgunluklu obsidian tema",
        checked = settings.darkDraftingTheme,
        onCheckedChange = { checked -> onUpdate { it.copy(darkDraftingTheme = checked) } },
      )

      SettingToggleRow(
        title = "Varsayılan CAD Izgarası",
        subtitle = "DXF açıldığında dinamik metrik referans ızgarasını göster",
        checked = settings.showGridByDefault,
        onCheckedChange = { checked -> onUpdate { it.copy(showGridByDefault = checked) } },
      )

      SettingToggleRow(
        title = "Performans & LOD Göstergesi",
        subtitle = "Görünür nesne sayısı, eleme yüzdesi ve kare süresini göster",
        checked = settings.showTelemetryHud,
        onCheckedChange = { checked -> onUpdate { it.copy(showTelemetryHud = checked) } },
      )

      SettingToggleRow(
        title = "Düşük RAM PDF Koruması (RGB_565)",
        subtitle = "Tile önbelleğini sınırlar ve bellek kullanımını yarıya indirir",
        checked = settings.forceLowRamPdfMode,
        onCheckedChange = { checked -> onUpdate { it.copy(forceLowRamPdfMode = checked) } },
      )

      HorizontalDivider(color = colors.outlineVariant)

      Text(
        text = "LOD (Detay Seviyesi) Profili",
        style = MaterialTheme.typography.titleSmall,
        color = colors.onSurface,
      )
      Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        LodPreference.entries.forEach { pref ->
          FilterChip(
            selected = settings.lodPreference == pref,
            onClick = { onUpdate { it.copy(lodPreference = pref) } },
            label = { Text(pref.label, style = MaterialTheme.typography.labelMedium) },
          )
        }
      }

      Text(
        text = "Ölçüm Birimi",
        style = MaterialTheme.typography.titleSmall,
        color = colors.onSurface,
      )
      Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        listOf(CadUnit.METERS, CadUnit.CENTIMETERS, CadUnit.MILLIMETERS).forEach { unit ->
          FilterChip(
            selected = settings.displayUnit == unit,
            onClick = { onUpdate { it.copy(displayUnit = unit) } },
            label = { Text(unit.symbol, style = MaterialTheme.typography.labelMedium) },
          )
        }
      }

      HorizontalDivider(color = colors.outlineVariant)

      Text(
        text = "Modül & Lisans Mimarisi",
        style = MaterialTheme.typography.titleSmall,
        color = colors.primary,
      )
      Text(
        text = ":cad-core • :renderer-gl • :pdf-exporter • :pdf-viewer\nVarsayılan çekirdek GPL-3.0 bağımlılık içermez; DWG adaptörleri DwgReader arayüzü arkasında izoledir.",
        style = MaterialTheme.typography.bodyMedium,
        color = colors.onSurfaceVariant,
      )
      Spacer(Modifier.height(16.dp))
    }
  }
}

@Composable
private fun SettingToggleRow(
  title: String,
  subtitle: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
      Text(title, style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
      Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
    Switch(checked = checked, onCheckedChange = onCheckedChange)
  }
}
