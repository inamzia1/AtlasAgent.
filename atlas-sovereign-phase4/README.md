# Atlas Sovereign 0.4.0 · Voice assistant and source editor for Android

The launcher name is **Atlas Studio**. This version uses a separate application ID so older Atlas builds and their data can stay installed. Import your model again and grant only the permissions you need. Turn off standby in the older app before using the microphone in this one.

Atlas starts on Home. Tap the microphone to give one English command or turn on **Voice standby** while the app is open and the phone is unlocked. Grant microphone and notification permissions. Wait for the wake prompt, say **Atlas**, pause for “Yes?” or a tone, then say your command. When standby is on you can use other apps. Stop it from the ongoing notification or by saying “Atlas”, pausing and saying “stop listening”. This is an opt-in microphone foreground service, with no automatic start at boot or after being killed. Android can interrupt it. Continuous local speech recognition uses battery. Standby does not identify who is speaking. Unlock the screen for commands. Spoken replies require an installed offline English Android TTS voice.

## Edit Atlas on your phone

1. Open **Code studio** on Home or say “Open code studio” with Atlas in front. **Files** opens Kotlin sources from this build. Pick a file and select the exact lines you want replaced. Without a selection Atlas appends a new top-level function. The default file is MyFunctions.kt.
2. After importing a local model, enter one request such as “Write a Kotlin function named doubleValue that doubles an Int.” Tap **Draft new function** or **Draft replacement**. For manual edits use **Review edit**. Read the before and after lines, keep editing if necessary, then save. Drafts can contain errors. Atlas saves a local working copy and up to 12 recent revisions per file. Use **Undo save** to revert. Export before changing versions. Revisions are tied to the original file contents.
3. For an immediate change, tap **Add a voice reply → Try the example → Preview voice reply → Save and activate**. Try saying “study time” after the wake prompt. The file CustomReplies.kt contains the exact approved text pairs. Up to 60 plain responses are supported. They cannot replace built-in commands or execute generated code. This works without a language model.
4. For compiled behavior, save all edits and choose **Export project ZIP**. Extract it to an empty directory and follow the build commands below. Or use **GitHub editor** to copy one saved file and open the public project. Review any changes already on GitHub, paste, review and commit. The Phase 4 workflow builds commits to the main branch. Check the tests and download the APK artifact. You install the new version yourself. Atlas never publishes or installs a draft automatically. Keep data and private details out of public source code.

## Learn from code

Under **Code studio → Learn**, enter useful examples and corrections. Mark failed approaches as mistakes to avoid. Atlas retains up to 2,000 personal entries, and uses keyword scoring to include the three most relevant matches when drafting. This is retrieval from a local notebook. Model weights stay unchanged. Use **Study now** to index syntax and short declarations from five JetBrains Kotlin reference pages on GitHub. **Background study** requests a daily refresh while charging on an unmetered connection. Android chooses the time. Reopen Atlas once after restarting the phone to restore the job. Previous entries survive connection failures. Turn off the switch and clear web notes to remove the index. No web content is executed. The exported project excludes notes, model files and screen readings.

## Read a screen and edit selected text

Tap **Read screen → Capture one screen**, approve sharing and select the app or switch to it within 4.5 seconds. Return to Atlas. You can also pick a screenshot. Atlas uses bundled Latin-script OCR. Results may be inaccurate. Protected windows, including Studio, may be blank. A filter suppresses some sensitive text but cannot identify every private detail. Avoid sharing sensitive screens. The reading clears after two minutes, screen-off or closing Studio. Manually copied text, edits and excerpts sent to Code can outlast it. You can rewrite the reading with the local model, restore the original text, copy it or tap **Share text** to choose a destination yourself. To work from an error, check the text, tap **Use in code request**, add the change you want and review the draft.

In another compatible app, select text and open **Edit with Atlas** from Android’s text menu. Edit by hand, choose a transformation or ask the imported local model. **Replace selection** returns the text to the calling editor. Some apps expose only read-only text or omit this action. You can also share plain text to **Edit with Atlas** and copy the result. Atlas has no general tapping or continuous screen monitoring facility.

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

Offline command recognition uses the bundled Vosk small English US 0.15 model. No API key, account or cloud backend is needed. For open-ended questions, choose **Setup → Model → Open model download** in a browser, then import the GGUF file. The recommended model is Qwen2.5 0.5B Instruct Q4_K_M (about 491 MB), SHA-256 74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db. Publisher https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF. The model is small and may be slow or inaccurate. CPU inference is limited to 2 GiB models, subject to available memory. Only import trusted compatible decoder-only instruct models. This build adds Internet and network-state permissions for optional study, and a media projection foreground service for one screen capture. It has no accessibility service, SMS permission or contacts permission.

## Build and tests

Android 12 or later, ARM64 or x86-64. Debug signing may differ from prior builds. If Android reports a signature conflict, preserve your data before choosing to uninstall. Uninstalling erases Atlas data. This is a development build.

Use JDK 21, Gradle 8.11.1, Android SDK 35, NDK 27.2.12479018 and CMake 3.22.1. The build downloads pinned llama.cpp b6000 (4762ad7316dcdec20016ab5985fb46a27902204d, MIT), Vosk English model (Apache 2.0, SHA-256 checked), Vosk Android and JNA. The workflow in the repository builds the app, checks its permissions and signatures, then runs instrumented tests with synthetic speech, an app-local messaging fixture and the publisher's GGUF. No message is sent to a contact.

    bash scripts/fetch-runtime.sh
    bash scripts/fetch-voice.sh
    gradle :core:test :app:assembleDebug :app:assembleDebugAndroidTest

The Android tests cover source edits, export, undo, a real generated Kotlin draft, local OCR on rendered text, scheduler registration, a downloaded documentation fixture and the Android text-return contract. They do not determine the quality of each generated patch, physical microphone accuracy, screen-sharing consent on your device, long-term scheduling, battery cost or compatibility with every app.
