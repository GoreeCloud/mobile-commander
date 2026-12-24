package com.goreecloud.mobilecommander

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.goreecloud.mobilecommander.core.DiagnosticPolicy.Capability

/** Nothing is read until the owner ticks a detail and taps the one button. */
@Composable
internal fun InspectScreen(selected: Set<Capability>, select: (Capability, Boolean) -> Unit, notice: String?,
                           tip: Boolean, hideTip: () -> Unit, read: () -> Unit, openFile: () -> Unit) = Page {
    PageTitle(stringResource(R.string.inspect_title), stringResource(R.string.inspect_detail))
    Body {
        Capability.values().forEachIndexed { n, capability ->
            if (n > 0) Rule()
            CheckRow(detailIcon(capability), stringResource(remoteLabel(capability)), capability in selected) { select(capability, it) }
        }
        MainButton(if (selected.isEmpty()) stringResource(R.string.inspect_choose)
            else pluralStringResource(R.plurals.inspect_read, selected.size, selected.size),
            Modifier.padding(top = 16.dp), selected.isNotEmpty(), read)
        if (notice != null) Note(notice, Modifier.padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite })
        if (tip) Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Note(stringResource(R.string.tip_inspect), Modifier.weight(1f))
            TextButton(hideTip, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.tip_dismiss)) }
        }
        Group(stringResource(R.string.file_group), top = 28)
        LinkRow(Icons.file, stringResource(R.string.file_open), onClick = openFile)
    }
}

/** Readings for one short session. They exist only in memory and only while this is shown. */
@Composable
internal fun ResultsScreen(results: Map<Capability, Reading>, seconds: Int, clear: () -> Unit, again: () -> Unit) = Page {
    StatusIcons(Good.ground)
    Box(Modifier.fillMaxWidth().background(Good.ground)) {
        Row(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).statusBarsPadding()
            .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 22.dp).fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.results_clear_in), color = Good.soft, style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() })
                Text(stringResource(R.string.results_seconds, seconds), color = Good.text,
                    style = MaterialTheme.typography.displayLargeEmphasized.merge(steadyFigures))
            }
            FieldButton(Good, stringResource(R.string.results_clear), Modifier.padding(start = 12.dp, bottom = 8.dp), onClick = clear)
        }
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(seconds / 60f).height(6.dp).background(Color(0xFFFFC04D)))
    }
    Body {
        var first = true
        results.forEach { (capability, reading) ->
            if (!first) Rule()
            first = false
            Result(capability, reading)
        }
        OtherButton(stringResource(R.string.results_again), Modifier.padding(top = 4.dp), again)
    }
}

@Composable
private fun Result(capability: Capability, reading: Reading) {
    val context = LocalContext.current
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    val label = stringResource(remoteLabel(capability))
    val unknown = stringResource(R.string.reading_unknown)
    when (reading) {
        is Reading.Battery -> Figure(label, stringResource(if (reading.charging) R.string.battery_charging else R.string.battery_not_charging),
            reading.level?.let { stringResource(R.string.reading_percent, it) } ?: unknown) { reading.level?.let { Meter(it / 100f) } }
        is Reading.Storage -> {
            val room = reading.capacity
            Figure(label, room?.let { stringResource(R.string.storage_of, size(it.total)) },
                room?.let { stringResource(R.string.storage_used, size(it.unavailable)) } ?: unknown) {
                room?.let { Meter(it.unavailable.toFloat() / it.total) }
            }
        }
        is Reading.Device -> Figure(label, null, stringResource(R.string.device_android, reading.version ?: unknown)) {
            Fact(stringResource(R.string.device_model), listOfNotNull(reading.maker, reading.model).joinToString(" ").ifEmpty { unknown })
            Fact(stringResource(R.string.device_memory), reading.memory?.let {
                stringResource(R.string.device_memory_of, size(it.available), size(it.total)) } ?: unknown)
            Fact(stringResource(R.string.device_processors), reading.processors?.toString() ?: unknown)
        }
        is Reading.Background -> Figure(label, null, null) {
            reading.observations.forEach { Fact(stringResource(backgroundLabel(it.indicator)), stringResource(factLabel(it.fact))) }
        }
        Reading.Failed -> Figure(label, null, unknown) { }
    }
}

@Composable
private fun Figure(label: String, note: String?, value: String?, more: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 16.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(label, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            if (note != null) Note(note, Modifier.padding(start = 12.dp))
        }
        if (value != null) Text(value, Modifier.padding(top = 2.dp, bottom = 10.dp), style = MaterialTheme.typography.headlineMedium)
        more()
    }

@Composable
private fun Fact(name: String, value: String) = Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
    Text(name, Modifier.weight(1.2f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.width(12.dp))
    Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.End)
}

/** What the file page shows. The file itself is never opened. */
internal class FilePage(val chosen: Boolean, val busy: Boolean, val details: LocalFileDetails?, val noPicker: Boolean)

@Composable
internal fun FileScreen(file: FilePage, choose: () -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    Page {
        PageTitle(stringResource(R.string.file_title), stringResource(R.string.file_detail), back)
        Body {
            if (file.chosen) {
                val unknown = stringResource(R.string.reading_unknown)
                Figure(stringResource(R.string.file_chosen), null,
                    if (file.busy) stringResource(R.string.file_busy) else file.details?.name ?: stringResource(R.string.file_nothing)) {
                    file.details?.let { details ->
                        Fact(stringResource(R.string.file_size), details.size?.let { Formatter.formatFileSize(context, it) } ?: unknown)
                        Fact(stringResource(R.string.file_type), details.mime ?: unknown)
                    }
                }
            }
            if (file.noPicker) Note(stringResource(R.string.file_no_picker), Modifier.padding(bottom = 12.dp))
            MainButton(stringResource(if (file.chosen) R.string.file_another else R.string.file_choose),
                Modifier.padding(top = 8.dp), !file.busy, choose)
        }
    }
}
