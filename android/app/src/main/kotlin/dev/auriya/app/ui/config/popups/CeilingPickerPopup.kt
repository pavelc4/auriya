package dev.auriya.app.ui.config.popups

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Eco
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.auriya.app.R
import dev.auriya.app.ui.components.AuriyaDragHandle
import dev.auriya.app.ui.components.rememberExpandedSheetState
import dev.auriya.app.ui.config.components.BottomSheetHeader
import dev.auriya.app.ui.config.components.RichSelectionCard

private data class CeilingPresetOption(
    val key: String,
    val labelRes: Int,
    val subtitle: String,
    val description: String,
)

private val ceilingOptions =
    listOf(
        CeilingPresetOption(
            key = "low",
            labelRes = R.string.config_ceiling_low,
            subtitle = "Battery & Thermal Cap",
            description = "Caps peak CPU cluster frequencies while idle or below sustained gaming loads.",
        ),
        CeilingPresetOption(
            key = "balance",
            labelRes = R.string.config_ceiling_balance,
            subtitle = "Default Dynamic Envelope",
            description = "Leaves full hardware frequency headroom available without artificial upper caps.",
        ),
        CeilingPresetOption(
            key = "high",
            labelRes = R.string.config_ceiling_high,
            subtitle = "Unrestricted Peak Clocks",
            description = "Keeps CPU ceiling wide open for immediate peak frequency ramps.",
        ),
    )

@Composable
fun CeilingPickerPopup(
    selectedCeiling: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberExpandedSheetState()
    val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val activeLabel =
        when (selectedCeiling.lowercase()) {
            "low" -> stringResource(R.string.config_ceiling_low)
            "high" -> stringResource(R.string.config_ceiling_high)
            else -> stringResource(R.string.config_ceiling_balance)
        }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        dragHandle = { AuriyaDragHandle() },
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        LazyColumn(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 48.dp + navBottomPadding),
        ) {
            item(key = "ceiling_header", contentType = "sheet_header") {
                BottomSheetHeader(
                    title = stringResource(R.string.config_ceiling_default),
                    subtitle = "${stringResource(R.string.common_active)}: $activeLabel",
                )
            }

            items(
                count = ceilingOptions.size,
                key = { index -> ceilingOptions[index].key },
                contentType = { "ceiling_option" },
            ) { index ->
                val option = ceilingOptions[index]
                val isSelected = option.key.equals(selectedCeiling, ignoreCase = true)
                val icon =
                    when (option.key) {
                        "low" -> Icons.Outlined.Eco
                        "high" -> Icons.Outlined.Bolt
                        else -> Icons.Outlined.Tune
                    }

                RichSelectionCard(
                    title = stringResource(option.labelRes),
                    subtitle = option.subtitle,
                    description = option.description,
                    icon = icon,
                    selected = isSelected,
                    onClick = { onSelect(option.key) },
                )
            }
        }
    }
}
