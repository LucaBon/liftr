package com.liftr.ui.screens.workout

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.liftr.R
import com.liftr.domain.model.AggregateFormIssue
import com.liftr.domain.model.Severity
import com.liftr.ui.common.displayMessage
import com.liftr.ui.common.displaySuggestion
import com.liftr.ui.theme.Spacing

/** The form issues of the set, each with what to do about it. Nothing when there are none. */
@Composable
fun FormIssuesSection(issues: List<AggregateFormIssue>, modifier: Modifier = Modifier) {
    if (issues.isEmpty()) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Text(
            text = stringResource(R.string.set_summary_form_issues),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        issues.forEach { FormIssueRow(it) }
    }
}

@Composable
private fun FormIssueRow(aggregate: AggregateFormIssue) {
    val icon = when (aggregate.issue.severity) {
        Severity.CRITICAL -> "\u26A0\uFE0F"
        Severity.WARNING -> "\u26A0"
        Severity.INFO -> "\u2139"
    }
    Column {
        Text(
            text = "$icon " + pluralStringResource(
                R.plurals.set_summary_issue_reps,
                aggregate.repNumbers.size,
                aggregate.issue.displayMessage(),
                aggregate.repNumbers.joinToString(", ")
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        // Plain readings, such as a chest pause, have nothing to correct.
        val suggestion = aggregate.issue.displaySuggestion()
        if (suggestion.isNotBlank()) {
            Text(
                text = stringResource(R.string.set_summary_issue_tip, suggestion),
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}
