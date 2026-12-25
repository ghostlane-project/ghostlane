package org.olcbox.app.desktop

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.backhandler.BackHandler

/**
 * Escape closes what the window drew over a page. The pages answer Escape
 * themselves, and one under an overlay must not take the press meant for it.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun CloseOnBack(onClose: () -> Unit) = BackHandler(onBack = onClose)
