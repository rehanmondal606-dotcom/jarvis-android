package app.shilex.android.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.shilex.android.Branding
import app.shilex.android.assistant.VoiceSession
import app.shilex.android.local.LocalTurn
import java.io.ByteArrayOutputStream
import java.io.File

@Composable
fun TypeField(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    var text by rememberSaveable { mutableStateOf("") }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val raw = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return@runCatching
            val maxSide = 1024
            val scale = minOf(1f, maxSide.toFloat() / maxOf(raw.width, raw.height))
            val bmp = if (scale < 1f) Bitmap.createScaledBitmap(raw, (raw.width * scale).toInt(), (raw.height * scale).toInt(), true) else raw
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
            val bytes = out.toByteArray()
            val cached = File(context.cacheDir, "chat_${System.currentTimeMillis()}.jpg").apply { writeBytes(bytes) }
            val caption = text.trim()
            text = ""
            focus.clearFocus()
            VoiceSession.get(context).sendImage(bytes, cached.absolutePath, caption)
        }
    }

    val send = {
        val typed = text.trim()
        if (typed.isNotEmpty()) {
            LocalTurn.get(context).typed(typed)
            text = ""
            focus.clearFocus()
        }
    }

    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        placeholder = { Text("Type to ${Branding.ASSISTANT_NAME}…") },
        singleLine = true,
        shape = RoundedCornerShape(24.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { send() }),
        leadingIcon = {
            IconButton(onClick = { pickImage.launch("image/*") }) {
                Icon(Icons.Filled.Add, contentDescription = "Send image")
            }
        },
        trailingIcon = {
            if (text.isNotBlank()) IconButton(onClick = send) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send") }
        },
        modifier = modifier,
    )
}
