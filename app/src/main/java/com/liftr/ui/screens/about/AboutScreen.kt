package com.liftr.ui.screens.about

import android.content.Intent
import android.net.Uri
import androidx.annotation.RawRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.runtime.collectAsState
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.material3.TextButton
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import com.liftr.BuildConfig
import com.liftr.R
import com.liftr.ui.theme.Spacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Version, licence, source address, privacy policy and third-party licences.
 *
 * The long texts are copies of the repository-root files (`PRIVACY.md`, `NOTICE`,
 * `LICENSE`, the files in `LICENSES`) kept in `res/raw`; `AboutDocumentsTest` fails when a copy drifts.
 * The app has no network permission, so the source address opens in the user's browser through
 * an intent; with no browser the address stays on screen as selectable text.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(onNavigateBack: () -> Unit, viewModel: AboutViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val sourceUrl = stringResource(R.string.about_source_url)
    var browserMissing by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.about_title)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.about_back)
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineMedium
            )
            Text(
                text = stringResource(R.string.about_version, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.bodyMedium
            )

            Heading(R.string.about_license_title)
            Text(
                text = stringResource(R.string.about_license_summary),
                style = MaterialTheme.typography.bodyMedium
            )

            Heading(R.string.about_source_title)
            SelectionContainer {
                Text(text = sourceUrl, style = MaterialTheme.typography.bodyMedium)
            }
            OutlinedButton(
                onClick = {
                    browserMissing = runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(sourceUrl)))
                    }.isFailure
                }
            ) {
                Text(stringResource(R.string.about_source_open))
            }
            if (browserMissing) {
                Text(
                    text = stringResource(R.string.about_source_no_browser),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            CrashLogSection(viewModel)

            TextSection(R.string.about_privacy_title, R.raw.privacy_policy, startExpanded = true)
            TextSection(R.string.about_notices_title, R.raw.notice)
            TextSection(R.string.about_agpl_title, R.raw.license_agpl_3_0)
            TextSection(R.string.about_apache_title, R.raw.license_apache_2_0)
            TextSection(R.string.about_bsd_3_title, R.raw.license_bsd_3_clause)
            TextSection(R.string.about_bsd_2_title, R.raw.license_bsd_2_clause)
            TextSection(R.string.about_mit_title, R.raw.license_mit)
        }
    }
}

@Composable
private fun Heading(titleRes: Int) {
    Text(
        text = stringResource(titleRes),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(top = Spacing.md)
    )
}

/**
 * A titled section that composes its text only while expanded, so the long licence texts cost
 * nothing on the first frame. The expanded state survives rotation and process death.
 */
@Composable
private fun TextSection(@StringRes titleRes: Int, @RawRes resId: Int, startExpanded: Boolean = false) {
    var expanded by rememberSaveable(resId) { mutableStateOf(startExpanded) }
    val title = stringResource(titleRes)
    val stateText = stringResource(if (expanded) R.string.about_section_expanded else R.string.about_section_collapsed)
    val actionText = stringResource(if (expanded) R.string.about_section_collapse else R.string.about_section_expand)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = Spacing.md)
            .clickable(onClickLabel = actionText) { expanded = !expanded }
            .semantics { stateDescription = stateText },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f)
        )
        Icon(
            imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
            contentDescription = null
        )
    }
    if (expanded) RawText(resId)
}

/** A bundled text file shown as plain, selectable text; it is read off the main thread. */
@Composable
private fun RawText(@RawRes resId: Int) {
    val resources = LocalContext.current.resources
    val unavailable = stringResource(R.string.about_text_unavailable)
    val text by produceState(initialValue = "", resId) {
        value = withContext(Dispatchers.IO) {
            runCatching { resources.openRawResource(resId).bufferedReader().use { it.readText() } }
                .getOrDefault(unavailable)
        }
    }
    SelectionContainer {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace
        )
    }
}

/** Entries of the local crash log, with the share and clear actions; the share row says so when empty. */
@Composable
private fun CrashLogSection(viewModel: AboutViewModel) {
    val count by viewModel.entryCount.collectAsState()
    val shareFailed by viewModel.shareFailed.collectAsState()
    val chooserTitle = stringResource(R.string.crash_share_chooser)

    Heading(R.string.crash_title)
    Text(text = stringResource(R.string.crash_description), style = MaterialTheme.typography.bodySmall)
    Text(
        text = if (count == 0) {
            stringResource(R.string.crash_none)
        } else {
            pluralStringResource(R.plurals.crash_entries, count, count)
        },
        style = MaterialTheme.typography.bodyMedium
    )
    OutlinedButton(onClick = { viewModel.share(chooserTitle) }, enabled = count > 0) {
        Text(stringResource(R.string.crash_share))
    }
    if (shareFailed) {
        Text(
            text = stringResource(R.string.crash_share_failed),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
    }
    if (count > 0) {
        TextButton(onClick = viewModel::clear) { Text(stringResource(R.string.crash_clear)) }
    }
    if (viewModel.nativeCrashAllowed) {
        TextButton(onClick = viewModel::forceNativeCrash) { Text(stringResource(R.string.crash_force_native)) }
    }
}
