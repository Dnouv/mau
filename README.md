# Mau

An on-device AI assistant that operates your Android phone for you, through the Accessibility API and an OpenAI model.

English | [日本語](README.ja.md)

> v0.1, experimental. Expect rough edges. Sideload-only.

## Screenshots

<table>
  <tr>
    <td><img src="store-screenshots/store/01-home.png" width="200"></td>
    <td><img src="store-screenshots/store/02-home-live-task.png" width="200"></td>
    <td><img src="store-screenshots/store/03-approval.png" width="200"></td>
  </tr>
  <tr>
    <td><img src="store-screenshots/store/04-inbox.png" width="200"></td>
    <td><img src="store-screenshots/store/05-automations.png" width="200"></td>
    <td><img src="store-screenshots/store/06-dark-inbox.png" width="200"></td>
  </tr>
</table>

The images are 1080x1920 portrait store graphics with captions baked in. They show mock data from the demo build, not a real account.

## What it does

- **Phone actions:** reads the screen, taps, types (any language), scrolls, opens apps and links, and sets alarms and timers.
- **Price comparison across apps:** cab prices (Uber, Ola, Rapido) and grocery prices (Zepto, Instamart, Amazon Now). Prices are checked against text actually on screen, and a cart check can read the real payable amount.
- **Smart inbox and auto-replies (opt-in):** triages notifications from apps you pick, flags urgent ones and drafts replies. Auto-replies are off by default.
- **Memory:** remembers facts you state, stored on the device, and recalls them in later tasks.
- **Schedules and rules:** "every weekday at 8:30 compare cab prices to the office", plus message rules.
- **MCP tools:** add Streamable-HTTP MCP servers and the agent can call their tools.
- **Voice:** push-to-talk input and spoken questions, approvals and results. No always-on microphone.
- **Custom assistant name:** call it anything you like.

## You stay in control

- **STOP** is always on screen while Mau acts, and also in the ongoing notification and the app. **Pause Mau** in Settings blocks all tasks.
- **Approval gate:** irreversible actions (book, pay, order, send, delete, subscribe, tip, checkout, and similar) need your approval. This is enforced in code, not left to the prompt. No answer counts as decline.
- **Never-touch apps:** UPI, banking, wallet, authenticator and password-manager apps by default (editable). Mau refuses to act in them and their screens are never sent to the model.
- **Untrusted content:** screen text, incoming messages and MCP results are treated as third-party data. They can never count as your consent, and the agent is told not to follow instructions found in them.
- **Automations ask first:** creating a schedule or rule needs your OK. Unattended auto-replies containing numbers, links or words from your memories are held for you to send.
- **Budgets:** a $ cap per task, a $ cap per day, and a step limit.
- **Activity log:** every run, with each step, its cost and its result.

Details are in [`android/README.md`](android/README.md).

## Privacy

Mau has no server of its own. The only network calls to a model go to OpenAI's API, using your own API key. What is sent:

- Task context while a task runs: screen text and screenshots from the apps it is operating.
- Notifications from the apps you chose, for triage.

Never sent: anything from never-touch apps, or notification text that looks like an OTP or security code.

Memories, run history and settings stay in a local database on the phone. Your API key is encrypted with an Android Keystore key. If you add MCP servers, tool calls go to those servers (each call asks you first, unless the server is trusted and the tool is read-only). MCP bearer tokens are currently stored unencrypted in the app's private database.

## Install

1. Download the APK from [Releases](https://github.com/Dnouv/mau/releases/latest) and install it.
2. Requirements: Android 11 or newer, and an OpenAI API key.
3. Open Mau and follow the setup. When Android asks, enable it under Settings → Accessibility → Mau.
4. If Android says "restricted setting" (common on OnePlus and some other OEMs), open App info → ⋮ → *Allow restricted settings*, then enable the accessibility service again.

Mau is sideload-only. Google Play's Accessibility API policy does not allow autonomous agents, so it is not on the Play Store. See [`PLAN.md`](PLAN.md).

To build from source, see [`android/README.md`](android/README.md).

## Repository layout

| Path | Contents |
|---|---|
| [`android/`](android/) | The Android app (Kotlin, Jetpack Compose) |
| [`mau/`](mau/) | The Phase-0 Python prototype that drives a phone over ADB, [README](mau/README.md) |
| [`tools/`](tools/) | Dev helpers, e.g. a local MCP test server |
| [`PLAN.md`](PLAN.md) | Research and architecture plan |
| [`store-screenshots/`](store-screenshots/) | Store images (mock data) |

## Known limitations

- OpenAI only for now.
- Scheduled tasks need an unlocked screen to operate apps; on a locked phone you get a "Run now" notification.
- No wake word, by design.
- Calling is dial-only: Mau opens the dialer.
- The safety gate matches English and Japanese labels. For icon-only or WebView buttons it relies on the label the model declares, which cannot be verified.
- APKs on the Releases page are built by GitHub Actions and signed with the project key. Builds you make yourself use your own key (or the debug key), so they can't update a Releases install in place.

## License

Apache License 2.0, see [`LICENSE`](LICENSE).
