package app.map123

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.map123.core.designsystem.R as DR

/** Full licence texts under assets/licenses, in the order shown. */
internal val LICENSE_FILES = listOf(
    "NOTICE.txt", "GPL-3.0.txt", "Apache-2.0.txt", "MIT.txt", "BSD-2-Clause-MapLibre.txt",
    "OFL-AtkinsonHyperlegibleNext.txt", "OFL-AtkinsonHyperlegibleMono.txt",
)

/** A library or data set shipped in the app: what it does here, its licence and its owners. */
internal data class Credit(val name: String, @StringRes val use: Int, val license: String, val owners: String)

/** Everything in the app's runtime classpath (gradle :app:dependencies) worth naming, plus fonts and data. */
internal val LIBRARIES = listOf(
    Credit("MapLibre Native", R.string.lib_maplibre, "BSD 2-Clause", "© 2021 MapLibre contributors, © 2018–2021 MapTiler.com, © 2014–2020 Mapbox"),
    Credit("Jetpack Compose, Material 3, AndroidX", R.string.lib_androidx, "Apache 2.0", "© The Android Open Source Project"),
    Credit("CameraX, ExifInterface", R.string.lib_camerax, "Apache 2.0", "© The Android Open Source Project"),
    Credit("Kotlin, kotlinx.coroutines", R.string.lib_kotlin, "Apache 2.0", "© JetBrains s.r.o. and Kotlin contributors"),
    Credit("OkHttp, Okio", R.string.lib_okhttp, "Apache 2.0", "© Square, Inc."),
    Credit("Gson, Guava ListenableFuture", R.string.lib_gson, "Apache 2.0", "© Google LLC"),
    Credit("Timber", R.string.lib_timber, "Apache 2.0", "© Jake Wharton"),
    Credit("usb-serial-for-android", R.string.lib_usb, "MIT", "© 2011–2013 Google Inc., © 2013 Mike Wakerly"),
    Credit("GeographicLib", R.string.lib_geographiclib, "MIT", "© Charles Karney"),
    Credit("SwMapsLib", R.string.lib_swmapslib, "BSD 3-Clause", "© 2021 Avinab Malla"),
)

internal val FONTS_AND_DATA = listOf(
    Credit("Atkinson Hyperlegible Next, Mono", R.string.lib_fonts, "SIL OFL 1.1", "© 2020–2024 The Atkinson Hyperlegible Next Project Authors"),
    Credit("EGM96", R.string.lib_egm96, "Public domain", "NGA, U.S. National Geospatial-Intelligence Agency"),
    Credit("OpenStreetMap", R.string.lib_osm, "ODbL", "© OpenStreetMap contributors"),
)

private fun Context.license(name: String): String = runCatching { assets.open("licenses/$name").use { it.readBytes().decodeToString() } }.getOrDefault("")

/** Version, developer, copyright and every licence the app carries. */
@Composable
fun LicensesDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClose) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_close)) }
                    Text(stringResource(R.string.about_title), style = MaterialTheme.typography.titleLarge)
                }
                HorizontalDivider()
                LazyColumn(Modifier.fillMaxSize().testTag("licenses"), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    item { Identity() }
                    item { SectionTitle(R.string.about_libraries) }
                    items(LIBRARIES) { CreditRow(it) }
                    item { SectionTitle(R.string.about_fonts_data) }
                    items(FONTS_AND_DATA) { CreditRow(it) }
                    item { SectionTitle(R.string.about_texts) }
                    LICENSE_FILES.forEach { file ->
                        item(key = file) {
                            val expanded = open == file
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { open = if (expanded) null else file }.testTag("license_$file"),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(file.removeSuffix(".txt"), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                            }
                        }
                        if (open == file) {
                            // Paragraphs, because one Text with the whole GPL is too tall to draw.
                            items(context.license(file).replace("\r\n", "\n").split("\n\n").filter(String::isNotBlank)) {
                                Text(it.trim(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        item { HorizontalDivider() }
                    }
                }
            }
        }
    }
}

@Composable
private fun Identity() {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(56.dp).background(Color(0xFF4A1F5E), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                Icon(painterResource(DR.drawable.ic_123map_mark), null, Modifier.size(38.dp), tint = Color.White)
            }
            Column {
                Text("123Map", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.about_version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.about_tagline), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        OutlinedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Fact(R.string.about_developer, "Jokopal")
                Fact(R.string.about_copyright, "© 2026 123Map")
                Fact(R.string.about_license, stringResource(R.string.about_license_value))
            }
        }
        Text(stringResource(R.string.about_open_source), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Fact(@StringRes label: Int, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(label), Modifier.width(96.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun SectionTitle(@StringRes text: Int) {
    Text(
        stringResource(text), Modifier.padding(top = 20.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun CreditRow(c: Credit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(c.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                c.license, Modifier.border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelSmall,
            )
        }
        Text(stringResource(c.use), style = MaterialTheme.typography.bodySmall)
        Text(c.owners, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

/** Shows exactly what would be shared. */
@Composable
fun CrashDialog(report: String, onShare: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.crash_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.crash_text))
                Text(report, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onShare, Modifier.testTag("crash_share")) { Text(stringResource(R.string.crash_share)) } },
        dismissButton = { TextButton(onDelete, Modifier.testTag("crash_delete")) { Text(stringResource(R.string.crash_delete)) } },
    )
}
