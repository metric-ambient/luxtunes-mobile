package io.github.metricambient.luxtunes.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.metricambient.luxtunes.tv.streaming.TvPairing
import kotlinx.coroutines.launch

/**
 * Pair with a Computer: the address and the one-time code LuxTunes shows in
 * Preferences → Network → Pair a TV…. The TV goes online only when Pair is chosen.
 */
@Composable
fun PairPage(nav: TvNav) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var address by rememberSaveable { mutableStateOf(TvPairing.addressStart(context)) }
    var code by rememberSaveable { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var paired by remember { mutableStateOf<String?>(null) }
    val focus = rememberPageFocus("Pair", listOf("address", "code", "pair", "done"))

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = Color.White, unfocusedTextColor = Color.White,
        focusedBorderColor = Color.White, unfocusedBorderColor = TvColors.chip,
        focusedLabelColor = Color.White, unfocusedLabelColor = TvColors.second,
        cursorColor = Color.White,
    )

    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.width(540.dp).padding(top = 42.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Pair with a Computer", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
            val done = paired
            if (done != null) {
                Text("Paired with “$done”.", color = Color.White, fontSize = 17.sp)
                Text(
                    "Streaming your library from it is not in this version of LuxTunes for TV yet. " +
                        "Until then, the example library stays.",
                    color = TvColors.second, fontSize = 14.sp,
                )
                Row(Modifier.padding(top = 8.dp)) { TvButton("Done", { nav.back() }, focus = focus, key = "done") }
                return@Column
            }
            Text(
                "On the computer, open LuxTunes and choose Preferences → Network → Pair a TV…. " +
                    "Then enter the address and the code it shows.",
                color = TvColors.second, fontSize = 14.sp,
            )
            OutlinedTextField(
                value = address, onValueChange = { address = it.take(21) }, singleLine = true, enabled = !working,
                label = { Text("Address") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth().then(focus.on("address")),
            )
            OutlinedTextField(
                value = code, onValueChange = { code = it.take(16) }, singleLine = true, enabled = !working,
                label = { Text("Code") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, capitalization = KeyboardCapitalization.Characters, autoCorrect = false),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth().then(focus.on("code")),
            )
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TvButton(if (working) "Pairing…" else "Pair", {
                    if (working) return@TvButton
                    working = true
                    message = null
                    scope.launch {
                        val result = TvPairing.pair(address, code)
                        working = false
                        when (result) {
                            is TvPairing.Result.Paired -> paired = result.computer.name
                            else -> message = messageFor(result, address)
                        }
                    }
                }, focus = focus, key = "pair")
            }
            message?.let { Text(it, color = Color.White, fontSize = 15.sp) }
        }
    }
}

/** What to tell the person when pairing did not work. */
private fun messageFor(result: TvPairing.Result, address: String): String = when (result) {
    is TvPairing.Result.Paired -> "Paired with “${result.computer.name}”."
    is TvPairing.Result.WrongCode -> "That code did not work. Check it on the computer and try again." +
        (result.triesLeft?.let { if (it == 1) " One try is left." else " $it tries are left." } ?: "")
    TvPairing.Result.Expired, TvPairing.Result.Cancelled ->
        "That code has expired. Choose Pair a TV… on the computer again for a new one."
    TvPairing.Result.BadAddress ->
        "Enter the address LuxTunes shows, such as 192.168.1.20. Only addresses on your home network work."
    TvPairing.Result.NotPairing, TvPairing.Result.NotReachable ->
        "Could not reach a computer at ${address.trim()}. On the computer, open LuxTunes and choose " +
            "Preferences → Network → Pair a TV…, then check the address."
    TvPairing.Result.Mismatch ->
        "The computer at that address could not prove it showed this code, so nothing was saved. Check the address and the code."
    TvPairing.Result.NewerProtocol ->
        "LuxTunes on the computer and this app need to be the same version of TV streaming. Update both."
    is TvPairing.Result.Failed -> "Pairing did not work (${result.why})."
}
