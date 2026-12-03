"""Tool schemas the model sees, and the executor that runs them against the device.

Safety-critical rule lives here, in code, not in the prompt: a tap on anything that
looks irreversible (book / pay / place order / send / delete ...) is refused unless
the user approved it through `request_confirmation` within the last few steps.
"""

from __future__ import annotations

import base64
import re
import time
from dataclasses import dataclass, field
from typing import Any, Callable

from . import connectors, popups, screen
from .device import Device, DeviceError

SETTLE_SECONDS = 1.0
APPROVAL_TTL_STEPS = 3

# Always irreversible: needs request_confirmation, in every mode.
SENSITIVE = re.compile(
    r"\b(book|confirm|request|place\s*(your\s*)?order|order\s*now|pay|buy|purchase|checkout|check\s*out|"
    r"send|delete|subscribe|submit|transfer|uninstall|proceed(\s*to\s*pay)?|tip|apply\s*now|clear\s*cart|empty\s*cart|"
    r"agree|accept|allow|i\s*consent)\b",
    re.I,
)
# Cart edits: blocked by default; in cart-check workflows allowed only to undo units the agent itself added.
# Matched against each label of the tapped control separately and in full, so "Add stop" or
# "Remove the filter ..." never count as cart edits.
CART_REMOVE = re.compile(r"^\s*(remove|decrease|reduce|minus|delete item|remove button|minus button|"
                         r"decrease quantity|remove item|[-−–])\s*$", re.I)
CART_ADD = re.compile(r"^\s*(add|add to cart|add button|increase|increase quantity|plus|\+)\s*$", re.I)


@dataclass
class Policy:
    """What a run may do beyond the defaults."""
    cart_edits: bool = False  # grocery cart check: may add, and may remove only what it added

APP_ALIASES: dict[str, tuple[str, ...]] = {
    "clock": ("com.google.android.deskclock", "com.oneplus.deskclock", "com.coloros.alarmclock", "com.sec.android.app.clockpackage", "com.android.deskclock"),
    "settings": ("com.android.settings",),
    "chrome": ("com.android.chrome",),
    "maps": ("com.google.android.apps.maps",),
    "play store": ("com.android.vending",),
    "calendar": ("com.google.android.calendar", "com.oneplus.calendar", "com.coloros.calendar", "com.samsung.android.calendar"),
    "contacts": ("com.google.android.contacts", "com.android.contacts"),
    "phone": ("com.google.android.dialer", "com.android.dialer"),
    "messages": ("com.google.android.apps.messaging",),
    "gmail": ("com.google.android.gm",),
    "camera": ("com.android.camera2", "com.oplus.camera", "com.oneplus.camera"),
    "photos": ("com.google.android.apps.photos",),
    "youtube": ("com.google.android.youtube",),
    "uber": ("com.ubercab",),
    "ola": ("com.olacabs.customer",),
    "rapido": ("com.rapido.passenger",),
    "lyft": ("me.lyft.android",),
    "amazon": ("in.amazon.mShop.android.shopping", "com.amazon.mShop.android.shopping"),
    "flipkart": ("com.flipkart.android",),
    "swiggy": ("in.swiggy.android",),
    "zomato": ("com.application.zomato",),
    "blinkit": ("com.grofers.customerapp",),
    "zepto": ("com.zeptoconsumerapp",),
}
APP_ALIASES.update({k: v for k, v in connectors.aliases().items() if k not in APP_ALIASES})
APP_ALIASES["alarm"] = APP_ALIASES["clock"]
APP_ALIASES["google maps"] = APP_ALIASES["maps"]
APP_ALIASES["browser"] = APP_ALIASES["chrome"]

WEEKDAYS = {"sunday": 1, "monday": 2, "tuesday": 3, "wednesday": 4, "thursday": 5, "friday": 6, "saturday": 7}

# ---------------------------------------------------------------------------
# Schemas
# ---------------------------------------------------------------------------


def _tool(name: str, description: str, props: dict[str, Any], required: list[str]) -> dict[str, Any]:
    return {
        "name": name,
        "description": description,
        "input_schema": {"type": "object", "properties": props, "required": required, "additionalProperties": False},
    }


TOOLS: list[dict[str, Any]] = [
    _tool(
        "tap",
        "Tap an element from the LATEST screen listing by its [id]. Ids change after every action. "
        "Set long_press for context menus. Taps on irreversible buttons (book, pay, place order, send, delete...) "
        "are blocked unless request_confirmation was approved just before.",
        {"element_id": {"type": "integer"}, "long_press": {"type": "boolean", "default": False}},
        ["element_id"],
    ),
    _tool(
        "tap_point",
        "Tap at device pixel coordinates. Only use when the target is visible in the screenshot but missing from the "
        "element list (e.g. maps, canvas, WebView). Convert screenshot coords to device px with the given scale. "
        "label = the exact text/icon you are tapping as seen in the screenshot (used for safety checks).",
        {"x": {"type": "integer"}, "y": {"type": "integer"}, "label": {"type": "string"}},
        ["x", "y", "label"],
    ),
    _tool(
        "type_text",
        "Type ASCII text. If element_id is given it is tapped first to focus it. clear=true replaces existing text. "
        "submit=true presses Enter afterwards (search fields).",
        {
            "text": {"type": "string"},
            "element_id": {"type": "integer"},
            "clear": {"type": "boolean", "default": True},
            "submit": {"type": "boolean", "default": False},
        },
        ["text"],
    ),
    _tool(
        "scroll",
        "Scroll to reveal more content in the given direction ('down' shows content further down the list). "
        "Optionally scroll inside a specific scrollable element.",
        {"direction": {"type": "string", "enum": ["up", "down", "left", "right"]}, "element_id": {"type": "integer"}},
        ["direction"],
    ),
    _tool(
        "press_key",
        "Press a system key.",
        {"key": {"type": "string", "enum": ["back", "home", "enter", "recents"]}},
        ["key"],
    ),
    _tool(
        "open_app",
        "Launch an app by common name (e.g. 'Uber', 'Clock') or exact package name. Prefer this over hunting "
        "for icons on the home screen. Returns candidate packages if the name is ambiguous or not installed.",
        {"name": {"type": "string"}},
        ["name"],
    ),
    _tool(
        "open_url",
        "Open a URL or app deep link via an Android VIEW intent, e.g. https://... or "
        "uber://?action=setPickup&pickup=my_location&dropoff[formatted_address]=... . Faster and more reliable than "
        "typing into an app when a deep link exists.",
        {"url": {"type": "string"}},
        ["url"],
    ),
    _tool(
        "set_alarm",
        "Create an alarm directly through the system alarm intent (no UI navigation needed). Use this for any "
        "'set an alarm' request. 24-hour time. days = repeat weekdays, omit for a one-time alarm.",
        {
            "hour": {"type": "integer", "minimum": 0, "maximum": 23},
            "minute": {"type": "integer", "minimum": 0, "maximum": 59},
            "label": {"type": "string"},
            "days": {"type": "array", "items": {"type": "string", "enum": list(WEEKDAYS)}},
            "skip_ui": {"type": "boolean", "default": True},
        },
        ["hour", "minute"],
    ),
    _tool(
        "set_timer",
        "Start a countdown timer through the system timer intent.",
        {
            "seconds": {"type": "integer", "minimum": 1, "maximum": 86400},
            "label": {"type": "string"},
            "skip_ui": {"type": "boolean", "default": True},
        },
        ["seconds"],
    ),
    _tool(
        "wait",
        "Wait for loading/animations, then return the new screen.",
        {"seconds": {"type": "number", "minimum": 0.5, "maximum": 10}},
        ["seconds"],
    ),
    _tool("observe", "Return the current screen without acting.", {}, []),
    _tool(
        "ask_user",
        "Ask the user for missing information needed to complete the task (destination, which product, time...). "
        "Ask before starting when a REQUIRED detail is missing; do not ask about things you can reasonably default. "
        "Also use it to hand control back when the user must act themselves (login, OTP, payment PIN).",
        {"question": {"type": "string"}, "options": {"type": "array", "items": {"type": "string"}}},
        ["question"],
    ),
    _tool(
        "request_confirmation",
        "Ask the user to approve an irreversible action BEFORE tapping it. The summary must be concrete: what, "
        "where, price, ETA/delivery, payment method if visible. Approval is valid for the next few steps only.",
        {"summary": {"type": "string"}},
        ["summary"],
    ),
    _tool(
        "report_quotes",
        "Report prices you read on screen (rides or products). Use exact amounts as displayed. Call once per app "
        "when the task asks you to compare/report prices.",
        {
            "app": {"type": "string"},
            "items": {"type": "array", "items": {"type": "object", "properties": {
                "name": {"type": "string", "description": "ride category or product name as shown"},
                "price": {"type": "string", "description": "payable price as shown, e.g. '₹218.01' or '₹203-₹208'"},
                "original_price": {"type": "string", "description": "struck-through / 'on promotion from' price, if any"},
                "unit_size": {"type": "string", "description": "pack size e.g. '1 kg', '5 kg', '2 x 1 kg' (products)"},
                "eta": {"type": "string"},
                "promo": {"type": "string", "description": "offers, conditional prices, surge, tags like Ad/Bestseller"},
            }, "required": ["name", "price"]}},
            "notes": {"type": "string", "description": "app-level notes: surge, coupons, delivery thresholds, payment"},
        },
        ["app", "items"],
    ),
    _tool(
        "report_cart",
        "Report the cart exactly as shown, for the cart-check workflow. stage: 'before' (untouched), 'with_item' "
        "(after adding one unit), 'after' (after removing that unit).",
        {
            "stage": {"type": "string", "enum": ["before", "with_item", "after"]},
            "lines": {"type": "array", "items": {"type": "object", "properties": {
                "name": {"type": "string"}, "qty": {"type": "integer"}, "price": {"type": "string"}}, "required": ["name", "qty"]}},
            "to_pay": {"type": "string", "description": "final payable amount shown (To Pay / Grand total), '₹0' if empty"},
            "fees": {"type": "string", "description": "delivery/handling/other fees and discounts as listed"},
        },
        ["stage", "lines", "to_pay"],
    ),
    _tool(
        "finish",
        "End the task. status=success only if the goal is verifiably done on screen.",
        {"status": {"type": "string", "enum": ["success", "failed", "needs_user"]}, "summary": {"type": "string"}},
        ["status", "summary"],
    ),
]

# ---------------------------------------------------------------------------
# Executor
# ---------------------------------------------------------------------------


@dataclass
class ToolOutcome:
    content: list[dict[str, Any]] | str
    is_error: bool = False
    finished: dict[str, str] | None = None
    screenshot: bytes | None = None


@dataclass
class Executor:
    device: Device
    vision: bool = True
    ask: Callable[[str, list[str] | None], str] = lambda q, o: input(f"{q} > ")
    confirm: Callable[[str], bool] = lambda s: input(f"{s} [y/N] > ").strip().lower() in {"y", "yes"}
    step: int = 0
    elements: list[screen.Element] = field(default_factory=list)
    approved_at_step: int | None = None
    policy: Policy = field(default_factory=Policy)
    briefed: set[str] = field(default_factory=set)       # connectors whose guide was already shown
    seen_text: list[str] = field(default_factory=list)   # every label observed (for price verification)
    reports: list[dict[str, Any]] = field(default_factory=list)
    adds: int = 0      # cart units this run added (cart-check workflow)
    removes: int = 0
    package: str = ""

    # ---- observation -----------------------------------------------------
    def observe(self, note: str = "") -> ToolOutcome:
        d = self.device
        try:
            for attempt in range(4):  # known popups are dismissed in code, at zero token cost
                xml = d.ui_xml()
                self.elements = screen.parse(xml, d.size.width, d.size.height)
                package = d.foreground_app()
                hit = popups.match(package, self.elements)
                if not hit or attempt == 3 or SENSITIVE.search(hit[1].label):
                    break
                rule, el = hit
                d.tap(*el.center)
                note = (note + "\n" if note else "") + f"Auto-dismissed: {rule.name} (pressed {el.label!r})."
                time.sleep(1.2)
            self.package = package
            self.seen_text.extend(e.label for e in self.elements if e.label)
            conn = connectors.for_package(package)
            if conn and conn.id not in self.briefed:
                self.briefed.add(conn.id)
                note = (note + "\n" if note else "") + f"App guide ({conn.name}):\n{conn.guide}"
            listing = screen.render(self.elements, package, d.size.width, d.size.height)
        except Exception as e:  # noqa: BLE001 - observation must never crash the loop
            self.elements = []
            listing = f"(element tree unavailable: {e}; rely on the screenshot and tap_point)"
        blocks: list[dict[str, Any]] = []
        shot = None
        if self.vision:
            shot = d.screenshot_jpeg()
            from PIL import Image
            import io

            w, h = Image.open(io.BytesIO(shot)).size
            listing += f"\nScreenshot {w}x{h}; device px = screenshot px x {d.size.width / w:.4f}"
        text = (note + "\n" if note else "") + listing
        blocks.append({"type": "text", "text": text})
        if shot:
            blocks.append(
                {"type": "image", "source": {"type": "base64", "media_type": "image/jpeg", "data": base64.b64encode(shot).decode()}}
            )
        return ToolOutcome(blocks, screenshot=shot)

    def _after_action(self, note: str, settle: float = SETTLE_SECONDS) -> ToolOutcome:
        time.sleep(settle)
        return self.observe(note)

    # ---- helpers ---------------------------------------------------------
    def _el(self, element_id: int) -> screen.Element:
        for e in self.elements:
            if e.id == element_id:
                return e
        raise DeviceError(f"element [{element_id}] not on the latest screen; call observe and use a current id")

    def _text_under(self, x: int, y: int) -> str:
        """Labels of what a tap at (x, y) actually hits: the tapped control plus its own small children.
        Screen-sized containers (WebViews, lists) are ignored, otherwise unrelated text elsewhere in them
        ("Remove the filter...") makes harmless taps look irreversible."""
        screen_area = self.device.size.width * self.device.size.height
        area = lambda e: (e.bounds[2] - e.bounds[0]) * (e.bounds[3] - e.bounds[1])  # noqa: E731
        small = [e for e in self.elements if area(e) < 0.25 * screen_area]
        hits = [e for e in small if e.bounds[0] <= x <= e.bounds[2] and e.bounds[1] <= y <= e.bounds[3]]
        if not hits:
            return ""
        target = min([e for e in hits if e.clickable] or hits, key=area)
        x1, y1, x2, y2 = target.bounds
        inside = [e for e in small if e.bounds[0] >= x1 and e.bounds[1] >= y1 and e.bounds[2] <= x2 and e.bounds[3] <= y2]
        return " | ".join(dict.fromkeys(e.label for e in [*hits, *inside] if e.label))

    def _gate(self, x: int, y: int, declared: str = "") -> str | None:
        label = " | ".join(filter(None, [self._text_under(x, y) if self.elements else "", declared.strip()]))
        hard = SENSITIVE.search(label) or any(w in label.lower() for w in connectors.hard_words(self.package))
        if not label:
            # Can't tell what we're tapping (no element, no declared label) -> fail closed.
            label, hard = "unknown target (no readable label)", True
        if not hard:
            parts = [" ".join(p.split()) for p in label.split("|") if p.strip()]
            if any(CART_REMOVE.match(p) for p in parts):
                if not self.policy.cart_edits:
                    hard = True
                elif self.removes >= self.adds:
                    return (f'BLOCKED: "{label[:80]}" would remove/decrease an item you did not add in this run. '
                            "Only undo units you added; the user's own cart items must stay untouched.")
                else:
                    self.removes += 1
                    return None
            elif any(CART_ADD.match(p) for p in parts):
                self.adds += 1
                return None
            else:
                return None
        if self.approved_at_step is not None and self.step - self.approved_at_step <= APPROVAL_TTL_STEPS:
            self.approved_at_step = None  # one approval = one irreversible tap
            return None
        short = label if len(label) <= 100 else label[:99] + "…"
        return (
            f'BLOCKED: "{short}" looks irreversible. Call request_confirmation with a concrete summary first, '
            "then tap again."
        )

    # ---- dispatch --------------------------------------------------------
    def run(self, name: str, args: dict[str, Any]) -> ToolOutcome:
        self.step += 1
        try:
            fn = getattr(self, f"t_{name}")
        except AttributeError:
            return ToolOutcome(f"unknown tool {name}", is_error=True)
        try:
            return fn(**args)
        except (DeviceError, TypeError, ValueError) as e:
            return ToolOutcome(f"Error: {e}", is_error=True)

    # ---- tools -----------------------------------------------------------
    def t_tap(self, element_id: int, long_press: bool = False) -> ToolOutcome:
        el = self._el(element_id)
        x, y = el.center
        if blocked := self._gate(x, y):
            return ToolOutcome(blocked, is_error=True)
        (self.device.long_press if long_press else self.device.tap)(x, y)
        return self._after_action(f"Tapped [{element_id}] {el.label!r}.")

    def t_tap_point(self, x: int, y: int, label: str = "") -> ToolOutcome:
        if blocked := self._gate(x, y, label):
            return ToolOutcome(blocked, is_error=True)
        self.device.tap(x, y)
        return self._after_action(f"Tapped ({x},{y}).")

    def t_type_text(self, text: str, element_id: int | None = None, clear: bool = True, submit: bool = False) -> ToolOutcome:
        if element_id is not None:
            self.device.tap(*self._el(element_id).center)
            time.sleep(0.4)
        if clear:
            self.device.clear_focused_field()
        self.device.type_text(text)
        if submit:
            self.device.key("KEYCODE_ENTER")
        return self._after_action(f"Typed {text!r}{' + Enter' if submit else ''}.", settle=2.5 if submit else 0.6)

    def t_scroll(self, direction: str, element_id: int | None = None) -> ToolOutcome:
        if element_id is not None:
            x1, y1, x2, y2 = self._el(element_id).bounds
        else:
            x1, y1, x2, y2 = 0, int(self.device.size.height * 0.15), self.device.size.width, int(self.device.size.height * 0.85)
        cx, cy = (x1 + x2) // 2, (y1 + y2) // 2
        dx, dy = int((x2 - x1) * 0.35), int((y2 - y1) * 0.35)
        # finger moves opposite to the content direction we want to reveal
        vec = {"down": (0, -dy), "up": (0, dy), "right": (-dx, 0), "left": (dx, 0)}[direction]
        self.device.swipe(cx - vec[0], cy - vec[1], cx + vec[0], cy + vec[1])
        return self._after_action(f"Scrolled {direction}.", settle=0.8)

    def t_press_key(self, key: str) -> ToolOutcome:
        self.device.key({"back": "KEYCODE_BACK", "home": "KEYCODE_HOME", "enter": "KEYCODE_ENTER", "recents": "KEYCODE_APP_SWITCH"}[key])
        return self._after_action(f"Pressed {key}.")

    def t_open_app(self, name: str) -> ToolOutcome:
        pkgs = self.device.list_packages()
        key = name.strip().lower()
        pkg = name if name in pkgs else next((p for p in APP_ALIASES.get(key, ()) if p in pkgs), None)
        if pkg is None:
            cands = [p for p in pkgs if key.replace(" ", "") in p.lower()]
            if len(cands) == 1:
                pkg = cands[0]
            else:
                hint = ", ".join(cands[:15]) if cands else "none matched"
                return ToolOutcome(f"App {name!r} not found or ambiguous. Candidates: {hint}", is_error=True)
        self.device.launch_package(pkg)
        return self._after_action(f"Launched {pkg}.", settle=2.0)

    def t_open_url(self, url: str) -> ToolOutcome:
        if "'" in url or re.search(r"[\x00-\x20\x7f]", url):
            raise ValueError("url must not contain quotes, spaces or control characters")
        if not re.match(r"(https?://|intent:|tel:|mailto:|geo:|sms:|market:|upi:)", url, re.I):
            raise ValueError("url must start with http(s)://, intent: or a known app scheme")
        self.device.start_intent(f"-a android.intent.action.VIEW -d '{url}'")
        return self._after_action(f"Opened {url}.", settle=2.0)

    def t_set_alarm(self, hour: int, minute: int, label: str = "", days: list[str] | None = None, skip_ui: bool = True) -> ToolOutcome:
        args = (
            "-a android.intent.action.SET_ALARM "
            f"--ei android.intent.extra.alarm.HOUR {int(hour)} --ei android.intent.extra.alarm.MINUTES {int(minute)} "
            f"--ez android.intent.extra.alarm.SKIP_UI {'true' if skip_ui else 'false'}"
        )
        if label:
            args += f" --es android.intent.extra.alarm.MESSAGE '{label.replace(chr(39), '')}'"
        if days:
            args += " --eial android.intent.extra.alarm.DAYS " + ",".join(str(WEEKDAYS[d]) for d in days)
        self.device.start_intent(args)
        return ToolOutcome(f"DONE: alarm set for {hour:02d}:{minute:02d}" + (f" labelled {label!r}" if label else "") + (f" repeating {', '.join(days)}" if days else " (one-time)") + ". The system alarm API is reliable: do not open the Clock app ""to check, call finish now.")

    def t_set_timer(self, seconds: int, label: str = "", skip_ui: bool = True) -> ToolOutcome:
        args = (
            f"-a android.intent.action.SET_TIMER --ei android.intent.extra.alarm.LENGTH {int(seconds)} "
            f"--ez android.intent.extra.alarm.SKIP_UI {'true' if skip_ui else 'false'}"
        )
        if label:
            args += f" --es android.intent.extra.alarm.MESSAGE '{label.replace(chr(39), '')}'"
        self.device.start_intent(args)
        return ToolOutcome(f"DONE: {seconds}s timer started" + (f" labelled {label!r}" if label else "") + ". Reliable: call finish now.")

    def t_wait(self, seconds: float) -> ToolOutcome:
        return self._after_action(f"Waited {seconds}s.", settle=float(seconds))

    def t_observe(self) -> ToolOutcome:
        return self.observe()

    def t_ask_user(self, question: str, options: list[str] | None = None) -> ToolOutcome:
        return ToolOutcome(f"User answered: {self.ask(question, options)}")

    def t_request_confirmation(self, summary: str) -> ToolOutcome:
        if self.confirm(summary):
            self.approved_at_step = self.step
            return ToolOutcome("User APPROVED. You may now tap the irreversible button (one tap, within 3 steps).")
        return ToolOutcome("User DECLINED. Do not perform the action; ask what to change or finish.")

    def t_report_quotes(self, app: str, items: list[dict[str, Any]], notes: str = "") -> ToolOutcome:
        self.reports.append({"kind": "quotes", "app": app, "items": items, "notes": notes, "step": self.step})
        return ToolOutcome(f"Recorded {len(items)} quote(s) for {app}.")

    def t_report_cart(self, stage: str, lines: list[dict[str, Any]], to_pay: str, fees: str = "") -> ToolOutcome:
        self.reports.append({"kind": "cart", "stage": stage, "lines": lines, "to_pay": to_pay, "fees": fees, "step": self.step})
        return ToolOutcome(f"Recorded cart ({stage}): {len(lines)} line(s), to pay {to_pay}.")

    def t_finish(self, status: str, summary: str) -> ToolOutcome:
        return ToolOutcome("ok", finished={"status": status, "summary": summary})
