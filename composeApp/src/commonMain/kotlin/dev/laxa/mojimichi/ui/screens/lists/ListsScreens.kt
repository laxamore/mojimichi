package dev.laxa.mojimichi.ui.screens.lists

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.laxa.mojimichi.core.model.ItemKey
import dev.laxa.mojimichi.data.user.StudyRepository
import dev.laxa.mojimichi.data.user.WordList
import dev.laxa.mojimichi.study.AppClock
import dev.laxa.mojimichi.ui.components.BackTopBar
import dev.laxa.mojimichi.ui.components.EmptyState
import dev.laxa.mojimichi.ui.components.ItemTile
import dev.laxa.mojimichi.ui.components.JText
import dev.laxa.mojimichi.ui.i18n.LocalStrings
import dev.laxa.mojimichi.ui.screens.study.displayFor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

class ListsViewModel(private val study: StudyRepository, private val clock: AppClock) : ViewModel() {
    val lists: StateFlow<List<WordList>?> = study.lists().stateIn(viewModelScope, SharingStarted.Eagerly, null)
    fun create(name: String) = viewModelScope.launch { if (name.isNotBlank()) study.createList(name, clock.now()) }
}

@Composable
fun ListsScreen(onOpen: (Long) -> Unit, vm: ListsViewModel = koinViewModel()) {
    val lists by vm.lists.collectAsState()
    val s = LocalStrings.current
    var creating by remember { mutableStateOf(false) }
    Scaffold(
        modifier = Modifier.safeDrawingPadding(),
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { creating = true }, icon = { Icon(Icons.Outlined.Add, null) }, text = { Text(s.newList) })
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
            item { Text(s.listsTitle, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(bottom = 8.dp)) }
            val l = lists
            if (l != null && l.isEmpty()) item { EmptyState(s.noLists) }
            items(l.orEmpty(), key = { it.id }) { list ->
                Row(Modifier.fillMaxWidth().clickable { onOpen(list.id) }.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(list.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Text(s.itemCount(list.itemCount), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider()
            }
        }
    }
    if (creating) NameDialog(s.newList, "", onDismiss = { creating = false }) { vm.create(it); creating = false }
}

@Composable
fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val s = LocalStrings.current
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(name, { name = it }, placeholder = { Text(s.listName) }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onSave(name) }, enabled = name.isNotBlank()) { Text(s.save) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.cancel) } },
    )
}

class ListDetailViewModel(private val id: Long, private val study: StudyRepository) : ViewModel() {
    val items = MutableStateFlow<List<ItemKey>?>(null)
    val name = MutableStateFlow("")

    init { load() }

    private fun load() = viewModelScope.launch {
        items.value = study.listItems(id)
        name.value = study.db.userContentQueries.allLists().executeAsList().firstOrNull { it.id == id }?.name.orEmpty()
    }

    fun remove(key: ItemKey) = viewModelScope.launch { study.removeFromList(id, key); load() }
    fun rename(newName: String) = viewModelScope.launch { study.renameList(id, newName); load() }
    fun delete() = viewModelScope.launch { study.deleteList(id) }
}

@Composable
fun ListDetailScreen(id: Long, onBack: () -> Unit, onOpen: (ItemKey) -> Unit, onPractice: (Long) -> Unit, vm: ListDetailViewModel = koinViewModel { parametersOf(id) }) {
    val items by vm.items.collectAsState()
    val name by vm.name.collectAsState()
    val s = LocalStrings.current
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    Scaffold(topBar = {
        BackTopBar(name, onBack) {
            IconButton(onClick = { renaming = true }) { Icon(Icons.Outlined.Edit, s.rename) }
            IconButton(onClick = { deleting = true }) { Icon(Icons.Outlined.Delete, s.delete) }
        }
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val list = items.orEmpty()
            if (items != null && list.isEmpty()) item { EmptyState(s.listEmpty) }
            if (list.isNotEmpty()) item { Button(onClick = { onPractice(id) }) { Text(s.studyList) } }
            items(list, key = { it.raw }) { key ->
                Row(Modifier.fillMaxWidth().clickable { onOpen(key) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    ItemTile(displayFor(key), key.type, size = 44.dp)
                    JText(key.text, Modifier.padding(start = 12.dp).weight(1f))
                    TextButton(onClick = { vm.remove(key) }) { Text(s.remove) }
                }
            }
        }
    }
    if (renaming) NameDialog(s.rename, name, { renaming = false }) { vm.rename(it); renaming = false }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            text = { Text(s.deleteListConfirm) },
            confirmButton = { TextButton(onClick = { vm.delete(); deleting = false; onBack() }) { Text(s.delete) } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text(s.cancel) } },
        )
    }
}
