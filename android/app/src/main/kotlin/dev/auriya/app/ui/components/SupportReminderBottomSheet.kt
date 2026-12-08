package dev.auriya.app.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.auriya.app.R
import dev.auriya.app.ui.theme.AuriyaTheme
import dev.auriya.app.ui.theme.ExpTitleTypography
import dev.auriya.app.ui.theme.GoogleSansRounded

private val SheetTopShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
private val DonateTopRowShape = itemShapeFor(0, 2)
private val DonateBottomRowShape = itemShapeFor(1, 2)
private val DonateBadgeShape = RoundedCornerShape(14.dp)

private enum class SupportSheetPage {
    PROMPT,
    DONATE,
}

@Composable
fun SupportReminderBottomSheet(
    onSupportClicked: () -> Unit,
    onSnooze: () -> Unit,
    onDismissForever: () -> Unit,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
) {
    val context = LocalContext.current
    val motionScheme = MaterialTheme.motionScheme
    var page by remember { mutableStateOf(SupportSheetPage.PROMPT) }
    ModalBottomSheet(
        onDismissRequest = onSnooze,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        dragHandle = { AuriyaDragHandle() },
        shape = SheetTopShape,
    ) {
        AnimatedContent(
            targetState = page,
            transitionSpec = {
                fadeIn(animationSpec = motionScheme.defaultEffectsSpec())
                    .togetherWith(fadeOut(animationSpec = motionScheme.defaultEffectsSpec()))
            },
            label = "SupportSheetPageTransition",
        ) { currentPage ->
            when (currentPage) {
                SupportSheetPage.PROMPT ->
                    SupportPromptPage(
                        onDonateClick = { page = SupportSheetPage.DONATE },
                        onStarClick = {
                            openSupportUrl(context, GITHUB_REPO_URL)
                            onSupportClicked()
                        },
                        onSnooze = onSnooze,
                        onDismissForever = onDismissForever,
                    )

                SupportSheetPage.DONATE ->
                    SupportDonatePage(
                        onOpenUrl = { url ->
                            openSupportUrl(context, url)
                            onSupportClicked()
                        },
                        onBack = { page = SupportSheetPage.PROMPT },
                    )
            }
        }
    }
}

@Composable
private fun SupportPromptPage(
    onDonateClick: () -> Unit,
    onStarClick: () -> Unit,
    onSnooze: () -> Unit,
    onDismissForever: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(top = 8.dp, bottom = 20.dp),
    ) {
        ExpressiveTypoHeroCard(
            topKineticText = stringResource(R.string.hero_kinetic_support_top),
            bottomKineticText = stringResource(R.string.hero_kinetic_support_bottom),
            stageContainerColor = MaterialTheme.colorScheme.primaryContainer,
            stageContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Text(
                text = stringResource(R.string.support_prompt_title),
                style = ExpTitleTypography.displayMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.support_prompt_body),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = onDonateClick,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                modifier = Modifier.weight(1f).widthIn(min = 140.dp).heightIn(min = 50.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Favorite,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.support_action_donate),
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                )
            }

            FilledTonalButton(
                onClick = onStarClick,
                shape = MaterialTheme.shapes.large,
                colors = monetTonalButtonColors(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                modifier = Modifier.weight(1f).widthIn(min = 140.dp).heightIn(min = 50.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_github),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.support_action_star),
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        FilledTonalButton(
            onClick = onSnooze,
            shape = MaterialTheme.shapes.large,
            colors = monetTonalButtonColors(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(
                text = stringResource(R.string.support_prompt_not_now),
                fontFamily = GoogleSansRounded,
                fontWeight = FontWeight.Bold,
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        TextButton(
            onClick = onDismissForever,
            modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp),
        ) {
            Text(
                text = stringResource(R.string.support_prompt_never),
                fontFamily = GoogleSansRounded,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SupportDonatePage(
    onOpenUrl: (String) -> Unit,
    onBack: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(top = 8.dp, bottom = 24.dp),
    ) {
        ExpressiveTypoHeroCard(
            topKineticText = stringResource(R.string.hero_kinetic_donate_top),
            bottomKineticText = stringResource(R.string.hero_kinetic_donate_bottom),
            stageContainerColor =
                lerp(
                    MaterialTheme.colorScheme.primaryContainer,
                    MaterialTheme.colorScheme.secondaryContainer,
                    0.30f,
                ),
            stageContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Text(
                text = stringResource(R.string.support_donate_title),
                style = ExpTitleTypography.displayMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.support_donate_sub),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            SupportActionRow(
                title = stringResource(R.string.about_kofi_title),
                subtitle = stringResource(R.string.about_kofi_sub),
                shape = DonateTopRowShape,
                badgeShape = MaterialShapes.PixelCircle,
                badgeColor = MaterialTheme.colorScheme.primaryContainer,
                onClick = { onOpenUrl(KOFI_SUPPORT_URL) },
            ) {
                Icon(
                    imageVector = Icons.Filled.LocalCafe,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(24.dp),
                )
            }
            SupportActionRow(
                title = stringResource(R.string.about_sponsors_title),
                subtitle = stringResource(R.string.about_sponsors_sub),
                shape = DonateBottomRowShape,
                badgeShape = DonateBadgeShape,
                badgeColor =
                    lerp(
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.secondaryContainer,
                        0.40f,
                    ),
                onClick = { onOpenUrl(GITHUB_SPONSORS_URL) },
            ) {
                Icon(
                    imageVector = Icons.Filled.Favorite,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        FilledTonalButton(
            onClick = onBack,
            shape = MaterialTheme.shapes.large,
            colors = monetTonalButtonColors(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(
                text = stringResource(R.string.support_action_back),
                fontFamily = GoogleSansRounded,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

private fun openSupportUrl(
    context: Context,
    url: String,
) {
    runCatching {
        val intent =
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        context.startActivity(intent)
    }
}

@Preview(name = "Support light phone", widthDp = 360, heightDp = 800)
@Preview(name = "Support dark phone", widthDp = 360, heightDp = 800, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Support expanded", widthDp = 640, heightDp = 800)
@Preview(name = "Support large text", widthDp = 360, heightDp = 800, fontScale = 2f, locale = "in")
@Composable
private fun SupportPromptPagePreview() {
    AuriyaTheme {
        androidx.compose.material3.Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            SupportPromptPage(
                onDonateClick = {},
                onStarClick = {},
                onSnooze = {},
                onDismissForever = {},
            )
        }
    }
}
