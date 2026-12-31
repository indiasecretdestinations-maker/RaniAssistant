# Maya Assistant

A fresh Android assistant project built from scratch.

## Phase 1
- Jetpack Compose Android app foundation
- Bengali-first multilingual chat UI
- User-configurable OpenAI-compatible cloud API endpoint, model, and API key
- Conversation history saved locally on the device
- Voice input entry point (Android speech recognizer)

## Build
Open this repository in Android Studio and let Gradle sync. Use JDK 17 and Android SDK 35 or newer.

## Cloud API
In the app's Settings, enter an OpenAI-compatible chat-completions endpoint, model name, and your own API key. API keys are stored in app-private preferences on the device. Do not commit real API keys.

## Status
Starter implementation. Test on a physical Android device before treating any feature as production-ready.
