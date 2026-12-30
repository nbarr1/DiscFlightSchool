package com.discflightschool.app.ui.screens.bag

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.discflightschool.app.LocalAppContainer
import com.discflightschool.app.ui.components.AppTopBar
import com.discflightschool.app.ui.components.EmptyState
import com.discflightschool.app.ui.components.readableWidth
import com.discflightschool.app.ui.theme.AppColors
import com.discflightschool.core.model.BagDisc
import com.discflightschool.core.model.CatalogDisc
import com.discflightschool.core.model.DiscCatalog
import com.discflightschool.core.model.DiscCategories
import kotlinx.coroutines.launch

/**
 * Offline Personal Bag manager backed by the pre-bundled disc catalog.
 *
 * Players can tap-to-add popular molds in seconds, customize plastic/weight/
 * wear-adjusted flight numbers, or add custom molds not listed in the catalog.
 */
@Composable
fun MyBagScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val bagRepository = container.bagRepository
    val catalogRepository = container.discCatalogRepository
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val discs by bagRepository.discs.collectAsStateWithLifecycle()
    val catalog by catalogRepository.catalog.collectAsStateWithLifecycle()
    val catalogLoaded by catalogRepository.isLoaded.collectAsStateWithLifecycle()

    var showCatalogPicker by remember { mutableStateOf(false) }
    var editingDisc by remember { mutableStateOf<BagDisc?>(null) }
    var creatingCustom by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<BagDisc?>(null) }

    LaunchedEffect(Unit) {
        catalogRepository.load()
    }

    val activeDiscs = remember(discs) { discs.filter { it.inBag } }
    val shelfDiscs = remember(discs) { discs.filterNot { it.inBag } }

    Scaffold(
        topBar = {
            AppTopBar(title = "My Bag", onBack = onBack) {
                IconButton(onClick = { showCatalogPicker = true }) {
                    Icon(Icons.Default.Add, contentDescription = "Add disc")
                }
            }
        },
        floatingActionButton = {
            if (discs.isNotEmpty()) {
                FloatingActionButton(
                    onClick = { showCatalogPicker = true },
                    containerColor = AppColors.Accent,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Add disc from catalog")
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        if (discs.isEmpty()) {
            EmptyState(
                icon = Icons.Default.Album,
                title = "Your bag is empty",
                message = "Tap to add discs from the offline catalog so Form Coach and " +
                    "Disc Roulette know what you throw.",
                modifier = Modifier.padding(padding),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Button(onClick = { showCatalogPicker = true }) {
                        Icon(Icons.Default.Search, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Browse disc catalog")
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { creatingCustom = true }) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Add custom disc")
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .readableWidth(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "summary") {
                    Surface(
                        color = AppColors.Info.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${activeDiscs.size} in bag · ${shelfDiscs.size} on shelf",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            TextButton(onClick = { creatingCustom = true }) {
                                Text("Custom disc")
                            }
                        }
                    }
                }

                if (activeDiscs.isNotEmpty()) {
                    item(key = "active_header") {
                        Text(
                            "In my bag",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.Info,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    items(activeDiscs, key = { it.id }) { disc ->
                        BagDiscCard(
                            disc = disc,
                            onToggleInBag = { bagRepository.setInBag(disc.id, it) },
                            onEdit = { editingDisc = disc },
                            onDelete = { pendingDelete = disc },
                        )
                    }
                }

                if (shelfDiscs.isNotEmpty()) {
                    item(key = "shelf_header") {
                        Text(
                            "On shelf / bench",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    items(shelfDiscs, key = { it.id }) { disc ->
                        BagDiscCard(
                            disc = disc,
                            onToggleInBag = { bagRepository.setInBag(disc.id, it) },
                            onEdit = { editingDisc = disc },
                            onDelete = { pendingDelete = disc },
                        )
                    }
                }

                item(key = "bottom_spacer") {
                    Spacer(Modifier.height(72.dp))
                }
            }
        }
    }

    if (showCatalogPicker) {
        CatalogPickerDialog(
            catalog = catalog,
            loaded = catalogLoaded,
            onQuickAdd = { catalogDisc ->
                bagRepository.addFromCatalog(catalogDisc)
                scope.launch {
                    snackbarHostState.showSnackbar("Added ${catalogDisc.displayName} to your bag")
                }
            },
            onCreateCustom = {
                showCatalogPicker = false
                creatingCustom = true
            },
            onDismiss = { showCatalogPicker = false },
        )
    }

    if (creatingCustom) {
        EditDiscDialog(
            initial = null,
            onSave = { brand, mold, category, speed, glide, turn, fade, plastic, weight, color, notes, inBag ->
                bagRepository.addCustom(
                    brand = brand,
                    mold = mold,
                    category = category,
                    speed = speed,
                    glide = glide,
                    turn = turn,
                    fade = fade,
                    plastic = plastic,
                    weightGrams = weight,
                    color = color,
                    notes = notes,
                    inBag = inBag,
                )
                creatingCustom = false
            },
            onDismiss = { creatingCustom = false },
        )
    }

    editingDisc?.let { disc ->
        EditDiscDialog(
            initial = disc,
            onSave = { brand, mold, category, speed, glide, turn, fade, plastic, weight, color, notes, inBag ->
                bagRepository.upsertDisc(
                    disc.copy(
                        brand = brand.trim(),
                        mold = mold.trim().ifEmpty { disc.mold },
                        category = category,
                        speed = speed.coerceIn(1.0, 15.0),
                        glide = glide.coerceIn(1.0, 7.0),
                        turn = turn.coerceIn(-5.0, 2.0),
                        fade = fade.coerceIn(0.0, 6.0),
                        plastic = plastic?.trim()?.takeIf { it.isNotEmpty() },
                        weightGrams = weight,
                        color = color?.trim()?.takeIf { it.isNotEmpty() },
                        notes = notes?.trim()?.takeIf { it.isNotEmpty() },
                        inBag = inBag,
                    ),
                )
                editingDisc = null
            },
            onDismiss = { editingDisc = null },
        )
    }

    pendingDelete?.let { disc ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Remove disc") },
            text = {
                Text(
                    "Remove ${disc.labelWithPlastic} from your bag? Past throw records will " +
                        "keep the disc details from when you threw them.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        bagRepository.deleteDisc(disc.id)
                        pendingDelete = null
                    },
                ) {
                    Text("Remove", color = AppColors.Bad)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun BagDiscCard(
    disc: BagDisc,
    onToggleInBag: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 14.dp, top = 12.dp, end = 8.dp, bottom = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        disc.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = listOfNotNull(
                        disc.category,
                        disc.plastic,
                        disc.weightGrams?.let { "${it}g" },
                        disc.color,
                    ).joinToString(" · ")
                    Text(
                        meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onEdit) {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = "Edit ${disc.displayName}",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = "Remove ${disc.displayName}",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        disc.flightNumbersLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = AppColors.Info,
                        modifier = Modifier
                            .background(AppColors.Info.copy(alpha = 0.16f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                    Text(
                        disc.stabilityLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(
                    modifier = Modifier.toggleable(
                        value = disc.inBag,
                        role = Role.Switch,
                        onValueChange = onToggleInBag,
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (disc.inBag) "In bag" else "Shelf",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(6.dp))
                    Switch(checked = disc.inBag, onCheckedChange = null)
                }
            }

            disc.notes?.let { notes ->
                Spacer(Modifier.height(6.dp))
                Text(
                    notes,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CatalogPickerDialog(
    catalog: DiscCatalog,
    loaded: Boolean,
    onQuickAdd: (CatalogDisc) -> Unit,
    onCreateCustom: () -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<String?>(null) }

    val matches = remember(catalog, query, selectedCategory) {
        catalog.search(query = query, category = selectedCategory)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add disc from catalog") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search brand or mold...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = selectedCategory == null,
                        onClick = { selectedCategory = null },
                        label = { Text("All") },
                    )
                    DiscCategories.ALL.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = {
                                selectedCategory = if (selectedCategory == cat) null else cat
                            },
                            label = { Text(cat) },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                if (!loaded) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
                    }
                } else if (matches.isEmpty()) {
                    Text(
                        "No matching molds found. Add it as a custom disc instead.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                } else {
                    Text(
                        "${matches.size} molds · tap to add",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                    ) {
                        items(matches, key = { it.id }) { disc ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onQuickAdd(disc) }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        disc.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "${disc.category} · ${disc.flightNumbersLabel}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Icon(
                                    Icons.Default.Add,
                                    contentDescription = "Add ${disc.displayName}",
                                    tint = AppColors.Accent,
                                )
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onCreateCustom) { Text("Custom disc") }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditDiscDialog(
    initial: BagDisc?,
    onSave: (
        brand: String,
        mold: String,
        category: String,
        speed: Double,
        glide: Double,
        turn: Double,
        fade: Double,
        plastic: String?,
        weightGrams: Int?,
        color: String?,
        notes: String?,
        inBag: Boolean,
    ) -> Unit,
    onDismiss: () -> Unit,
) {
    var brand by remember { mutableStateOf(initial?.brand.orEmpty()) }
    var mold by remember { mutableStateOf(initial?.mold.orEmpty()) }
    var category by remember { mutableStateOf(initial?.category ?: DiscCategories.MIDRANGE) }
    var categoryExpanded by remember { mutableStateOf(false) }
    var speedText by remember { mutableStateOf(initial?.let { DiscCategories.formatNumber(it.speed) } ?: "5") }
    var glideText by remember { mutableStateOf(initial?.let { DiscCategories.formatNumber(it.glide) } ?: "5") }
    var turnText by remember { mutableStateOf(initial?.let { DiscCategories.formatNumber(it.turn) } ?: "0") }
    var fadeText by remember { mutableStateOf(initial?.let { DiscCategories.formatNumber(it.fade) } ?: "1") }
    var plastic by remember { mutableStateOf(initial?.plastic.orEmpty()) }
    var weightText by remember { mutableStateOf(initial?.weightGrams?.toString().orEmpty()) }
    var color by remember { mutableStateOf(initial?.color.orEmpty()) }
    var notes by remember { mutableStateOf(initial?.notes.orEmpty()) }
    var inBag by remember { mutableStateOf(initial?.inBag ?: true) }

    val speed = speedText.trim().toDoubleOrNull()
    val glide = glideText.trim().toDoubleOrNull()
    val turn = turnText.trim().toDoubleOrNull()
    val fade = fadeText.trim().toDoubleOrNull()
    val weight = if (weightText.isBlank()) null else weightText.trim().toIntOrNull()
    val weightValid = weightText.isBlank() || (weight != null && weight in 100..200)
    val canSave = mold.isNotBlank() &&
        speed != null && speed in 1.0..15.0 &&
        glide != null && glide in 1.0..7.0 &&
        turn != null && turn in -5.0..2.0 &&
        fade != null && fade in 0.0..6.0 &&
        weightValid

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Add custom disc" else "Edit disc") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = brand,
                    onValueChange = { brand = it },
                    label = { Text("Brand") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = mold,
                    onValueChange = { mold = it },
                    label = { Text("Mold name *") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.fillMaxWidth(),
                )
                ExposedDropdownMenuBox(
                    expanded = categoryExpanded,
                    onExpandedChange = { categoryExpanded = it },
                ) {
                    OutlinedTextField(
                        value = category,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Category") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(categoryExpanded) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                    )
                    ExposedDropdownMenu(
                        expanded = categoryExpanded,
                        onDismissRequest = { categoryExpanded = false },
                    ) {
                        DiscCategories.ALL.forEach { cat ->
                            DropdownMenuItem(
                                text = { Text(cat) },
                                onClick = {
                                    category = cat
                                    categoryExpanded = false
                                },
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FlightNumberField("Spd", speedText, { speedText = it }, Modifier.weight(1f))
                    FlightNumberField("Gld", glideText, { glideText = it }, Modifier.weight(1f))
                    FlightNumberField("Trn", turnText, { turnText = it }, Modifier.weight(1f))
                    FlightNumberField("Fde", fadeText, { fadeText = it }, Modifier.weight(1f))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = plastic,
                        onValueChange = { plastic = it },
                        label = { Text("Plastic") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                        modifier = Modifier.weight(1.3f),
                    )
                    OutlinedTextField(
                        value = weightText,
                        onValueChange = { weightText = it.filter(Char::isDigit).take(3) },
                        label = { Text("Weight (g)") },
                        singleLine = true,
                        isError = !weightValid,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                OutlinedTextField(
                    value = color,
                    onValueChange = { color = it },
                    label = { Text("Color (optional)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Wear / notes (optional)") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(value = inBag, role = Role.Switch, onValueChange = { inBag = it }),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Currently in my bag", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = inBag, onCheckedChange = null)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = {
                    onSave(
                        brand,
                        mold,
                        category,
                        speed!!,
                        glide!!,
                        turn!!,
                        fade!!,
                        plastic,
                        weight,
                        color,
                        notes,
                        inBag,
                    )
                },
            ) {
                Text("Save")
            }
        },
    )
}

@Composable
private fun FlightNumberField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { input ->
            onValueChange(input.filter { it.isDigit() || it == '.' || it == '-' }.take(5))
        },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier,
    )
}
