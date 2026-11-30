package dev.tunevault.ui

import android.app.Activity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.tunevault.R
import dev.tunevault.data.Account
import kotlinx.coroutines.launch

/** Listening needs a Google sign-in. Shown before anything else until the person signs in. */
@Composable
fun SignInScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { Account.hello() }

    Box(
        Modifier.fillMaxSize().background(Tv.bg).background(
            Brush.radialGradient(listOf(Color(0x471ED45E), Color.Transparent), center = Offset(150f, 250f), radius = 900f)
        ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.statusBarsPadding().navigationBarsPadding().padding(28.dp).widthIn(max = 380.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // The launcher icon's layers (the adaptive icon itself can't be drawn in Compose).
            androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                Image(
                    painterResource(R.drawable.ic_launcher_foreground), null,
                    Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(androidx.compose.ui.res.colorResource(R.color.tv_background)),
                )
                Spacer(Modifier.size(10.dp))
                Text("cove", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Tv.label, letterSpacing = (-0.8).sp)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                androidx.compose.ui.text.buildAnnotatedString {
                    append("Your music.\n")
                    pushStyle(androidx.compose.ui.text.SpanStyle(color = Tv.accent)); append("No ads. Ever."); pop()
                },
                color = Tv.label, textAlign = TextAlign.Center, fontSize = 40.sp, lineHeight = 42.sp,
                fontWeight = FontWeight.ExtraBold, letterSpacing = (-1.2).sp,
            )
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = {
                    val activity = ctx as? Activity ?: return@Button
                    busy = true; error = null
                    scope.launch {
                        error = Account.signIn(activity)
                        busy = false
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(26.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Tv.accent, contentColor = Tv.onAccent),
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = Tv.onAccent, strokeWidth = 2.dp)
                else Text("Continue with Google", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            }
            error?.let { Text(it, color = Color(0xFFFF453A), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall) }
            Text(
                "Shares your name, email and photo. The library owner can see what you play.",
                color = Tv.tertiary, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
