package dev.auriya.app.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.auriya.app.R
import dev.auriya.app.data.AppPrefs
import dev.auriya.app.data.update.OtaUpdateManager
import dev.auriya.app.ui.components.AuriyaLoadingIndicator
import dev.auriya.app.ui.components.GITHUB_REPO_URL
import dev.auriya.app.ui.components.SupportActionsGroup
import dev.auriya.app.ui.components.SupportReminderBottomSheet
import dev.auriya.app.ui.components.monetCardColor
import dev.auriya.app.ui.theme.GoogleSansRounded
import dev.auriya.app.ui.update.OtaUpdateBottomSheet
import dev.auriya.app.viewmodel.AboutViewModel

private const val OWNER_LOGIN = "Pavelc4"
private const val REPO_NAME = "Auriya"
private const val DOCS_URL = "https://auriya.pages.dev/"
private const val LICENSE_URL = "https://github.com/$OWNER_LOGIN/$REPO_NAME/blob/main/LICENSE"

@Composable
fun AboutScreen(
    onDismiss: () -> Unit,
    viewModel: AboutViewModel =
        androidx.lifecycle.viewmodel.compose
            .viewModel(),
) {
    val context = LocalContext.current
    val repoInfo by viewModel.repoInfo.collectAsStateWithLifecycle()
    val ownerInfo by viewModel.ownerInfo.collectAsStateWithLifecycle()
    val contributors by viewModel.contributors.collectAsStateWithLifecycle()
    val isLoadingInfo by viewModel.isLoading.collectAsStateWithLifecycle()
    val installedVersion =
        remember(context) {
            OtaUpdateManager.getInstance(context).readCleanInstalledVersion()
        }
    val appPrefs = remember(context) { AppPrefs.getInstance(context) }
    var showUpdateSheet by remember { mutableStateOf(false) }
    var showSupportSheet by remember { mutableStateOf(false) }

    if (showUpdateSheet) {
        OtaUpdateBottomSheet(
            onDismiss = { showUpdateSheet = false },
            forceCheck = true,
            onOpenSupport = { showSupportSheet = true },
        )
    }

    if (showSupportSheet) {
        SupportReminderBottomSheet(
            onSupportClicked = {
                appPrefs.dismissSupportPromptForever()
                showSupportSheet = false
            },
            onSnooze = { showSupportSheet = false },
            onDismissForever = {
                appPrefs.dismissSupportPromptForever()
                showSupportSheet = false
            },
        )
    }

    // Filter out repo owner and automated bot accounts
    val filteredContributors =
        remember(contributors) {
            contributors.filter { contributor ->
                val login = contributor.login.lowercase()
                login != OWNER_LOGIN.lowercase() &&
                    !login.endsWith("[bot]") &&
                    !login.contains("[bot]") &&
                    login != "github-actions" &&
                    login != "dependabot" &&
                    !login.contains("actions-user")
            }
        }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = 16.dp, end = 20.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledIconButton(
                onClick = onDismiss,
                shape = CircleShape,
                colors =
                    IconButtonDefaults.filledIconButtonColors(
                        containerColor = monetCardColor(tintRatio = 0.25f),
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    modifier = Modifier.size(20.dp),
                )
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.about_title),
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                    fontSize = 26.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.settings_about_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Surface(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(1f),
            shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
            color = lerp(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.colorScheme.primaryContainer, 0.08f),
        ) {
            LazyColumn(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(top = 16.dp, bottom = 80.dp),
            ) {
                item(key = "hero_card", contentType = "hero_card") {
                    AuriyaHeroCard(
                        installedVersion = installedVersion,
                        repoInfo = repoInfo,
                        isLoading = isLoadingInfo,
                        onCheckUpdates = { showUpdateSheet = true },
                    )
                }

                item(key = "project_header", contentType = "section_header") {
                    SectionHeader(
                        title = stringResource(R.string.about_project_section),
                        subtitle = stringResource(R.string.about_project_sub),
                    )
                }

                item(key = "project_group", contentType = "info_card") {
                    ProjectDocsGroup(
                        onLicenseClick = { openUrl(context, LICENSE_URL) },
                        onDocsClick = { openUrl(context, DOCS_URL) },
                        onSourceClick = { openUrl(context, GITHUB_REPO_URL) },
                    )
                }

                item(key = "maintainer_header", contentType = "section_header") {
                    SectionHeader(
                        title = stringResource(R.string.about_maintainer),
                        subtitle = stringResource(R.string.about_maintainer_sub),
                    )
                }

                item(key = "maintainer_card", contentType = "maintainer_card") {
                    MaintainerCard(
                        owner = ownerInfo,
                        isLoading = isLoadingInfo,
                        ownerFallbackLogin = OWNER_LOGIN,
                        onCardClick = { openUrl(context, ownerInfo.htmlUrl) },
                    )
                }

                item(key = "support_header", contentType = "section_header") {
                    SectionHeader(
                        title = stringResource(R.string.about_support),
                        subtitle = stringResource(R.string.about_support_sub),
                    )
                }

                item(key = "support_card", contentType = "support_actions") {
                    SupportActionsGroup(
                        onOpenUrl = { url -> openUrl(context, url) },
                    )
                }

                item(key = "spotlight_header", contentType = "section_header") {
                    SectionHeader(
                        title = stringResource(R.string.about_sec_contributors),
                        subtitle = stringResource(R.string.about_contributors_sub),
                    )
                }

                when {
                    isLoadingInfo -> {
                        item(key = "contributors_loading", contentType = "contributors_loading") {
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = monetCardColor(tintRatio = 0.16f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 20.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    AuriyaLoadingIndicator(size = 20.dp)
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = stringResource(R.string.about_fetching_contributors),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = GoogleSansRounded,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                    filteredContributors.isEmpty() -> {
                        item(key = "contributors_empty", contentType = "contributors_empty") {
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = monetCardColor(tintRatio = 0.16f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = stringResource(R.string.about_no_contributors),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(16.dp),
                                )
                            }
                        }
                    }
                    else -> {
                        item(key = "contributors_list", contentType = "contributors_list") {
                            ContributorsBlock(
                                contributors = filteredContributors,
                                onContributorClick = { url -> openUrl(context, url) },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun openUrl(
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
