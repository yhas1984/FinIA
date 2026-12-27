package com.gastos.di

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText

// Material hides the icon's semantics when the tab already exposes a visible label.
internal fun navigationTab(title: String, compact: String = title): SemanticsMatcher =
    SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and
        (hasText(title) or hasText(compact) or hasContentDescription(title))
