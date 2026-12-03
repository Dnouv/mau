# MAU: Mobile-Use AI Agent, Research & Build Plan

_Drafted 2026-11-20. Market facts come from web research done the same day. Re-check anything marked (verify) before relying on it._

---

## 1. What it should do

The user speaks a goal. The agent works out what is missing, asks for it, then carries out the task across the phone's own apps. It stops for confirmation before any irreversible step.

| Example | Missing info it asks for | Irreversible step |
|---|---|---|
| "Set an alarm for 6:30" | Days to repeat? Label? (optional) | none |
| "Book me a cab" | Destination? Ride type? Pickup if not current location | Tapping **Confirm/Request** |
| "Order more of the detergent I usually buy" | Which product or size if it's ambiguous, which store | Tapping **Place order / Pay** |

---

## 2. Is anyone doing this already?

**Yes. As of late 2026 the platform owners are the ones winning, and the startups are still struggling.**

### Platform / OEM agents (the real competition)
- **Google: Gemini "screen automation" / Gemini Intelligence.** Announced at the Android Show (I/O Edition) in May 2026. It runs multi-step tasks in a background virtual screen, starting with food, grocery and rideshare (Uber, Lyft, DoorDash, Uber Eats, Starbucks...). Purchases need confirmation. A leaked list shows **134 supported apps**, but only on **2026 Galaxy S/Z/Tab S flagships running Android 17**, with Pixel to follow (verify). Google also offers **AppFunctions**, structured "tools" that apps expose to agents, described as Android's on-device MCP. Uber was one of the launch integrations.
- **Apple: the new Siri on App Intents.** Personal context, on-screen awareness and in-app actions are tied to the iOS 27.x cycle. They only work in apps whose developers adopt App Intents / App Schemas. No GUI driving.
- **ByteDance: Doubao Phone Assistant** (ZTE Nubia, Dec 2025). This is the closest thing to what you describe: a system-level GUI agent. **WeChat, Alipay, Taobao, Meituan, Pinduoduo and DiDi blocked it within hours.** Some users even got logged out or flagged. As of 2026 those apps still refuse it, and WeChat is pushing an "agent-to-agent" API on its own terms instead.

### Startups / devices
- **Rabbit R1 (LAM).** The hardware still sells, but the promised "Large Action Model" was never really delivered. It's widely seen as a flop, and Humane's AI Pin is dead.
- **AGI Inc.** showed an Android app at CES 2026 that drives any app through accessibility. It's still in private beta.

### Open source (good for learning and prototyping)
| Project | Approx. stars | Notes |
|---|---|---|
| Open-AutoGLM (Zhipu) | ~26k | Phone-agent model plus framework, ADB-driven, docs mostly in Chinese |
| Droidrun → **Mobilerun** | ~10k | LLM-agnostic, now has a commercial cloud offering |
| Mobile-Agent (Alibaba) | ~9k | Research framework |
| minitap **mobile-use** | ~3.4k | Android + iOS, LangGraph-based, strong AndroidWorld results |

Benchmarks: top agents now score **>90% on AndroidWorld** (116 tasks, 20 simple apps), which is basically saturated. Harder benchmarks such as MobileWorld (agent-user interaction, MCP) score much lower.

### Why isn't any of this mainstream yet?
1. **Distribution is gated (the biggest reason).**
   - **iOS:** a third-party app cannot control other apps. Full stop. Only App Intents/Shortcuts are allowed.
   - **Android / Google Play:** since **28 Jan 2026** the Accessibility API policy says _"any use of the API that enables an app to autonomously initiate, plan, and execute actions or decisions is prohibited."_ So a Play-Store GUI agent is effectively banned. Android 17 also narrows accessibility to genuine disability tools, and Advanced Protection Mode turns it off for other apps.
   - Only OEMs and Google (system privileges, virtual displays, AppFunctions execution) can ship this at scale.
2. **App owners fight back.** Agents bypass ads, upsells and data collection, which is the attention economy apps live on. Fraud and risk systems flag accessibility-injected input as bot activity (see Doubao). ToS often forbid automation.
3. **Reliability compounds.** At 95% per step, a 20-step flow succeeds about 36% of the time. Real apps throw pop-ups, promos, A/B layouts, login walls, OTPs, CAPTCHAs, and `FLAG_SECURE` screens that can't be screenshotted.
4. **Latency.** Each step costs 1–4 s of model time. A cab booking takes 10–25 steps, so 30–90 s total, which is often slower than doing it yourself.
5. **Trust and liability.** People won't let an agent pay unattended. Asking for confirmation keeps them safe but removes some of the magic.
6. **Cost.** Vision and UI-tree tokens on every step add up for a free consumer app.

**Takeaway:** a general "do anything" consumer agent on the Play Store is a fight against Google's policy, against Google's own product, and against app owners. The viable niches:
- **Personal / power-user / open-source agent**, sideloaded. Policy doesn't bite, and you control the device.
- **Regional or vertical focus** where Gemini's app list is thin, such as local cab, food and grocery apps or a specific language.
- **Accessibility-first or elder-care assistant.** Policy-adjacent, but there's a strong mission case. Read the Play policy carefully.
- **B2B: QA and testing automation** on emulators or device farms (what Mobilerun and Maestro sell). No policy issue there.
- **OEM partnership** to get system privileges.

---

## 3. Core architecture idea: "API first, GUI last"

Most of the time, the smart move is to **avoid GUI automation**. Use the most deterministic channel that exists:

```
Tier 0  Android Intents / system APIs   alarm, timer, calendar, call, SMS, navigation, settings
        e.g. AlarmClock.ACTION_SET_ALARM  ← "set an alarm" needs ZERO screen driving
Tier 1  Deep links                      uber://?action=setPickup&dropoff[...]  → opens Uber pre-filled
                                         shopping app search URLs, maps, music, etc.
Tier 2  AppFunctions                    structured app-exposed tools (when available to 3rd parties: verify
                                         permission, EXECUTE_APP_FUNCTIONS may be privileged-only)
Tier 3  Cached "playbooks"              recorded successful UI flows, replayed step by step and checked
                                         against the live screen, LLM repairs only on mismatch
Tier 4  Open-ended GUI agent            accessibility tree + screenshot → LLM → tap/type/scroll loop
```

The router always picks the lowest tier that can finish the task. Tiers 0–1 make the common requests instant and 100% reliable. Tiers 3–4 handle everything else.

---

## 4. System architecture

```
┌──────────────────────────── Android app (Kotlin) ─────────────────────────────┐
│                                                                                │
│  Voice layer          Conversation UI         Floating overlay                 │
│  (push-to-talk/wake,  (chat + clarifying Qs)  (progress, live step, STOP btn,  │
│   STT, TTS)                                    confirm sheet)                  │
│        │                       │                        ▲                      │
│        ▼                       ▼                        │                      │
│  ┌────────────────────── Agent Runtime (on device) ─────┴──────────────────┐  │
│  │ Session/state machine · safety gate · step budget · cancel/timeout     │  │
│  └───────┬───────────────────────┬──────────────────────────┬─────────────┘  │
│          ▼                       ▼                          ▼                │
│   Executors                Observer                    Local stores          │
│   • IntentExecutor         • A11y tree → compact       • User profile/prefs  │
│   • DeepLinkExecutor         JSON (ids, text, bounds,    (home/work, cab type,│
│   • AppFunctionsExecutor     clickable, editable)        favorite stores)    │
│   • GuiExecutor            • Screenshot (A11y           • Playbook cache      │
│     (AccessibilityService    takeScreenshot API30+)    • Encrypted secrets   │
│      click/setText/scroll/ • PII redaction before        (never sent to LLM) │
│      gestures, open app)     upload                                          │
└──────────────────────────────────┬─────────────────────────────────────────────┘
                                   │ HTTPS / WebSocket (streamed)
┌──────────────────────────────────▼─────────────────────────────────────────────┐
│ Backend (thin)                                                                 │
│  • LLM gateway: keys off-device, rate limits, model routing, prompt caching    │
│  • Planner / slot-filler      • GUI step-policy        • Verifier              │
│  • Skill registry (intents, deep-link templates, playbooks per app+version)    │
│  • Trajectory store (opt-in, redacted) → eval set + playbook mining            │
│  • Telemetry: success rate per app/task, steps, latency, cost                  │
└────────────────────────────────────────────────────────────────────────────────┘
```

### 4.1 Agent loop (per task)
1. **Understand.** Turn the utterance into a `TaskSpec` with an intent, filled slots and missing slots. Example: `book_ride{dest:?, pickup:current, ride_type:pref|?}`.
2. **Clarify.** Fill missing required slots from the profile first. If they're still missing, use the `ask_user` tool, spoken and shown as chips. Keep it to about 2 questions.
3. **Route.** Pick a tier (§3) from the skill registry.
4. **Execute loop** (tiers 3–4):
   - `observe` → compact a11y tree, plus a screenshot with numbered boxes (set-of-marks)
   - `decide` → one tool call: `tap(id)`, `type(id,text)`, `scroll(dir)`, `back`, `home`, `open_app(pkg)`, `wait(ms)`, `ask_user(q)`, `request_confirmation(summary)`, `done(result)`, `fail(reason)`
   - `act` → GuiExecutor
   - `verify` → did the screen change as expected? If not, retry, recover, or escalate to a stronger model
5. **Confirm gate.** Any action tagged irreversible (pay, book, send, delete, place order) is detected from button text/role plus a per-app blocklist. The agent must call `request_confirmation` with a summary such as "Uber Go to Airport, ₹420, ETA 6 min — Book?". The runtime **refuses** the tap until the user approves. This rule is enforced in code, not left to the prompt.
6. **Report and learn.** Speak the result. If the run succeeded, store the trajectory as a candidate playbook.

### 4.2 Model strategy
Use a strong model to plan and recover, and a fast model for routine steps. With the current Claude lineup (other vendors' models work the same way; Gemini 3.5 Flash has built-in mobile computer use):

| Role | Suggested model | Why |
|---|---|---|
| Intent parse, slot filling, routing | `claude-haiku-5-5` ($0.10/$0.50 per MTok) | Cheap, fast, structured output |
| GUI step policy (default) | `claude-sonnet-5-5` ($2/$10) | Good vision and grounding at reasonable latency |
| Stuck / recovery / novel app | `claude-opus-5-5` ($4/$20) | Escalate only when the verifier says we're stuck |
| Playbook replay check | `claude-haiku-5-5` | "Does this screen match step N?" |

Use **custom tools** (tap/type/scroll on element IDs) instead of a desktop computer-use tool. Element-ID actions from the a11y tree are far more reliable than pixel coordinates on phones. Keep coordinates as a fallback for Canvas/Flutter/WebView screens. Cache the system prompt and tool definitions.

Rough per-step cost: about 5k input tokens plus 300 output. That's ~$0.01–0.02 per step on Sonnet and ~$0.001 on Haiku, so a 15-step booking costs about $0.05–0.25 before caching (estimate; measure it).

### 4.3 Key Android implementation details
- **AccessibilityService** (`canPerformGestures`, `canRetrieveWindowContent`, `canTakeScreenshot`) is the GUI executor. Sideloaded apps on Android 13+ hit "restricted settings": the user must allow it manually from App Info.
- **Foreground-only.** A third-party agent drives the real screen, so the user watches it work. Background virtual-display execution (what Gemini does) needs system privileges.
- **Overlay** (`SYSTEM_ALERT_WINDOW`) shows a big STOP button at all times. A volume-key long-press also aborts.
- **Text entry:** prefer `ACTION_SET_TEXT`. Fall back to a custom IME for apps that ignore it.
- **`FLAG_SECURE` screens** (banking, payment PIN) return black screenshots. The agent hands control to the user there, which is the right behavior anyway.
- **Credentials/OTP:** never type passwords or read OTPs automatically in v1. Hand off to the user.
- **iOS:** out of scope for an on-device product. App Intents/Shortcuts only, or tethered XCUITest for dev and testing.

---

## 5. Build plan (phased)

### Phase 0: Spike (1–2 weeks). Prove the loop on a laptop
- Emulator plus a real phone over **ADB**, with a Python host loop using `uiautomator2` (or start from minitap mobile-use / Mobilerun to save time).
- 3 golden tasks: set an alarm (via intent and via GUI, to compare), book Uber **up to the confirm screen**, add a product to a cart.
- Measure success rate, steps, latency and cost per task.
- **Exit:** ≥80% success on the 3 tasks over 10 runs each.

### Phase 1: On-device MVP (3–5 weeks)
- Kotlin app: AccessibilityService executor, observer (tree compaction plus screenshot), overlay with STOP, voice in/out.
- Tier 0 intents: alarm, timer, calendar event, call, SMS, navigation.
- Tier 1 deep links: Uber/Ola/Lyft, maps, one shopping app.
- Backend LLM gateway, slot-filling dialogue, **hard confirmation gate**.
- **Exit:** daily-drivable on your own phone for the alarm and cab flows.

### Phase 2: Reliability (4–6 weeks)
- Playbook cache (record → replay → repair), per-app recovery handlers (pop-ups, permission dialogs, "rate us").
- Eval harness: AndroidWorld plus your own suite of ~50 real-app tasks on emulator snapshots, run nightly.
- User memory: home/work, preferred ride type, usual items.
- **Exit:** ≥90% on the in-scope tasks, median <30 s for a cab booking.

### Phase 3: Breadth and polish
- 10–20 target apps, AppFunctions where available, on-device small model for redaction and screen matching, multilingual voice.
- Decide on distribution (see §6).

---

## 6. Decisions you need to make early

1. **Distribution:** sideload/F-Droid/open source (recommended to start), Play Store with tiers 0–2 only (no autonomous GUI driving), or B2B testing/QA. This choice sets what you're allowed to build.
2. **Target region and apps.** Pick the 5 apps you'll make excellent. Regional apps not covered by Gemini are a real differentiator.
3. **Model hosting:** cloud only (fastest to build) vs. a hybrid on-device small model (privacy, latency).
4. **Payments policy:** the agent never taps final Pay/Confirm without explicit approval, recommended permanently.

---

## 7. Risks

| Risk | Mitigation |
|---|---|
| Play policy / Android 17 accessibility restrictions | Sideload distribution; tiers 0–2 for any Play build; watch Google's "Computer Control" API for 3rd parties (verify) |
| Apps detect and block automation | Human-paced actions, never bypass security, hand off logins/OTP/payments to the user |
| Wrong action (wrong destination or item) | Confirm gate with a full summary, read back slots, undo where possible |
| Privacy (screens contain messages, addresses) | On-device redaction, opt-in trajectory logging, no retention by default |
| App UI updates break flows | Playbooks verified per step with LLM repair; nightly evals catch regressions |
| Gemini/Siri make it redundant | Compete on openness, regional apps, power-user control, privacy |

---

## Sources
- Gemini automation: https://www.androidauthority.com/gemini-automation-control-other-apps-3637733/ · https://www.engadget.com/2170770/gemini-intelligence-brings-app-automation-to-android/ · https://www.bestaitools.com/gemini-task-automation-is-coming-to-134-apps-but-only-on-2026-galaxy-flagships/
- Gemini computer use for Android (dev): https://blog.google/innovation-and-ai/models-and-research/gemini-models/introducing-computer-use-gemini-3-5-flash/ · https://www.philschmid.de/gemini-android-use
- AppFunctions: https://developer.android.com/blog/posts/the-intelligent-os-making-ai-agents-more-helpful-for-android-apps · https://9to5google.com/2026/02/25/android-appfunctions-gemini/ · https://www.infoq.com/news/2026/03/android-appfunctions-agents
- Play accessibility policy (Jan 28 2026): https://developer.android.com/newsletter/play-monthly/2026/content/january · https://www.malwarebytes.com/blog/mobile/2026/03/google-cracks-down-on-android-apps-abusing-accessibility
- Siri / App Intents: https://developer.apple.com/videos/play/wwdc2026/240/ · https://macworld.com/article/3276244/with-ios-27-3-the-siri-ai-floodgates-are-about-to-open.html
- Doubao phone backlash: https://www.business-standard.com/world-news/bytedance-ai-phone-doubao-nubia-zte-app-blocks-user-control-china-125120800459_1.html · https://kr-asia.com/wechat-opens-the-door-to-phone-based-ai-agents-on-its-own-terms · https://www.lawfaremedia.org/article/china-s-agentic-ai-controversy
- AGI Inc: https://techcrunch.com/?p=3080183 · Rabbit R1: https://www.layer3labs.io/gear/reviews/rabbit-r1
- Open source: https://github.com/zai-org/Open-AutoGLM · https://github.com/minitap-ai/mobile-use · https://www.usecarly.com/blog/droidrun/
- Benchmarks: https://arxiv.org/html/2512.19432v3 (MobileWorld) · https://benchlm.ai/md/benchmarks/androidworld.md
