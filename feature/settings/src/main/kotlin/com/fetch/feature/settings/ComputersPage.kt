package com.fetch.feature.settings

import com.fetch.core.designsystem.OnPlate
import com.fetch.core.designsystem.plate
import com.fetch.core.designsystem.plateAround
import com.fetch.core.designsystem.plated
import androidx.compose.foundation.layout.ColumnScope
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fetch.core.designsystem.Time
import com.fetch.core.data.LockRepository
import com.fetch.core.data.PinResult
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.designsystem.ConfirmDialog
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.ListRow
import com.fetch.core.designsystem.PinDots
import com.fetch.core.designsystem.PinPad
import com.fetch.core.designsystem.Pill
import com.fetch.core.link.LinkHost
import com.fetch.core.link.LinkedComputer
import com.fetch.core.link.Linking
import com.fetch.core.model.ConnectionMode
import com.fetch.core.qr.QrScanner
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class ComputersViewModel @Inject constructor(private val host: LinkHost, private val lock: LockRepository, settings: SettingsStore) : ViewModel() {
    val computers = host.linked.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val linking = host.linking
    val economy = settings.settings.map { it.connectionMode == ConnectionMode.ECONOMY }.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val hasPin: Boolean get() = lock.hasPin
    val pinLength: Int get() = lock.pinLength

    fun look(code: String) = host.look(code)
    fun confirm() = host.confirm()
    fun cancel() = host.cancel()
    fun remove(id: String) = viewModelScope.launch { host.remove(id) }

    /** Null if it is right, otherwise what to say. */
    suspend fun check(pin: String): String? = withContext(Dispatchers.Default) {
        when (lock.submit(pin)) {
            PinResult.UNLOCKED -> null
            PinResult.LOCKED_OUT -> "Too many tries. Wait ${(lock.lockoutRemainingMs + 999) / 1000} s"
            else -> "Wrong PIN"
        }
    }

    override fun onCleared() { host.cancel() }
}

/** Computers that show this account, and a way to add one. Only on a phone. */
@Composable
internal fun ComputersPage(vm: ComputersViewModel = hiltViewModel()) {
    val c = Fetch.colors
    val computers by vm.computers.collectAsStateWithLifecycle()
    val linking by vm.linking.collectAsStateWithLifecycle()
    val economy by vm.economy.collectAsStateWithLifecycle()
    var adding by rememberSaveable { mutableStateOf(false) }
    var removing by remember { mutableStateOf<LinkedComputer?>(null) }
    BackHandler(enabled = adding) { adding = false; vm.cancel() }

    if (adding) Adding(vm, linking) { adding = false; vm.cancel() }
    else {
        val all = computers.orEmpty()
        if (all.isNotEmpty()) Group {
            all.forEach { pc ->
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 11.dp, bottom = 11.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(if (pc.there) c.text else c.textMuted.copy(alpha = 0.4f)))
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(pc.name, style = Fetch.type.bodyStrong, color = c.text)
                        Text(
                            listOfNotNull(pc.system, if (pc.there) (if (pc.direct) "connected directly" else "connected") else "last seen ${Time.short(pc.lastSeen)}").joinToString(" · "),
                            style = Fetch.type.meta, color = c.textMuted,
                        )
                    }
                    IconBtn(FetchIcons.Trash, "Remove ${pc.name}", { removing = pc }, size = 38.dp, iconSize = 16.dp)
                }
            }
        }
        Group { ListRow("Link a computer", subtitle = "Fetch on Windows shows a code to scan", icon = FetchIcons.Plus, onClick = { adding = true }) }
        Note("A linked computer has a copy of your chats and does things through this phone. Your keys never leave the phone, so it has to be on and connected for messages to go out.")
        if (economy && all.isNotEmpty()) Note("This phone checks for messages only now and then. For a computer that keeps up, turn on Always on in Network.")
    }
    removing?.let { pc ->
        ConfirmDialog(
            "Remove ${pc.name}?",
            if (pc.there) "It deletes its copy of your chats and can't act for you any more."
            else "It can't act for you any more. ${pc.name} isn't connected now, so it deletes its copy of your chats only once Fetch runs there again and has internet.",
            "Remove", { vm.remove(pc.id); removing = null }, { removing = null }, destructive = true,
        )
    }
}

@Composable
private fun Adding(vm: ComputersViewModel, linking: Linking, onDone: () -> Unit) {
    val c = Fetch.colors
    var typing by rememberSaveable { mutableStateOf(false) }
    var code by rememberSaveable { mutableStateOf("") }
    var pin by remember { mutableStateOf(false) }
    when (linking) {
        Linking.Idle, is Linking.Failed -> Framed {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Scan", !typing, { typing = false })
                Pill("Type it", typing, { typing = true })
            }
            Spacer(Modifier.height(16.dp))
            if (typing) FetchTextField(code, { code = it }, label = "Code on the computer's screen", placeholder = "xxxx xxxx xxxx xxxx xxxx xxxx xxxx", mono = true, onDone = { vm.look(code) }, error = (linking as? Linking.Failed)?.why)
            else {
                // A new viewfinder after a miss: the old one has already handed over its code.
                androidx.compose.runtime.key(linking) { QrScanner({ vm.look(it) }, Modifier.fillMaxWidth().height(320.dp), prefix = com.fetch.core.protocol.LinkCode.picture("")) }
                (linking as? Linking.Failed)?.let { Text(it.why, style = Fetch.type.small, color = c.danger, modifier = Modifier.padding(top = 10.dp)) }
            }
            Spacer(Modifier.height(12.dp))
            Note("On the computer open Fetch, then choose Link my phone. If you already have an account there, it is under the picture at the bottom left.")
            if (typing) { Spacer(Modifier.height(12.dp)); FetchButton("Look for it", { vm.look(code) }, Modifier.fillMaxWidth(), enabled = code.isNotBlank()) }
        }
        Linking.Looking -> Waiting("Looking for the computer", "This takes a few seconds.", onDone)
        is Linking.Found -> Framed {
            Text("Link ${linking.name}?", style = Fetch.type.display, color = c.text)
            Spacer(Modifier.height(10.dp))
            Text("It gets a copy of all your chats, contacts and servers, and can write, call and change things as you.", style = Fetch.type.body, color = c.textSecondary)
            Spacer(Modifier.height(10.dp))
            Text("Only go on if this is your own computer, and you are looking at it right now. Nobody from Fetch will ever ask you to scan a code.", style = Fetch.type.body, color = c.text)
            Spacer(Modifier.height(24.dp))
            FetchButton("Link it", { if (vm.hasPin) pin = true else vm.confirm() }, Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            FetchButton("Not now", onDone, Modifier.fillMaxWidth(), secondary = true)
        }
        Linking.Joining -> Waiting("Linking", "Keep both of them connected.", null)
        is Linking.Done -> {
            LaunchedEffect(Unit) { kotlinx.coroutines.delay(1_600); onDone() }
            Waiting("${linking.name} is linked", "Your chats are on their way there.", null)
        }
    }
    if (pin) PinCheck(vm, { pin = false; vm.confirm() }) { pin = false }
}

@Composable
private fun Waiting(title: String, text: String, onCancel: (() -> Unit)?) {
    val c = Fetch.colors
    Box(Modifier.fillMaxWidth().padding(top = 60.dp), contentAlignment = Alignment.Center) { Column(Modifier.plateAround(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = Fetch.type.title, color = c.text)
        Spacer(Modifier.height(6.dp))
        Text(text, style = Fetch.type.small, color = c.textSecondary)
        if (onCancel != null) { Spacer(Modifier.height(20.dp)); FetchButton("Cancel", onCancel, secondary = true) }
    } }
}

/** One step of linking. Over a scene it lies in a frame, and the words stay where they are. */
@Composable
private fun Framed(content: @Composable ColumnScope.() -> Unit) {
    val framed = plated()
    Column(if (framed) Modifier.wide().plate().fillMaxWidth().padding(horizontal = 10.dp, vertical = 14.dp) else Modifier) { OnPlate(framed) { content() } }
}

@Composable
private fun PinCheck(vm: ComputersViewModel, onRight: () -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    var entered by remember { mutableStateOf("") }
    var errors by remember { mutableStateOf(0) }
    var message by remember { mutableStateOf("To be sure it is you") }
    val length = vm.pinLength
    LaunchedEffect(entered) {
        if (entered.length < length) return@LaunchedEffect
        val wrong = vm.check(entered)
        if (wrong == null) onRight() else { entered = ""; errors++; message = wrong }
    }
    FetchSheet(onDismiss) {
        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Your PIN", style = Fetch.type.title, color = c.text)
            Spacer(Modifier.height(16.dp))
            PinDots(length = length, filled = entered.length, errorKey = errors)
            Spacer(Modifier.height(10.dp))
            Text(message, style = Fetch.type.small, color = if (errors > 0) c.danger else c.textSecondary)
            Spacer(Modifier.height(12.dp))
            PinPad(onDigit = { if (entered.length < length) entered += it }, onDelete = { entered = entered.dropLast(1) })
        }
    }
}
