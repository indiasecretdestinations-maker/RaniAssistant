package com.maya.assistant

import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private data class ChatMessage(val role: String, val content: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MayaApp() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MayaApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("maya_settings", 0) }
    var endpoint by remember { mutableStateOf(prefs.getString("endpoint", "https://generativelanguage.googleapis.com/v1beta") ?: "https://generativelanguage.googleapis.com/v1beta") }
    var model by remember { mutableStateOf(prefs.getString("model", "gemini-3.8-flash") ?: "gemini-3.8-flash") }
    var apiKey by remember { mutableStateOf(prefs.getString("gemini_api_key", "") ?: "") }
    var showSettings by remember { mutableStateOf(false) }
    var showLiveVoice by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val messages = remember { mutableStateListOf<ChatMessage>() }

    LaunchedEffect(Unit) {
        // Migrate away from the previous OpenAI configuration and never reuse its key for Gemini.
        if (prefs.getString("endpoint", null)?.contains("api.openai.com") == true) {
            prefs.edit().remove("api_key").remove("endpoint").remove("model").apply()
            endpoint = "https://generativelanguage.googleapis.com/v1beta"
            model = "gemini-3.8-flash"
            apiKey = prefs.getString("gemini_api_key", "") ?: ""
        }
        val saved = prefs.getString("history", null)
        if (!saved.isNullOrBlank()) {
            runCatching {
                val array = JSONArray(saved)
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    messages.add(ChatMessage(item.getString("role"), item.getString("content")))
                }
            }
        }
        if (messages.isEmpty()) {
            messages.add(ChatMessage("assistant", "হ্যালো! আমি Maya Assistant। কীভাবে সাহায্য করতে পারি?"))
        }
    }

    fun saveHistory() {
        val array = JSONArray()
        messages.forEach { array.put(JSONObject().put("role", it.role).put("content", it.content)) }
        prefs.edit().putString("history", array.toString()).apply()
    }

    fun sendMessage() {
        val prompt = draft.trim()
        if (prompt.isEmpty() || busy) return
        if (apiKey.isBlank()) {
            error = "প্রথমে Settings থেকে Cloud AI API Key যোগ করুন।"
            showSettings = true
            return
        }
        messages.add(ChatMessage("user", prompt))
        draft = ""
        busy = true
        error = ""
        saveHistory()
        val requestMessages = messages.toList()
        val currentEndpoint = endpoint
        val currentModel = model
        val currentKey = apiKey
        Thread {
            try {
                val contents = JSONArray()
                requestMessages.filter { it.role == "user" || it.role == "assistant" }.forEach { message ->
                    val role = if (message.role == "assistant") "model" else "user"
                    contents.put(JSONObject()
                        .put("role", role)
                        .put("parts", JSONArray().put(JSONObject().put("text", message.content))))
                }
                val body = JSONObject()
                    .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "You are Maya Assistant. Reply helpfully. Use Bengali when the user writes in Bengali."))))
                    .put("contents", contents)
                    .put("generationConfig", JSONObject().put("temperature", 0.7))
                val requestUrl = "$currentEndpoint/models/$currentModel:generateContent?key=$currentKey"
                val connection = (URL(requestUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 20000
                    readTimeout = 60000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")

                }
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val responseText = stream.bufferedReader().use { it.readText() }
                connection.disconnect()
                if (status !in 200..299) throw IllegalStateException("API error $status: $responseText")
                val responseJson = JSONObject(responseText)
                val candidates = responseJson.optJSONArray("candidates")
                if (candidates == null || candidates.length() == 0) {
                    throw IllegalStateException(responseJson.optJSONObject("error")?.optString("message") ?: "Gemini returned an empty response.")
                }
                val parts = candidates.getJSONObject(0).getJSONObject("content").getJSONArray("parts")
                val reply = buildString {
                    for (i in 0 until parts.length()) append(parts.getJSONObject(i).optString("text"))
                }.trim().ifBlank { "Gemini কোনো টেক্সট উত্তর দেয়নি।" }
                (context as? ComponentActivity)?.runOnUiThread {
                    messages.add(ChatMessage("assistant", reply))
                    saveHistory()
                    busy = false
                }
            } catch (e: Exception) {
                (context as? ComponentActivity)?.runOnUiThread {
                    error = e.message ?: "Cloud AI request failed."
                    busy = false
                }
            }
        }.start()
    }

    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) draft = if (draft.isBlank()) spoken else "$draft $spoken"
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-IN")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "বলুন...")
            }
            runCatching { speechLauncher.launch(intent) }.onFailure { error = "এই ডিভাইসে voice input চালু করা যায়নি।" }
        } else error = "Voice input-এর জন্য microphone permission প্রয়োজন।"
    }

    MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF246BFD), secondary = Color(0xFF5B8CFF), background = Color(0xFFF5F8FF))) {
        Scaffold(
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Maya Assistant", fontWeight = FontWeight.Bold, color = Color(0xFF172B55))
                            Text("Your cloud-powered assistant", fontSize = 11.sp, color = Color.Gray)
                        }
                    },
                    actions = {
                        IconButton(onClick = { showLiveVoice = true }) {
                            Icon(Icons.Default.GraphicEq, contentDescription = "Live Voice", tint = Color(0xFF246BFD))
                        }
                        IconButton(onClick = { showSettings = true }) {
                            Icon(Icons.Default.Settings, contentDescription = "Settings", tint = Color(0xFF246BFD))
                        }
                    },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = Color.White)
                )
            },
            bottomBar = {
                if (!showLiveVoice) Row(
                    modifier = Modifier.fillMaxWidth().background(Color.White).imePadding().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(onClick = { permissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO) }) {
                        Icon(Icons.Default.Mic, contentDescription = "Voice input", tint = Color(0xFF246BFD))
                    }
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("মেসেজ লিখুন...") },
                        maxLines = 4,
                        shape = RoundedCornerShape(24.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text)
                    )
                    IconButton(
                        onClick = { sendMessage() },
                        enabled = !busy && draft.isNotBlank(),
                        modifier = Modifier.background(Color(0xFF246BFD), CircleShape)
                    ) {
                        Icon(Icons.Default.Send, contentDescription = "Send", tint = Color.White)
                    }
                }
            },
            containerColor = Color(0xFFF5F8FF)
        ) { padding ->
            if (showLiveVoice) {
                LiveVoiceScreen(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    onClose = { showLiveVoice = false },
                    onMicClick = { permissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO) }
                )
            } else Column(Modifier.fillMaxSize().padding(padding)) {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(messages) { message ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = if (message.role == "user") Arrangement.End else Arrangement.Start
                        ) {
                            Surface(
                                color = if (message.role == "user") Color(0xFF246BFD) else Color.White,
                                shape = RoundedCornerShape(18.dp),
                                shadowElevation = 1.dp,
                                modifier = Modifier.widthIn(max = 310.dp)
                            ) {
                                Text(
                                    message.content,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                    color = if (message.role == "user") Color.White else Color(0xFF1B2A49),
                                    lineHeight = 21.sp
                                )
                            }
                        }
                    }
                    if (busy) item { Text("Maya লিখছে…", color = Color.Gray, fontSize = 13.sp) }
                }
                if (error.isNotBlank()) {
                    Text(error, color = Color(0xFFB3261E), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp))
                }
            }
        }

        if (showSettings) {
            AlertDialog(
                onDismissRequest = { showSettings = false },
                title = { Text("Cloud AI Settings") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("OpenAI-compatible API ব্যবহার করুন। নিজের API key নিরাপদে দিন।", fontSize = 12.sp, color = Color.Gray)
                        OutlinedTextField(endpoint, { endpoint = it }, label = { Text("Chat Completions URL") }, singleLine = true)
                        OutlinedTextField(model, { model = it }, label = { Text("Model") }, singleLine = true)
                        OutlinedTextField(apiKey, { apiKey = it }, label = { Text("API Key") }, singleLine = true)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        prefs.edit().putString("endpoint", endpoint.trim())
                            .putString("model", model.trim())
                            .putString("gemini_api_key", apiKey.trim()).apply()
                        showSettings = false
                        error = ""
                    }) { Text("Save") }
                },
                dismissButton = { TextButton(onClick = { showSettings = false }) { Text("Cancel") } }
            )
        }
    }
}

 
@Composable
private fun LiveVoiceScreen(
    modifier: Modifier = Modifier,
    onClose: () -> Unit,
    onMicClick: () -> Unit
) {
    val transition = rememberInfiniteTransition(label = "maya_voice_orb")
    val pulse by transition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(tween(1800), RepeatMode.Reverse),
        label = "orb_pulse"
    )
    val glow by transition.animateFloat(
        initialValue = 0.20f,
        targetValue = 0.48f,
        animationSpec = infiniteRepeatable(tween(1800), RepeatMode.Reverse),
        label = "orb_glow"
    )

    Box(modifier = modifier.fillMaxSize().background(Color(0xFFF5F8FF))) {
        IconButton(
            onClick = onClose,
            modifier = Modifier.align(Alignment.TopStart).padding(12.dp)
                .background(Color.White, CircleShape)
        ) {
            Icon(Icons.Default.Close, contentDescription = "Close Live Voice", tint = Color(0xFF18345F))
        }

        Column(
            modifier = Modifier.align(Alignment.Center).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(26.dp)
        ) {
            Text("Maya Live", fontSize = 27.sp, fontWeight = FontWeight.Bold, color = Color(0xFF172B55))
            Text("আপনার কথা শুনতে প্রস্তুত", color = Color(0xFF71809B), fontSize = 15.sp)

            Box(
                modifier = Modifier.size(270.dp).graphicsLayer {
                    scaleX = pulse
                    scaleY = pulse
                },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier.size(260.dp).background(
                        Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF72B7FF).copy(alpha = glow),
                                Color(0xFF246BFD).copy(alpha = glow * 0.42f),
                                Color.Transparent
                            )
                        ),
                        CircleShape
                    )
                )
                Box(
                    Modifier.size(190.dp)
                        .border(1.dp, Color(0xFF83B8FF).copy(alpha = 0.55f), CircleShape)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(Color(0xFF8BD4FF), Color(0xFF347BFF), Color(0xFF1746B8))
                            ),
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.GraphicEq, contentDescription = "Maya voice orb",
                        tint = Color.White, modifier = Modifier.size(76.dp))
                }
            }

            Text("মাইক্রোফোনে চাপ দিয়ে কথা বলুন", color = Color(0xFF526783), fontSize = 14.sp)
            IconButton(
                onClick = onMicClick,
                modifier = Modifier.size(76.dp).background(Color(0xFF246BFD), CircleShape)
            ) {
                Icon(Icons.Default.Mic, contentDescription = "Start voice input",
                    tint = Color.White, modifier = Modifier.size(34.dp))
            }
            Text("Live Voice interface preview", color = Color(0xFF9AA8BC), fontSize = 11.sp)
        }
    }
}
