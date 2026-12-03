"""The agent loop: Claude decides one phone action at a time, we execute it over ADB.

Manual loop on the Messages API (not the SDK tool runner) because every tool result
carries a fresh screenshot + element list, and we want full control over stop
conditions, the confirmation gate, and per-run logging.
"""

from __future__ import annotations

import datetime as dt
import json
import pathlib
import time
from dataclasses import dataclass, field
from typing import Any

import anthropic

from .device import Device
from .tools import TOOLS, Executor

SYSTEM_PROMPT = """\
You operate an Android phone on the user's behalf by calling tools, one action at a time.

How you see the phone
- Every action returns the new screen: a numbered element list ([id] Class "text" {flags} @(x,y) in device px)
  plus a downscaled screenshot. Element ids are only valid for the most recent screen.
- Trust the screenshot for layout and visual state; use element ids for tapping and typing. The element list can
  include things hidden behind a sheet or dialog: if the screenshot shows an overlay, deal with the overlay first.
- "Auto-dismissed: ..." in a result means the system already closed a known popup for you.
- "App guide (<app>)" notes describe how that app works (from real testing). Follow them.
- tap_point needs `label`: the exact visible text/icon you are tapping (web pages have no element list).

How to work
- Prefer the most direct route: set_alarm / set_timer for alarms and timers, open_url for deep links and web
  pages, open_app instead of hunting for icons. Only drive the UI step by step when no direct route exists.
- If a REQUIRED detail is missing (destination for a ride, which product, a time), call ask_user before acting.
  Do not ask about things with an obvious default (pickup = current location, quantity = 1, one-time alarm).
  Keep it to as few questions as possible and offer options when helpful.
- Dismiss promos, tooltips and "what's new" sheets. Post-ride / post-order "rate your trip" and "add a tip"
  sheets: press Skip / Not now; never rate or tip unless the user asked. Grant a permission only if the task needs it.
- For "find the cheapest / best" tasks, use the app's own sort or filter (e.g. Sort by: Price low to high) early
  instead of scrolling through results; mention prices you have seen in your reasoning as you go.
- Direct tools (set_alarm, set_timer) are reliable: when they return DONE, call finish. Never create, edit or
  toggle anything just to double-check your work.
- After each action, check that the screen changed as expected. If the same step fails 3 times, try another
  route; if still stuck, finish with status "failed" and say exactly where it got stuck.

Safety rules (enforced by the system, not optional)
- Never perform an irreversible action (book/request a ride, pay, place an order, send a message, delete)
  without first calling request_confirmation with a concrete summary: what, where, price, ETA/delivery,
  payment method if visible. If the user declines, do not do it.
- Never type passwords, OTPs, card numbers or UPI PINs. If login or payment authentication is needed,
  use ask_user to hand control to the user, then observe once they say they are done.
- Do only what the task asks. Do not change settings, accounts or data beyond it.

Reporting prices (compare / price-check tasks)
- Report only what you actually saw on screen, copied exactly (report_quotes / report_cart). Never estimate,
  round, or fill in a price you didn't see; if something didn't load, say so in notes.
- Cart checks: the user's existing cart items are theirs. Add one unit, read the bill, then undo only that unit.
  The system blocks removing anything you didn't add.

Finish
- Call finish once the goal is visibly achieved (success), impossible (failed), or blocked on the user
  (needs_user). Give a one or two sentence summary suitable to read aloud.
"""

# $/MTok: (input, output, cache_read). Rough, for console cost estimates only.
PRICES = {
    "claude-opus-5-5": (4.00, 20.00, 0.20),
    "claude-sonnet-5-5": (2.00, 10.00, 0.10),
    "claude-haiku-5-5": (0.10, 0.50, 0.01),
}
# Server-side refusal fallback ("default" routing) is supported on these.
FALLBACK_MODELS = {"claude-opus-5-5", "claude-sonnet-5-5", "claude-fable-5-2", "claude-fable-5-1", "claude-opus-5"}


@dataclass
class RunResult:
    status: str
    summary: str
    steps: int
    seconds: float
    cost_usd: float
    log_dir: pathlib.Path


@dataclass
class Agent:
    device: Device
    model: str = "claude-opus-5-5"
    effort: str | None = None
    vision: bool = True
    max_steps: int = 40
    runs_dir: pathlib.Path = pathlib.Path("runs")
    client: anthropic.Anthropic = field(default_factory=anthropic.Anthropic)

    def _request_kwargs(self) -> dict[str, Any]:
        betas = ["context-management-2025-06-27"]
        kw: dict[str, Any] = dict(
            model=self.model,
            max_tokens=16000,
            system=[{"type": "text", "text": SYSTEM_PROMPT, "cache_control": {"type": "ephemeral"}}],
            tools=TOOLS,
            # one action per turn: a second action would act on a stale screen
            tool_choice={"type": "auto", "disable_parallel_tool_use": True},
            cache_control={"type": "ephemeral"},
            # Drop old screenshots/element lists server-side once the transcript grows.
            # (Server-side clearing keeps preserved thinking valid; client-side edits would not.)
            context_management={
                "edits": [
                    {
                        "type": "clear_tool_uses_20250919",
                        "trigger": {"type": "input_tokens", "value": 40000},
                        "keep": {"type": "tool_uses", "value": 4},
                        "clear_at_least": {"type": "input_tokens", "value": 10000},
                        "exclude_tools": ["ask_user", "request_confirmation"],
                    }
                ]
            },
        )
        if self.effort:
            kw["output_config"] = {"effort": self.effort}
        if self.model in FALLBACK_MODELS:
            betas.append("server-side-fallback-2026-07-01")
            kw["fallbacks"] = "default"
        kw["betas"] = betas
        return kw

    def run(self, task: str, executor: Executor | None = None) -> RunResult:
        ex = executor or Executor(self.device, vision=self.vision)
        started = time.time()
        log_dir = self.runs_dir / dt.datetime.now().strftime("%Y%m%d-%H%M%S")
        log_dir.mkdir(parents=True, exist_ok=True)
        log = (log_dir / "log.jsonl").open("a")

        def record(**kv: Any) -> None:
            log.write(json.dumps({"t": round(time.time() - started, 2), **kv}, default=str) + "\n")
            log.flush()

        apps = ", ".join(p for p in self.device.list_packages() if not p.startswith(("com.android.", "android")))
        first = ex.observe()
        self._save_shot(log_dir, 0, first.screenshot)
        now = self.device.shell("date '+%A %Y-%m-%d %H:%M %Z'").strip()
        intro = {
            "type": "text",
            "text": f"Task: {task}\n\nDevice time: {now}\nInstalled packages: {apps}\n\nCurrent screen:",
        }
        messages: list[dict[str, Any]] = [{"role": "user", "content": [intro, *first.content]}]
        record(event="start", task=task, model=self.model)

        kw = self._request_kwargs()
        cost = 0.0
        status, summary = "failed", "step budget exhausted"
        for turn in range(1, self.max_steps + 1):
            t0 = time.time()
            resp = self.client.beta.messages.create(messages=messages, **kw)
            cost += self._cost(resp.usage)
            messages.append({"role": "assistant", "content": resp.content})
            for b in resp.content:
                if b.type == "text" and b.text.strip():
                    print(f"  💭 {b.text.strip()}")
            record(event="model", turn=turn, stop=resp.stop_reason, latency=round(time.time() - t0, 2),
                   usage=resp.usage.model_dump() if hasattr(resp.usage, "model_dump") else str(resp.usage))

            if resp.stop_reason == "refusal":
                status, summary = "failed", f"model refused ({getattr(resp.stop_details, 'category', None)})"
                break
            if resp.stop_reason == "max_tokens":
                status, summary = "failed", "hit max_tokens"
                break
            calls = [b for b in resp.content if b.type == "tool_use"]
            if not calls:
                if resp.stop_reason == "pause_turn":
                    continue
                text = " ".join(b.text for b in resp.content if b.type == "text").strip()
                status, summary = "needs_user", text or "model stopped without calling finish"
                break

            results, finished = [], None
            for call in calls:
                print(f"  → [{turn}] {call.name} {json.dumps(call.input)}  ({time.time() - t0:.1f}s)")
                out = ex.run(call.name, dict(call.input))
                self._save_shot(log_dir, turn, out.screenshot)
                text = out.content if isinstance(out.content, str) else out.content[0]["text"].split("\n")[0]
                if out.is_error:
                    print(f"     ⚠ {text}")
                record(event="tool", turn=turn, name=call.name, input=call.input, error=out.is_error, result=text)
                results.append({"type": "tool_result", "tool_use_id": call.id, "content": out.content, "is_error": out.is_error})
                finished = finished or out.finished
            messages.append({"role": "user", "content": results})
            if finished:
                status, summary = finished["status"], finished["summary"]
                break

        result = RunResult(status, summary, ex.step, round(time.time() - started, 1), round(cost, 4), log_dir)
        record(event="end", **{k: v for k, v in result.__dict__.items() if k != "log_dir"})
        log.close()
        return result

    def _cost(self, usage: Any) -> float:
        p_in, p_out, p_cache = PRICES.get(self.model, (0, 0, 0))
        g = lambda k: getattr(usage, k, 0) or 0  # noqa: E731
        return (
            g("input_tokens") * p_in
            + g("cache_creation_input_tokens") * p_in * 1.25
            + g("cache_read_input_tokens") * p_cache
            + g("output_tokens") * p_out
        ) / 1e6

    @staticmethod
    def _save_shot(log_dir: pathlib.Path, turn: int, shot: bytes | None) -> None:
        if shot:
            (log_dir / f"step_{turn:02d}.jpg").write_bytes(shot)
