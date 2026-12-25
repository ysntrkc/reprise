package com.reprise.app.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/**
 * The app's modal bottom sheet; use it instead of [ModalBottomSheet].
 *
 * Material pads a sheet's content for the part of the status bar the sheet is under, so the padding
 * follows the sheet's position. A sheet almost as tall as the screen that is flung up slips under the
 * bar, grows by that padding, and gets a new resting place, which moves it again: it bounces until it
 * is touched. Here the status bar bounds the sheet from outside and the content is padded for the
 * bottom only, so the sheet's height never depends on where it is.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RepriseBottomSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    sheetGesturesEnabled: Boolean = true,
    containerColor: Color = BottomSheetDefaults.ContainerColor,
    properties: ModalBottomSheetProperties = ModalBottomSheetProperties(),
    content: @Composable ColumnScope.() -> Unit,
) = ModalBottomSheet(
    onDismissRequest = onDismissRequest,
    modifier = Modifier.statusBarsPadding(),
    sheetState = sheetState,
    sheetGesturesEnabled = sheetGesturesEnabled,
    containerColor = containerColor,
    contentWindowInsets = { WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom) },
    properties = properties,
    content = content,
)
