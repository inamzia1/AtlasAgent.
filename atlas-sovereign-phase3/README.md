# Atlas Sovereign 0.3.0 · Voice assistant for Android

Atlas starts on Home. Tap the microphone to give one English command or turn on **Voice standby** while the app is open and the phone is unlocked. Grant microphone and notification permissions. Wait for the wake prompt, say **Atlas**, pause for “Yes?” or a tone, then say your command. When standby is on you can use other apps. Stop it from the ongoing notification or by saying “Atlas”, pausing and saying “stop listening”. This is an opt-in microphone foreground service, with no automatic start at boot or after being killed. Android can interrupt it. Continuous local speech recognition uses battery. Standby does not identify who is speaking. Unlock the screen for commands. Spoken replies require an installed offline English Android TTS voice.

## Commands

- “What time is it?”, “Battery level”, “Next step”, “Open calculator”, “Open camera”, “Open calendar”, “Open clock”, “Open messages”, “Open settings”, “Open Wi-Fi settings”.
- “Pause music”, “Resume music”, “Next track”, “Previous track” send a playback control to the current Android media session. Your player must support the command.
- “Read my notifications” or “Read my messages” speaks up to three active items. “Read latest message” or “Read message two” selects one. To issue a second command in standby, say “Atlas” again and wait for the response.
- “Reply I will be there soon” drafts a reply to a recently selected item. “Dismiss it” prepares removal from the notification shade. Review the conversation and exact text in Atlas and tap to confirm. A draft expires after 90 seconds or if its notification changes. Check speech recognition carefully, especially names and numbers. The originating app handles delivery. Some apps offer no compatible text reply action.
- “Ask” followed by a question uses the optional local language model while Atlas is in front. The model cannot issue commands. When Atlas is behind another app, requests to launch other apps use an Android notification and a tap in Atlas.
- Open **Inbox** and grant Android notification access only if you want this feature. Android grants broad notification access to a listener. Select the supported apps you want Atlas to use. No apps start selected. It reads current notifications, not old messages or contacts. Optional announcements name the app while unlocked in standby. Listening and spoken replies may be heard by other people nearby. Filters hide some sensitive alerts including likely one-time codes, but are imperfect. Turn off access in Android Settings to revoke it.

## Planning and decisions

**Tools → Plans** stores up to 24 local checklists with up to 12 steps each. Save, check off, revise or delete them. “Next step” reads the first unfinished step of the newest unfinished plan. **Tools → Decide** compares two options using your ratings and priorities. Ratings are from 1 to 5, where higher is better. Each score is the sum of importance times rating. A tie is reported without choosing a winner. It flags results sensitive to one point of change. The scorecard and chats last for this activity session. Saved plans remain in app-private storage until deleted or uninstalled.

**Chat → Auto** routes English requests, with manual Chat, Plan and Compare overrides. Basic arithmetic and equation checking in Auto run locally without a language model. Other requests require a compatible GGUF model. You can edit a generated checklist before saving it. Format checks identify missing parts, repetition and possible truncation. If the model provides multiple labeled choices in a recommendation, Atlas withholds the inconsistent draft and offers the scorecard. This only catches explicit repeated labels. Review answer runs the same model again on the last question and reply. Reviews may be wrong and cannot check outside sources. No generated text or notification content executes as instructions.

## Model setup

Offline command recognition uses the bundled Vosk small English US 0.15 model. No API key, account or cloud backend is needed. For open-ended questions, choose **Setup → Model → Open model download** in a browser, then import the GGUF file. The recommended model is Qwen2.5 0.5B Instruct Q4_K_M (about 491 MB), SHA-256 74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db. Publisher https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF. The model is small and may be slow or inaccurate. CPU inference is limited to 2 GiB models, subject to available memory. Only import trusted compatible decoder-only instruct models. No network, accessibility, SMS or contacts permission is requested.

## Build and tests

Android 12 or later, ARM64 or x86-64. Debug signing may differ from prior builds. If Android reports a signature conflict, preserve your data before choosing to uninstall. Uninstalling erases Atlas data. This is a development build.

Use JDK 21, Gradle 8.11.1, Android SDK 35, NDK 27.2.12479018 and CMake 3.22.1. The build downloads pinned llama.cpp b6000 (4762ad7316dcdec20016ab5985fb46a27902204d, MIT), Vosk English model (Apache 2.0, SHA-256 checked), Vosk Android and JNA. The workflow in the repository builds the app, checks its permissions and signatures, then runs instrumented tests with synthetic speech, an app-local messaging fixture and the publisher's GGUF. No message is sent to a contact.

    bash scripts/fetch-runtime.sh
    bash scripts/fetch-voice.sh
    gradle :core:test :app:assembleDebug :app:assembleDebugAndroidTest

The emulator cannot establish microphone accuracy, battery cost, app compatibility or background reliability on your phone.
