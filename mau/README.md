> Phase-0 prototype: the Python/ADB spike that came before the Android app. Run all commands from the repository root (the parent of this folder). For the Android app, see the [root README](../README.md).

# mau: mobile-use agent (Phase 0 spike)

An LLM (OpenAI or Claude) drives an Android emulator or phone over ADB, one action at a time. See [`PLAN.md`](../PLAN.md) for the research and architecture.

## Setup
```bash
# 1. Boot the emulator (or plug in a phone with USB debugging on)
~/Library/Android/sdk/emulator/emulator -avd Pixel_9_Pro_XL &

# 2. Model credentials in .env (provider is auto-detected)
#    OPENAI_API_KEY=...        -> OpenAI Responses API, default model gpt-6-luna
#    ANTHROPIC_API_KEY=...     -> Claude, default model claude-opus-5-5

# 3. Check
uv run mau doctor
uv run mau observe        # what the agent "sees" right now; no API calls
uv run mau act tap '{"element_id": 12}'   # run ONE tool by hand; no API calls (confirmations auto-declined)
```

## Run tasks
```bash
uv run mau run "set an alarm for 6:30 on weekdays"
uv run mau run "start a 10 minute timer for pasta"
uv run mau run "book me a cab"                     # asks where to; stops for your OK before Confirm
uv run mau run "search youtube for lofi beats and play the first one"
uv run mau run "add a 1kg pack of basmati rice to my amazon cart" --effort low
```
Unattended runs (no terminal, or `--answer` given) **auto-decline every confirmation**, so they can never book or pay.
`--answer "..."` (repeatable) scripts replies to the agent's questions. `--max-usd` (default 0.25) is a hard per-run spend cap.

Flags: `--provider auto|openai|anthropic`, `--model`, `--effort low|medium|high|xhigh|max`, `--no-vision` (element list only, cheaper), `--max-steps`.

Each run writes `runs/<timestamp>/log.jsonl` (every action, latency, token usage) and a screenshot per step.

## Compare prices across apps
```bash
uv run mau compare rides "Airport Terminal 2"                              # Uber, Ola, Rapido
uv run mau compare grocery "basmati rice 1kg"                              # Zepto, Instamart, Amazon Now: listings only
uv run mau compare grocery "basmati rice 1kg" --cart-check --max-steps 35  # + real payable incl. fees, cart restored
uv run mau compare rides "Airport" --apps uber,rapido                      # pick apps
uv run mau connectors                                                      # list app connectors
```
Each app gets its own short agent run, driven by its connector's guide. **Python does the comparison, not the model:**
- **Ride classes:** rides are grouped into Bike/Scooty, Auto, Economy car, Sedan, Premium and XL. Parcel, Rentals and Intercity are excluded.
- **Price checking:** every reported price is checked against text that was actually on screen. Anything not found is flagged ⚠, for example on screenshot-only web views.
- **Grocery picks:** the requested pack size wins over the lowest price per kg.
- **Cart check:** reads the cart before, adds one unit, reads the real bill (fees and discounts), then undoes **only that unit**. The executor counts adds and removes itself and **blocks removing more than the run added**. If anything is left behind, the report shows `cart restored: ❌` and a loud warning.

## Connectors (`mau/connectors/`)
Each connector covers one app:
- package names and aliases
- an **app guide** shown to the agent the first time that app is on screen
- per-workflow instructions (`ride_quote`, `grocery_quote`, `grocery_cart`)
- **popup rules** dismissed in code, at zero tokens
- extra irreversible words for that app (e.g. Uber "Choose Go Sedan" → next screen requests the ride)

Write each guide from actually driving the app (`mau observe` / `mau act`, free).

| Connector | Verified on device | Popup rules |
|---|---|---|
| uber, ola, rapido | ✅ 2026-11-20 | Uber post-ride rating/tip → Skip |
| zepto | ✅ | "Location permission is off" sheet → saved Home address (never grants location) |
| instamart (Swiggy) | ✅ | full-screen promo → ✕ (matched by its own element ID); "Ok, got it!" tooltips (global) |
| amazon_now | ✅ (web view, so screenshot only) | n/a |
| blinkit | ❌ guide unverified | n/a |

## How it works
| File | Role |
|---|---|
| `mau/device.py` | ADB wrapper: screenshot, UI tree dump, tap/type/swipe/keys, intents. In Phase 1 this becomes an AccessibilityService. |
| `mau/screen.py` | Turns the UI tree into a numbered element list: `[7] Button "Confirm UberGo" {click} @(672,2410)` |
| `mau/tools.py` | Tool schemas, the executor, and the **hard confirmation gate** for irreversible taps |
| `mau/agent.py` | Claude loop (Messages API) and the shared system prompt |
| `mau/agent_openai.py` | OpenAI loop (Responses API, stateless). Keeps the latest screenshot plus the element lists of the last 3 screens, with a budget cap. |
| `mau/popups.py` | Applies connector + global popup rules before the model sees a screen |
| `mau/connectors/` | Per-app knowledge (see above) |
| `mau/workflows.py` | Per-app runs, price verification, ride classes, per-kg maths, cart accounting, report |

Routing follows the plan's "API first, GUI last" rule. Alarms and timers go through system intents, links and deep links through `open_url`, and anything else falls back to step-by-step UI driving.

## Known spike limitations
- `adb input text` is ASCII-only, so typing Japanese or emoji needs the on-device IME (Phase 1).
- `uiautomator dump` takes about 1 s and can fail during animations. The agent then sees only the screenshot, and every tap needs confirmation.
- Apps that need a login (Uber, Amazon) must be installed and signed in on the emulator first, through the Play Store.

## Test log, 2026-11-20 (OnePlus, Android 16, gpt-6-luna)
| Task | Result | Actions | Time | ≈Cost |
|---|---|---|---|---|
| Set alarm 6:45 "mau final test" | ✅ via system intent | 2 | 8 s | $0.0007 |
| "Book me an uber" (dest scripted) | 🙋 asked destination first, reached Go Sedan ₹221.84, asked to confirm, auto-declined, nothing booked | 13 | 70 s | $0.0054 |
| Cheapest 1 kg basmati on Amazon | ✅ Fortune Rozana Gold ₹98, nothing added to cart | 6 | 50 s | $0.0049 |

Lessons turned into code: Uber post-ride sheet → auto Skip (`popups.py`); alarm/timer tools return DONE so the model doesn't
"verify" by poking the Clock UI; the confirmation check ignores screen-sized containers (Amazon false alarm); older screens
keep their text so the model can compare prices across scrolls.

### Compare workflows, 2026-11-20 (gpt-6-luna)
**Rides** to the airport: 3 apps, 223 s, ≈$0.019. All prices verified against screen text.

| Ride class | Cheapest |
|---|---|
| Bike | Ola ₹153 (Rapido ₹161) |
| Auto | Uber ₹183.29 |
| Economy car | Rapido ₹259 |
| Sedan | Uber Go Sedan ₹262.37 |
| XL | Rapido ₹427 |

Uber Black showed ₹594.44 "on promotion from ₹743.05". Rapido's offers weren't checked because "Promos" shares a button with "Bargain and Book", which stays blocked.

**Grocery** "basmati rice 1kg" with cart check:

| App | Cheapest 1 kg | Real cost to order (incl. fees) |
|---|---|---|
| Zepto | 921 Rozana ₹75 (MRP ₹125) | ₹118 |
| Instamart | India Gate ₹90 | ₹161 (handling ₹12, small-cart ₹23.60, delivery partner ₹35.70) |
| Amazon Now | Fortune ₹92 | not comparable: the cart check used the 5 kg pack |

Every cart was checked by hand afterwards and found back to its pre-run state. Zepto's pre-existing papad had already gone out of stock before the run, and Zepto dropped it itself.

Lessons turned into code:
- **Empty-cart detection per app:** Instamart only shows a cart bar when the cart has items, and the Amazon Now cart is a section of the main Cart tab.
- **Labelled position taps:** `tap_point` must declare a label, because web views have no readable elements.
- **Executor add/remove accounting:** restoring the cart no longer relies on the model's word.
- **Requested pack size first:** listings matching the asked-for size win over the lowest price per kg.
- **Whitespace-normalised matching:** Zepto pads labels with double spaces.
