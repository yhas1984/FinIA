package com.gastos

import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import com.gastos.domain.model.*
import com.gastos.feature.settings.AppSettings
import com.gastos.feature.settings.BUSINESS_NAME_LIMIT
import java.util.Locale

internal fun localizedContext(base: Context): Context {
    val config = Configuration(base.resources.configuration)
    val system = config.locales[0]
    val language = base.getSharedPreferences("interface", Context.MODE_PRIVATE).getString("language", null)
        ?: if (system.language == "es") "es" else "en"
    val locale = Locale.forLanguageTag(language + system.country.takeIf { it.isNotBlank() }?.let { "-$it" }.orEmpty())
    Locale.setDefault(locale)
    config.setLocale(locale)
    return base.createConfigurationContext(config)
}

@Composable
internal fun words(es: String, en: String): String =
    if (LocalConfiguration.current.locales[0].language == "es") es else en

@Composable
private fun LanguagePicker() {
    val activity = androidx.activity.compose.LocalActivity.current ?: return
    val current = LocalConfiguration.current.locales[0].language
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf("es" to "Español", "en" to "English").forEach { (tag, name) ->
            FilterChip(current == tag, {
                if (current != tag) {
                    if (android.os.Build.VERSION.SDK_INT >= 33) {
                        val locale = Locale.forLanguageTag("$tag-${activity.resources.configuration.locales[0].country}")
                        activity.getSystemService(android.app.LocaleManager::class.java).applicationLocales =
                            android.os.LocaleList(locale)
                    } else {
                        activity.getSharedPreferences("interface", Context.MODE_PRIVATE).edit(commit = true) { putString("language", tag) }
                        SwitchWorkspaceActivity.reopen(activity)
                    }
                }
            }, label = { Text(name) })
        }
    }
}

@Composable
private fun SearchPicker(label: String, current: String, choices: List<String>, display: (String) -> String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text("$label · ${display(current)}") }
    if (!open) return
    var search by remember { mutableStateOf("") }
    val matches = remember(search, choices) {
        choices.filter { it.contains(search, true) || display(it).contains(search, true) }
    }
    AlertDialog(
        onDismissRequest = { open = false }, title = { Text(label) },
        text = {
            Column {
                OutlinedTextField(search, { search = it }, singleLine = true,
                    placeholder = { Text(words("Buscar", "Search")) })
                androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(matches.size) { i ->
                        TextButton(onClick = { onPick(matches[i]); open = false }, modifier = Modifier.fillMaxWidth()) {
                            Text(display(matches[i]))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ open = false }) { Text(words("Cerrar", "Close")) } }
    )
}

@Composable
internal fun WorkspaceWelcome(
    playCountry: String?,
    onSelect: (UserProfileMode, String, String, String?) -> Unit,
    onRestore: () -> Unit
) {
    val locale = LocalConfiguration.current.locales[0]
    val countries = remember(locale) { Locale.getISOCountries().sortedBy { Locale.forLanguageTag("und-$it").getDisplayCountry(locale) } }
    var country by rememberSaveable { mutableStateOf(playCountry?.takeIf { it in countries }
        ?: locale.country.takeIf { it in countries } ?: if (locale.language == "es") "ES" else "US") }
    var currency by rememberSaveable { mutableStateOf(DisplayRegion.currencyFor(country) ?: "EUR") }
    var work by rememberSaveable { mutableStateOf(false) }
    var businessName by rememberSaveable { mutableStateOf("") }
    val workMode = UserProfileMode.workFor(country)
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Brand()
        Text(words("Tu espacio en FinAI", "Your FinAI space"), style = MaterialTheme.typography.headlineMedium)
        LanguagePicker()
        SearchPicker(words("País o región", "Country or region"), country, countries,
            { Locale.forLanguageTag("und-$it").getDisplayCountry(locale) + " ($it)" }) {
            country = it
            currency = DisplayRegion.currencyFor(it) ?: currency
            work = false
        }
        SearchPicker(words("Moneda", "Currency"), currency, SUPPORTED_CURRENCIES,
            { it + " · " + java.util.Currency.getInstance(it).getDisplayName(locale) }) { currency = it }
        Text(words("¿Con qué espacio quieres empezar?", "Which space would you like to start with?"),
            style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilterChip(selected = !work, onClick = { work = false }, label = { Text("Personal") },
                modifier = Modifier.testTag("personal_option"))
            FilterChip(selected = work, onClick = { work = true }, modifier = Modifier.testTag("work_option"),
                label = { Text(if (workMode == UserProfileMode.AUTONOMO) words("Autónomo", "Self-employed")
                    else words("Negocio", "Business")) })
        }
        Text(when {
            !work -> words("Controla tus gastos y ahorra. Tus datos se guardan en este móvil.",
                "Track spending and save. Your data stays on this device.")
            workMode == UserProfileMode.AUTONOMO -> words("Para autónomos con actividad fiscal en España.",
                "For self-employed people with tax activity in Spain.")
            else -> words("Separa los ingresos y gastos de tu negocio de los personales.",
                "Keep business income and expenses separate from your personal finances.")
        })
        if (work && workMode == UserProfileMode.NEGOCIO) BusinessNameField(businessName) { businessName = it }
        Text(words("Puedes cambiar de espacio después. Cada uno tiene su propio libro.",
            "Switch spaces later. Each has a separate ledger."), style = MaterialTheme.typography.bodyMedium)
        val mode = if (work) workMode else UserProfileMode.PARTICULAR
        Button({ onSelect(mode, country, currency, businessName.takeIf { mode == UserProfileMode.NEGOCIO }) },
            Modifier.fillMaxWidth().testTag("start_space")) {
            Text(openSpaceLabel(mode, null, includeCountry = false))
        }
        TextButton(onRestore) { Text(words("Restaurar una copia .finai", "Restore a .finai backup")) }
    }
}

@Composable
private fun BusinessNameField(name: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = name,
        onValueChange = { input ->
            val cleaned = input.filterNot(Char::isISOControl)
            if (cleaned.length <= BUSINESS_NAME_LIMIT) onChange(cleaned)
        },
        label = { Text(words("Nombre del negocio", "Business name")) },
        placeholder = { Text(words("Negocio", "Business")) },
        supportingText = { Text(words("Opcional. En blanco se mostrará «Negocio».", "Optional. Leave blank to use “Business”.")) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("business_name")
    )
}

@Composable
private fun openSpaceLabel(mode: UserProfileMode, name: String?, includeCountry: Boolean = true): String = when (mode) {
    UserProfileMode.PARTICULAR -> words("Abrir Personal", "Open Personal")
    UserProfileMode.AUTONOMO -> if (includeCountry) words("Abrir Autónomo · España", "Open Self-employed · Spain")
        else words("Abrir Autónomo", "Open Self-employed")
    UserProfileMode.NEGOCIO -> if (name.isNullOrBlank()) words("Abrir Negocio", "Open Business")
        else words("Abrir $name", "Open $name")
}

@Composable
internal fun SpacePicker(
    settings: AppSettings,
    switch: (String?) -> Unit,
    rename: (String) -> Unit,
    preferences: () -> Unit,
    close: () -> Unit
) {
    val personal = settings.userProfileMode == UserProfileMode.PARTICULAR
    val currentBusiness = settings.userProfileMode == UserProfileMode.NEGOCIO
    val next = if (personal) settings.otherSpaceMode ?: UserProfileMode.workFor(settings.defaultCountry)
        else UserProfileMode.PARTICULAR
    val creating = next == UserProfileMode.NEGOCIO && settings.otherSpaceMode == null
    var name by rememberSaveable(settings.businessName) { mutableStateOf(settings.businessName.orEmpty()) }
    AlertDialog(onDismissRequest = close, title = { Text(words("Mi espacio", "My space")) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            LanguagePicker()
            TextButton(onClick = preferences) {
                Text(words("País, moneda y apariencia", "Region, currency and appearance"))
            }
            if (currentBusiness) {
                BusinessNameField(name) { name = it }
                TextButton(onClick = { rename(name); close() },
                    enabled = name.trim() != settings.businessName.orEmpty(), modifier = Modifier.testTag("save_business_name")) {
                    Text(words("Guardar nombre", "Save name"))
                }
            }
            HorizontalDivider()
            Text(words("Cada espacio tiene movimientos, consultas y copias independientes. FinAI se volverá a abrir al cambiar. Las copias y sincronizaciones pendientes se reintentan al volver a su espacio.",
                "Each space has separate transactions, questions and backups. FinAI will reopen when you switch. Pending backups and syncs retry when you return to their space."),
                Modifier.padding(vertical = 12.dp))
            if (creating) BusinessNameField(name) { name = it }
            Button(onClick = { switch(name.takeIf { creating }) }, modifier = Modifier.testTag("switch_space")) {
                Text(openSpaceLabel(next, settings.otherBusinessName))
            }
        }
    }, confirmButton = { TextButton(close) { Text(words("Cerrar", "Close")) } })
}
