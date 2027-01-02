package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.rounded.Architecture
import androidx.compose.material.icons.rounded.AutoAwesomeMosaic
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.RecentFileEntity
import com.example.ui.components.formatBytes
import com.example.ui.components.formatRelativeDate

@Composable
fun HomeScreen(
  recentFiles: List<RecentFileEntity>,
  onOpenFilePicker: () -> Unit,
  onGenerateSample20m: () -> Unit,
  onOpenRecent: (RecentFileEntity) -> Unit,
  onRemoveRecent: (String) -> Unit,
  onClearRecents: () -> Unit,
  onOpenSettings: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme

  Box(
    modifier = modifier
      .fillMaxSize()
      .background(colors.background),
  ) {
    LazyColumn(
      modifier = Modifier
        .fillMaxSize()
        .windowInsetsPadding(WindowInsets.safeDrawing)
        .widthIn(max = 720.dp)
        .align(Alignment.TopCenter),
      contentPadding = PaddingValues(bottom = 32.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      // Hero Blueprint Header
      item {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(Color(0xFF0B1118)),
        ) {
          Image(
            painter = painterResource(R.drawable.hero_blueprint_1798830913294),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
              .matchParentSize()
              .alpha(0.68f),
          )
          Box(
            modifier = Modifier
              .matchParentSize()
              .background(
                Brush.horizontalGradient(
                  colors = listOf(
                    Color(0xE80B1118),
                    Color(0xB80B1118),
                    Color(0x400B1118),
                  ),
                ),
              ),
          )
          Box(
            modifier = Modifier
              .matchParentSize()
              .background(
                Brush.verticalGradient(
                  colors = listOf(
                    Color(0x300B1118),
                    Color(0xE00B1118),
                  ),
                ),
              ),
          )

          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(20.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Surface(
                color = Color(0x3338BDF8),
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, Color(0x6638BDF8)),
              ) {
                Text(
                  text = "OPENGLES 2.0 • DWG & DXF MOTORU",
                  style = MaterialTheme.typography.labelSmall,
                  color = Color(0xFFBAE6FD),
                  modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
              }
              IconButton(
                onClick = onOpenSettings,
                modifier = Modifier.testTag("settings_button"),
              ) {
                Icon(
                  imageVector = Icons.Outlined.Settings,
                  contentDescription = "Ayarlar",
                  tint = Color(0xFFE6EDF5),
                )
              }
            }

            Spacer(Modifier.height(18.dp))

            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
              Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color(0xFF09161E),
                border = BorderStroke(1.dp, Color(0x6638BDF8)),
                modifier = Modifier.size(56.dp),
              ) {
                Image(
                  painter = painterResource(R.drawable.mpcad_logo_clean_1798831743606),
                  contentDescription = "MpCAD Logosu",
                  contentScale = ContentScale.Crop,
                  modifier = Modifier.fillMaxSize(),
                )
              }
              Column {
                Text(
                  text = stringResource(R.string.app_name),
                  style = MaterialTheme.typography.displaySmall,
                  color = Color.White,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                  text = stringResource(R.string.tagline),
                  style = MaterialTheme.typography.bodyLarge,
                  color = Color(0xFFC2D4E6),
                )
              }
            }
            Spacer(Modifier.height(20.dp))

            Button(
              onClick = onOpenFilePicker,
              modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("open_file_button"),
              shape = RoundedCornerShape(14.dp),
              colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF38BDF8),
                contentColor = Color(0xFF07111C),
              ),
            ) {
              Icon(
                imageVector = Icons.Rounded.FolderOpen,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
              )
              Spacer(Modifier.width(10.dp))
              Text(
                text = stringResource(R.string.open_file_cta),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
              )
            }
          }
        }
      }

      // Quick Action Card: Generate Real 20m Structural DXF File
      item {
        Surface(
          onClick = onGenerateSample20m,
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .testTag("generate_sample_card"),
          shape = RoundedCornerShape(18.dp),
          color = colors.surfaceContainer,
          border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.6f)),
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Box(
              modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.secondaryContainer),
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                imageVector = Icons.Rounded.Architecture,
                contentDescription = null,
                tint = colors.secondary,
                modifier = Modifier.size(24.dp),
              )
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = stringResource(R.string.open_sample_cta),
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
              )
              Spacer(Modifier.height(2.dp))
              Text(
                text = "20.0m × 2.4m mütemadi temel ve kiriş donatı paftasını gerçek DXF olarak üretip Streaming motorunda açar.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
              )
            }
            Icon(
              imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
              contentDescription = null,
              tint = colors.onSurfaceVariant,
            )
          }
        }
      }

      // Compact Engine Capability Pills
      item {
        LazyRow(
          contentPadding = PaddingValues(horizontal = 16.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          item { EnginePill(Icons.Rounded.Speed, "Quadtree + LOD") }
          item { EnginePill(Icons.Rounded.Layers, "Katman & Ölçüm") }
          item { EnginePill(Icons.Rounded.Memory, "RenderDocument") }
          item { EnginePill(Icons.Rounded.AutoAwesomeMosaic, "120 MB Önbellek") }
          item { EnginePill(Icons.Rounded.Architecture, "AC1021 Kısmi Yük") }
        }
      }

      // Recent Files Section Header
      item {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = stringResource(R.string.recent_files_title),
            style = MaterialTheme.typography.titleLarge,
            color = colors.onBackground,
          )
          if (recentFiles.isNotEmpty()) {
            TextButton(onClick = onClearRecents) {
              Text("Temizle")
            }
          }
        }
      }

      val cadRecents = recentFiles.filter {
        it.format.equals("DXF", ignoreCase = true) || it.format.equals("DWG", ignoreCase = true)
      }
      if (cadRecents.isEmpty()) {
        item {
          Surface(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp),
            shape = RoundedCornerShape(18.dp),
            color = colors.surfaceContainerLow,
            border = BorderStroke(1.dp, colors.outlineVariant),
          ) {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
            ) {
              Box(
                modifier = Modifier
                  .size(56.dp)
                  .clip(CircleShape)
                  .background(colors.surfaceContainer),
                contentAlignment = Alignment.Center,
              ) {
                Icon(
                  imageVector = Icons.Outlined.Description,
                  contentDescription = null,
                  tint = colors.primary,
                  modifier = Modifier.size(28.dp),
                )
              }
              Spacer(Modifier.height(12.dp))
              Text(
                text = stringResource(R.string.empty_recent_title),
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
              )
              Spacer(Modifier.height(6.dp))
              Text(
                text = stringResource(R.string.empty_recent_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
              )
            }
          }
        }
      } else {
        items(cadRecents, key = { it.uriString }) { entry ->
          RecentFileCard(
            entry = entry,
            onClick = { onOpenRecent(entry) },
            onDelete = { onRemoveRecent(entry.uriString) },
            modifier = Modifier.padding(horizontal = 16.dp),
          )
        }
      }

      item {
        Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
      }
    }
  }
}

@Composable
private fun EnginePill(icon: ImageVector, label: String) {
  val colors = MaterialTheme.colorScheme
  Surface(
    shape = RoundedCornerShape(999.dp),
    color = colors.surfaceContainerLow,
    border = BorderStroke(1.dp, colors.outlineVariant),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = colors.primary,
        modifier = Modifier.size(15.dp),
      )
      Spacer(Modifier.width(6.dp))
      Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = colors.onSurface,
      )
    }
  }
}

@Composable
private fun RecentFileCard(
  entry: RecentFileEntity,
  onClick: () -> Unit,
  onDelete: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val (badgeBg, badgeFg, formatIcon) = when (entry.format.uppercase()) {
    "PDF" -> Triple(Color(0x28F87171), Color(0xFFFCA5A5), Icons.Rounded.PictureAsPdf)
    "DWG" -> Triple(Color(0x28F59E0B), Color(0xFFFCD34D), Icons.Outlined.WarningAmber)
    else -> Triple(Color(0x2838BDF8), Color(0xFF7DD3FC), Icons.Rounded.Architecture)
  }

  Surface(
    onClick = onClick,
    modifier = modifier
      .fillMaxWidth()
      .testTag("recent_file_card"),
    shape = RoundedCornerShape(16.dp),
    color = colors.surfaceContainerLow,
    border = BorderStroke(1.dp, colors.outlineVariant),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        modifier = Modifier
          .size(46.dp)
          .clip(RoundedCornerShape(12.dp))
          .background(badgeBg),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = formatIcon,
          contentDescription = entry.format,
          tint = badgeFg,
          modifier = Modifier.size(22.dp),
        )
      }
      Spacer(Modifier.width(12.dp))
      Column(modifier = Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = entry.displayName,
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
          Spacer(Modifier.width(6.dp))
          Surface(
            color = badgeBg,
            shape = RoundedCornerShape(6.dp),
          ) {
            Text(
              text = entry.format,
              style = MaterialTheme.typography.labelSmall,
              color = badgeFg,
              fontWeight = FontWeight.Bold,
              modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
          }
        }
        Spacer(Modifier.height(3.dp))
        Text(
          text = "${entry.summaryText}  •  ${formatBytes(entry.fileSizeBytes)}",
          style = MaterialTheme.typography.bodyMedium,
          color = colors.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = formatRelativeDate(entry.lastOpenedAtMs),
          style = MaterialTheme.typography.labelSmall,
          color = colors.onSurfaceVariant.copy(alpha = 0.78f),
        )
      }
      IconButton(
        onClick = onDelete,
        modifier = Modifier.testTag("delete_recent_button"),
      ) {
        Icon(
          imageVector = Icons.Outlined.DeleteOutline,
          contentDescription = "Listeden kaldır",
          tint = colors.onSurfaceVariant,
        )
      }
    }
  }
}
