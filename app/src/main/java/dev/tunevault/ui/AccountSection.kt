package dev.tunevault.ui

import android.app.Activity
import android.widget.Toast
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import dev.tunevault.data.Account
import kotlinx.coroutines.launch

/** Sign in with Google to sync likes, playlists and mixes across phone, computer and web. */
@Composable
fun AccountSection() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val user by Account.user.collectAsStateWithLifecycle()
    val lastSync by Account.lastSync.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(16.dp)).background(Tv.grouped).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val u = user
        if (u == null) {
            Text("Sync your music", style = MaterialTheme.typography.titleMedium)
            Text(
                "Sign in with Google to keep your likes, playlists and mixes the same on your phone, computer and the web.",
                style = MaterialTheme.typography.bodyMedium, color = Tv.secondary,
            )
            Button(
                enabled = !busy,
                onClick = {
                    val activity = ctx as? Activity ?: return@Button
                    busy = true
                    scope.launch {
                        val error = Account.signIn(activity)
                        busy = false
                        if (error != null) Toast.makeText(ctx, error, Toast.LENGTH_LONG).show()
                        else if (Account.user.value != null) Toast.makeText(ctx, "Signed in as ${Account.user.value?.name}", Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text("Continue with Google")
            }
            Text("Cove only gets your name, email address and profile picture. The library owner can see who signed in and what they play.", style = MaterialTheme.typography.bodySmall, color = Tv.secondary)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(CircleShape).background(Tv.elevated), contentAlignment = Alignment.Center) {
                    if (u.picture.isNotBlank()) {
                        AsyncImage(u.picture, null, contentScale = ContentScale.Crop, modifier = Modifier.size(52.dp))
                    } else {
                        Text(u.name.take(1).uppercase(), style = MaterialTheme.typography.titleLarge)
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(u.name, style = MaterialTheme.typography.titleMedium)
                    Text(u.email, style = MaterialTheme.typography.bodySmall, color = Tv.secondary)
                }
            }
            Text(
                if (lastSync == 0L) "Likes, playlists and mixes sync to every device you sign in on."
                else "Synced ${((System.currentTimeMillis() - lastSync) / 60000).coerceAtLeast(0)} min ago. Likes, playlists and mixes sync to every device you sign in on.",
                style = MaterialTheme.typography.bodySmall, color = Tv.secondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = {
                    busy = true
                    scope.launch { Account.sync(); busy = false; Toast.makeText(ctx, "Synced", Toast.LENGTH_SHORT).show() }
                }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Sync now") }
                OutlinedButton(onClick = {
                    scope.launch { Account.signOut(); Toast.makeText(ctx, "Signed out. Your library stays on this phone.", Toast.LENGTH_SHORT).show() }
                }, modifier = Modifier.weight(1f)) { Text("Sign out") }
            }
        }
    }
}
