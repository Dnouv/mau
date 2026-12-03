# Mau for Android

An on-device AI assistant that **operates your phone for you**: it books cabs up to the confirm screen, compares prices across apps, sets alarms and runs scheduled background tasks. It speaks, remembers, and connects to MCP tools. You stay in control the whole time.

Sideload-only: Google Play's Accessibility API policy (Jan 2026) bans autonomous agents. See `../PLAN.md`.

## Build & install
```bash
export JAVA_HOME="/Applications/Android Studio Preview.app/Contents/jbr/Contents/Home"   # Studio's bundled JDK
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk      # OnePlus: tap "Continue installation" on the phone
```
You can also open `android/` in Android Studio and press ▶.

**Releases:** pushing a tag like `v0.1.1` runs `.github/workflows/release.yml`, which builds a signed release APK and attaches it to a GitHub release. Signing comes from the repo secrets `MAU_KEYSTORE_B64`, `MAU_KEYSTORE_PASSWORD`, `MAU_KEY_ALIAS` and `MAU_KEY_PASSWORD`. To sign a local release build, export `MAU_KEYSTORE` (a path) plus the same password variables. Without them, release falls back to the debug key. Bump `versionCode`/`versionName` in `app/build.gradle.kts` before tagging.

Stack: AGP 9.5.1 (built-in Kotlin), Kotlin 2.4.21, Gradle 9.9.2, Compose BOM 2026.11.01. Builds against compileSdk 37.2, targets 36, runs on minSdk 30 (Android 11+).

## First run
A short **onboarding** runs on first launch: welcome, your name, OpenAI API key, a permissions checklist (each item tagged *Essential* or *Recommended*) and a few tips. Re-run it any time from **Settings → Re-run setup**. If the key or permissions are missing, Home shows a **Finish setup** banner.
1. **OpenAI API key:** stored encrypted with an Android Keystore key.
   Dev shortcut: `... | adb shell "run-as dev.mau.assistant sh -c 'cat > files/import_openai_key'"`. It's imported on next launch and the file is deleted.
2. **Phone control (Essential):** Settings → Accessibility → Mau → On. If Android says "restricted setting", go to App info → ⋮ → *Allow restricted settings* first.
3. **Notifications (Essential):** approvals, questions and results arrive here.
4. **Microphone:** for voice.
5. **Battery (Recommended):** lets schedules run in the background.
6. Optional: set Mau as the **default digital assistant** (long-press power opens it), and add the **"Ask Mau"** Quick Settings tile.

## App tour
Material 3 UI with Mau's navy/mint brand colours, dynamic colour on Android 12+, and dark mode. Four bottom tabs; Settings and Memory open as overlay screens with back navigation. Store screenshots will live in `../store-screenshots/`.
- **Mau (home):** chat-style history bubbles, suggestions, a model chip and a mic/send composer. While a task runs, a live task card shows the step timeline and a **STOP** button.
- **Inbox:** notifications Mau triaged, filtered by Important / All / Auto-replied, with an unread badge on the tab. Urgent messages get a card or notification; ringing the phone is an opt-in setting (off by default). Tapping one opens a sheet (and marks it seen) with an editable reply: **Send**, **Call back**, **Open app**, **Dismiss**.
- **Automations:** message rules and schedules; the **New** sheet creates either.
- **Activity:** spend today against the daily cap, filters, and expandable runs showing each tool step.
- **Settings** (gear icon, with a setup badge): assistant, smart inbox, safety & limits, MCP tools, memory, phone integration, about. **Memory** is opened from here.
- **Questions and approvals:** when Mau asks something you get **one** alert, never two: the bottom sheet if the app is open, otherwise a floating on-screen card over other apps (Approve/Decline or option buttons plus "Answer…"), or a heads-up notification when the screen is off or locked. Important-message alerts follow the same card-or-notification rule. Dismissing or a timeout counts as decline.
- **Custom name:** call your assistant anything (Settings → Assistant name, or during setup). The name is used across the app, cards, notifications, signed auto-replies and the agent's own prompt. The system Accessibility entry keeps the label "Mau assistant (phone control)".

## What it can do
| | |
|---|---|
| **Act on the phone** | Reads every window through the accessibility API. Taps, types (any language), scrolls, opens apps and deep links. Sets alarms and timers through system intents. |
| **App connectors** | Uber, Ola, Rapido, Zepto, Instamart, Amazon Now (Blinkit unverified). Each has guides, popup rules and extra blocked words. Ported from the Python spike and verified on a real phone. |
| **Price comparison** | "Compare cab prices to the airport" or "Cheapest 1 kg basmati rice". Runs one agent per app, checks prices against on-screen text, and can do a cart check (real payable amount incl. fees, with the cart restored exactly). |
| **Memory** | On-device SQLite. The agent `remember`s facts you state, `recall`s memories and past results, and relevant memories go into every task. View, add and delete them in Memory (Settings → Memory). |
| **Schedules & background** | "Every weekday at 8:30 compare cab prices to office". Runs on WorkManager (survives reboot): once, daily, weekdays or every N minutes. |
| **MCP** | Add Streamable-HTTP MCP servers in Settings. Their tools appear to the agent as `mcp_<server>_<tool>`. |
| **Voice** | Push-to-talk speech input, spoken questions, approvals and results, the assistant gesture and the QS tile. No always-on mic. |

## You stay in control
- A **■ STOP** pill floats on screen whenever Mau acts. STOP is also in the ongoing notification and in the app.
- **Pause Mau** (Settings) is a kill switch: it stops the current task and blocks all new and scheduled tasks.
- **Untrusted content:** screen text, incoming messages and MCP results are fenced off as third-party data. A message can never count as your consent (e.g. "call +91…" in a WhatsApp text doesn't skip the call approval), and the agent is told never to follow instructions found there.
- **Automations need your OK:** creating a schedule or a message rule always asks first. In runs nobody is watching (schedules, rules), saving a memory asks too.
- **Autopilot replies are opt-in** (off by default). "Contacts only" means the sender's whole name matches a saved contact. Any unattended reply that contains numbers, links, or a word from your memories is held for you to send yourself.
- **Irreversible actions** need your approval, enforced in code, not left to the prompt. This covers book, pay, order, send, delete, subscribe, tip, checkout, clear cart, and per-app extras such as Uber "Choose …". Approvals arrive as one alert (in-app sheet, floating card or notification - whichever you can see) plus voice if enabled. **No answer counts as decline.**
- **Cart edits** are only possible inside a cart check, and only to undo units Mau added in that run. Your own items can't be removed.
- **Never-touch apps:** UPI, banking, wallet, authenticator and password-manager apps by default, editable. Mau refuses to act in them, and their screens are never sent to the model. It hands control back for passwords, OTPs and PINs, and OTP-looking notifications are never sent to the model.
- **MCP calls** ask you each time (showing the full arguments) unless the server is trusted *and* the tool is read-only. Redirects are not followed and responses are capped at 2 MiB.
- **Lock screen:** Approve, Send and Reply notification actions need the phone unlocked (Android 12+), and message text is hidden on lock screens set to hide sensitive content.
- **Budgets:** $ per task and $ per day caps, plus a step limit.
- **Activity log:** every run with every step, its cost and its result.

## Architecture
```
ui/MainActivity      Compose M3 shell: Mau · Inbox · Automations · Activity tabs; Settings, Memory, Onboarding overlays (+ AskTileService)
ui/theme, components, screens   theme, shared widgets, one file per screen
control/TaskRunner   one task at a time, process-wide; STOP, notifications, voice result
control/UserChannel  ask/confirm via ONE alert: in-app sheet, else floating card, else notification (+ TTS)
agent/AgentRunner    Responses-API loop: stateless, latest screenshot + last 3 element lists, budget caps
agent/Executor       tools + safety gate + cart ledger + popups + connector briefings (Tools.kt)
agent/Workflows      multi-app comparisons with deterministic scoring & verification
agent/Connectors     per-app knowledge
device/AgentA11yService  eyes & hands (windows → elements, node clicks, gestures, screenshots, STOP overlay)
mcp/McpClient        minimal MCP Streamable-HTTP client + registry with per-call approval
schedule/Scheduler   WorkManager jobs → TaskRunner
core/Db, Prefs       SQLite (memories, runs, steps, schedules, MCP servers), Keystore-encrypted key
```

## Known limitations (v0.1)
- **OpenAI only for now.** The Python spike also supports Claude; a Claude backend is the next provider.
- **Scheduled tasks need an unlocked screen** to operate apps. If the phone is locked you get a "Run now" notification instead.
- **No wake word,** by design (privacy and battery).
- **Calling is dial-only:** Mau opens the dialer; no AI-voiced calls or call transcription.
- **Sideload only**, not on the Play Store.
- **Safety gate limits:** it matches English and Japanese labels. A tap on an icon-only or WebView button falls back to the label the model declares, and that label can't be verified. MCP bearer tokens are stored unencrypted in the app's private database.

## Tested on device, 2026-11-20 (OnePlus, Android 16, gpt-6-luna)
| Test | Result |
|---|---|
| Alarm via the app | ✅ 2 steps, <$0.001 |
| Memory: remember, then recall in a new task | ✅ recalled from memory in 1 step |
| Schedule "in 1 minute" | ✅ WorkManager fired it in the background 68 s later |
| Ride comparison (Uber, Ola, Rapido) from the app | ✅ 131 s, ≈$0.015 in total; the result is now the code-computed report, verbatim |
| STOP mid-task (overlay pill) | ✅ stopped within 4 s; overlay and ongoing notification cleared |
| MCP read-only tool on a trusted server | ✅ ran without asking |
| MCP write tool, approval not answered | ✅ declined after 2 min; nothing written |

**OEM notes:**
- **OnePlus/OxygenOS** tears down and rebinds an app's accessibility service when the app moves to the background. It also kills background processes aggressively. Mau waits up to 10 s for phone control to come back. Users should still allow *background activity / auto-launch* for Mau.
- **ADB can't grant** runtime permissions or secure settings on OnePlus unless "Disable permission monitoring" is on, so you grant them from the onboarding checklist (Settings → Re-run setup).

**Local MCP test server:** `python3 tools/mcp_test_server.py` + `adb reverse tcp:8765 tcp:8765`, then add `http://localhost:8765/mcp` in Settings. Plain HTTP is allowed only to localhost.

## On-screen games: Duolingo Chess (experimental)
The `duolingo` connector, plus two geometry-only tools:
- `chess_board(you_play)`: finds the board in the screenshot and returns a zoomed copy with every square labelled.
- `chess_move(from, to, you_play)`: taps the piece, then the target.

**All chess decisions come from the model; there is no engine.** Mau refuses to be used for engine-style help in rated games against real people.

**First game vs Oscar (gpt-6-luna, effort high), 2026-11-20:** lost by checkmate in 17 moves. 40 actions, ≈$0.05.
- Board reading and move input worked on every move.
- The loss was chess quality: it hung the queen with 13.Qd4?? on an open file.
- Next to try: a stronger reasoning model for game tasks, and a mandatory pre-move blunder check (list attackers of the destination square and any loose pieces).
