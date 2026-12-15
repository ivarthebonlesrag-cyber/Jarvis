package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.TaskStepEntity
import com.example.ui.FriendlyTextFormatter
import com.example.ui.theme.LocalKaldaColors

object KaldaRoutes {
  const val HOME = "home"
  const val ASSISTANT = "assistant"
  const val MARKETPLACE = "marketplace"
  const val HISTORY = "history"
  const val SETTINGS = "settings"
  const val PERMISSIONS = "permissions"
  const val OVERLAY_SETTINGS = "overlay_settings"
  const val CODEBASE_EXPLORER = "codebase_explorer"
}

@Composable
fun KaldaSectionCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
  Card(
      modifier = modifier.fillMaxWidth(),
      shape = MaterialTheme.shapes.large,
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
      border = BorderStroke(1.dp, LocalKaldaColors.current.subtleBorder),
      elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
  ) {
    Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
  }
}

@Composable
fun StatusDotText(
    label: String,
    active: Boolean,
    activeText: String = "Active",
    inactiveText: String = "Inactive",
    modifier: Modifier = Modifier,
) {
  val semantic = LocalKaldaColors.current
  val dotColor: Color = if (active) semantic.success else semantic.warning
  val statusLabel = if (active) activeText else inactiveText
  Row(
      modifier = modifier,
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Box(
        modifier = Modifier.size(8.dp).clip(CircleShape).background(dotColor),
    )
    Text(
        text = "$label · $statusLabel",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
fun ActionStepList(
    steps: List<TaskStepEntity>,
    modifier: Modifier = Modifier,
) {
  val semantic = LocalKaldaColors.current
  Column(
      modifier = modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    steps.forEach { step ->
      val (icon, tint) =
          when (step.status.uppercase()) {
            "SUCCESS", "COMPLETED" -> Icons.Outlined.CheckCircle to semantic.success
            "FAILED", "CANCELLED" -> Icons.Outlined.ErrorOutline to semantic.error
            else -> Icons.Outlined.Schedule to MaterialTheme.colorScheme.primary
          }
      val durationLabel = FriendlyTextFormatter.formatDuration(step.latencyMs)
      Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
            imageVector = icon,
            contentDescription = step.status.lowercase(),
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = FriendlyTextFormatter.formatStepTitle(step),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (durationLabel.isNotEmpty()) {
          Text(
              text = durationLabel,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}

@Composable
fun KaldaEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
) {
  Column(
      modifier = modifier.fillMaxWidth().padding(vertical = 32.dp, horizontal = 16.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
  ) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(36.dp),
    )
    Spacer(modifier = Modifier.height(16.dp))
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
    )
    Spacer(modifier = Modifier.height(8.dp))
    Text(
        text = subtitle,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}
