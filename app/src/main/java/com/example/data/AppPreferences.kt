package com.example.data

import android.content.Context
import com.paftacad.cadcore.CadUnit
import com.paftacad.renderergl.LodPreference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class UserSettings(
  val darkDraftingTheme: Boolean = true,
  val showGridByDefault: Boolean = true,
  val showTelemetryHud: Boolean = true,
  val lodPreference: LodPreference = LodPreference.AUTO,
  val displayUnit: CadUnit = CadUnit.METERS,
  val forceLowRamPdfMode: Boolean = false,
)

class AppPreferences(context: Context) {
  private val prefs = context.getSharedPreferences("paftacad_prefs", Context.MODE_PRIVATE)

  private val _settings = MutableStateFlow(load())
  val settings: StateFlow<UserSettings> = _settings.asStateFlow()

  private fun load(): UserSettings {
    val lodName = prefs.getString("lod_pref", LodPreference.AUTO.name) ?: LodPreference.AUTO.name
    val unitName = prefs.getString("display_unit", CadUnit.METERS.name) ?: CadUnit.METERS.name
    return UserSettings(
      darkDraftingTheme = prefs.getBoolean("dark_theme", true),
      showGridByDefault = prefs.getBoolean("show_grid", true),
      showTelemetryHud = prefs.getBoolean("show_hud", true),
      lodPreference = runCatching { LodPreference.valueOf(lodName) }.getOrDefault(LodPreference.AUTO),
      displayUnit = runCatching { CadUnit.valueOf(unitName) }.getOrDefault(CadUnit.METERS),
      forceLowRamPdfMode = prefs.getBoolean("force_low_ram", false),
    )
  }

  fun update(transform: (UserSettings) -> UserSettings) {
    val next = transform(_settings.value)
    _settings.value = next
    prefs.edit()
      .putBoolean("dark_theme", next.darkDraftingTheme)
      .putBoolean("show_grid", next.showGridByDefault)
      .putBoolean("show_hud", next.showTelemetryHud)
      .putString("lod_pref", next.lodPreference.name)
      .putString("display_unit", next.displayUnit.name)
      .putBoolean("force_low_ram", next.forceLowRamPdfMode)
      .apply()
  }
}
