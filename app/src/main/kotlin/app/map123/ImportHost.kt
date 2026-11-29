package app.map123

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.res.stringResource
import app.map123.core.io.imports.ImportedPoint
import app.map123.feature.map.MapCommands

private const val PREVIEW_ZOOM = 13.0

/** The CRS question, docked below the map, or null. */
@Composable
internal fun importPanel(imports: ImportController, state: ImportState, onPreview: (ImportedPoint?) -> Unit): (@Composable () -> Unit)? =
    if (state !is ImportState.NeedCrs) null else ({
        CrsPanel(state, imports.crsChoices, imports::preview, onPreview, imports::chooseCrs, imports::dismiss)
    })

/** Dialogs, messages and map effects of the import. */
@Composable
internal fun ImportHost(
    imports: ImportController,
    state: ImportState,
    projectName: String?,
    preview: ImportedPoint?,
    commands: MapCommands?,
    onMapNeeded: () -> Unit,
    message: (String) -> Unit,
) {
    val say by rememberUpdatedState(message)
    val mapNeeded by rememberUpdatedState(onMapNeeded)
    val busy by rememberUpdatedState(stringResource(R.string.import_busy))
    LaunchedEffect(imports) { imports.busy.collect { say(busy) } }

    val asking = state is ImportState.NeedCrs
    val mark = preview?.takeIf { asking }
    LaunchedEffect(mark, commands) {
        if (mark == null) commands?.hideMarker() else commands?.apply { showMarker(mark.lat, mark.lon); flyTo(mark.lat, mark.lon, PREVIEW_ZOOM) }
    }
    BackHandler(enabled = asking) { imports.dismiss() }

    val added = stringResource(R.string.msg_imported, (state as? ImportState.Done)?.name.orEmpty())
    LaunchedEffect(state) {
        if (state is ImportState.NeedCrs || state is ImportState.Done) mapNeeded()
        if (state is ImportState.Done) {
            state.bounds?.let { commands?.fitBounds(it) }
            if (state.warnings.isEmpty() && state.notes.isEmpty()) {
                say(added)
                imports.dismiss()
            }
        }
    }

    ImportDialogs(
        state, projectName,
        ImportActions(imports::addOverlay, imports::addToProject, imports::addRaster, imports::chooseColumns, { imports.back() }, { imports.dismiss() }),
    )
}
