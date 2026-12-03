"""OpenAI backend for the same loop (Responses API + function tools).

Why Responses and not Chat Completions: GPT-6 models only allow function tools together
with reasoning on /v1/responses, and Responses accepts screenshots inside tool outputs.

Budget-conscious by design:
- stateless (store=False): we send the transcript ourselves, so we control what's in it
- only the LATEST screenshot stays in the transcript; older screens shrink to one line
- a hard per-run USD cap stops the loop before it overspends
- unsupported optional params (model-dependent) are dropped on a 400, which is not billed
"""

from __future__ import annotations

import base64
import datetime as dt
import json
import os
import pathlib
import time
from dataclasses import dataclass, field
from typing import Any

import openai

from .agent import SYSTEM_PROMPT, RunResult
from .device import Device
from .tools import TOOLS, Executor

# $/1M tokens (input, cached_input, output). Third-party figures, Nov 2026; override with
# MAU_PRICE_IN / MAU_PRICE_CACHED / MAU_PRICE_OUT if OpenAI's pricing page says otherwise.
PRICES = {
    "gpt-6-luna": (0.10, 0.01, 0.50),
    "gpt-6.1-terra": (1.00, 0.10, 5.00),
    "gpt-6.1-sol": (2.00, 0.10, 10.00),
    "gpt-5.4-mini": (0.75, 0.075, 4.50),
    "gpt-5.4-nano": (0.20, 0.02, 1.25),
    "gpt-5-mini": (0.25, 0.025, 2.00),
}
UNKNOWN_PRICE = (2.00, 0.20, 10.00)  # pessimistic default so the budget cap stays safe

OPENAI_TOOLS = [
    {"type": "function", "name": t["name"], "description": t["description"], "parameters": t["input_schema"], "strict": False}
    for t in TOOLS
]
OPTIONAL_PARAMS = ("parallel_tool_calls", "reasoning", "prompt_cache_key", "include")


def _price(model: str) -> tuple[float, float, float]:
    env = [os.environ.get(k) for k in ("MAU_PRICE_IN", "MAU_PRICE_CACHED", "MAU_PRICE_OUT")]
    if all(env):
        return tuple(float(v) for v in env)  # type: ignore[return-value]
    return PRICES.get(model, UNKNOWN_PRICE)


@dataclass
class OpenAIAgent:
    device: Device
    model: str = "gpt-6-luna"
    effort: str | None = None  # reasoning.effort
    vision: bool = True
    image_detail: str = "high"
    max_steps: int = 30
    max_usd: float = 0.25
    runs_dir: pathlib.Path = pathlib.Path("runs")
    client: openai.OpenAI = field(default_factory=openai.OpenAI)
    _dropped: set[str] = field(default_factory=set)

    # ---- request ---------------------------------------------------------
    def _create(self, items: list[dict[str, Any]]):
        kw: dict[str, Any] = dict(
            model=self.model,
            instructions=SYSTEM_PROMPT,
            input=items,
            tools=OPENAI_TOOLS,
            tool_choice="auto",
            parallel_tool_calls=False,  # one action per turn: a 2nd would act on a stale screen
            max_output_tokens=4000,
            store=False,
            include=["reasoning.encrypted_content"],  # lets reasoning carry across stateless turns
            prompt_cache_key="mau-agent-v1",
        )
        if self.effort:
            kw["reasoning"] = {"effort": self.effort}
        for k in self._dropped:
            kw.pop(k, None)
        for _ in range(len(OPTIONAL_PARAMS) + 1):
            try:
                return self.client.responses.create(**kw)
            except openai.BadRequestError as e:
                msg = str(e).lower()
                bad = next((k for k in OPTIONAL_PARAMS if k in kw and k.split("_")[0] in msg), None)
                if not bad:
                    raise
                print(f"     (model rejected {bad}; retrying without it)")
                self._dropped.add(bad)
                kw.pop(bad)
        raise RuntimeError("could not build a request this model accepts")

    # ---- transcript helpers ----------------------------------------------
    def _parts(self, content: list[dict[str, Any]], prefix: str = "") -> list[dict[str, Any]]:
        parts: list[dict[str, Any]] = []
        for b in content:
            if b["type"] == "text":
                parts.append({"type": "input_text", "text": prefix + b["text"]})
            elif b["type"] == "image":
                url = f"data:{b['source']['media_type']};base64,{b['source']['data']}"
                parts.append({"type": "input_image", "image_url": url, "detail": self.image_detail})
        return parts

    KEEP_TEXT_SCREENS = 3  # earlier screens whose element list stays (lets the model compare across scrolls)

    @classmethod
    def _prune(cls, items: list[dict[str, Any]]) -> None:
        """Called just before a new screen is appended. Older screens lose their screenshot;
        the most recent KEEP_TEXT_SCREENS keep their element list, anything older shrinks to one line."""
        screens = [it for it in items if it.get("_screen")]
        for age, it in enumerate(reversed(screens)):
            key = "output" if it.get("type") == "function_call_output" else "content"
            if "_full_text" not in it:  # first time this screen is pruned: remember its element list
                val = it[key]
                it["_full_text"] = val if isinstance(val, str) else next(
                    (p["text"] for p in val if p.get("type") == "input_text"), "")
            text = it["_full_text"]
            if age >= cls.KEEP_TEXT_SCREENS:
                text = " ".join(text.split("\n")[:2])[:240]
            short = "(older screen, screenshot removed) " + text
            it[key] = short if key == "output" else [{"type": "input_text", "text": short}]

    @staticmethod
    def _wire(items: list[dict[str, Any]]) -> list[dict[str, Any]]:
        return [{k: v for k, v in it.items() if not k.startswith("_")} for it in items]

    # ---- loop ------------------------------------------------------------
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
        now = self.device.shell("date '+%A %Y-%m-%d %H:%M %Z'").strip()
        first = ex.observe()
        if first.screenshot:
            (log_dir / "step_00.jpg").write_bytes(first.screenshot)
        items: list[dict[str, Any]] = [
            {"role": "user", "content": [{"type": "input_text", "text": f"Task: {task}\n\nDevice time: {now}\nInstalled packages: {apps}"}]},
            {"role": "user", "content": self._parts(first.content, "Current screen:\n"), "_screen": True},
        ]
        record(event="start", task=task, model=self.model, max_usd=self.max_usd)

        p_in, p_cached, p_out = _price(self.model)
        cost = 0.0
        status, summary = "failed", "step budget exhausted"
        for turn in range(1, self.max_steps + 1):
            if cost >= self.max_usd:
                status, summary = "failed", f"stopped: budget cap ${self.max_usd} reached"
                break
            t0 = time.time()
            resp = self._create(self._wire(items))
            u = resp.usage
            cached = getattr(getattr(u, "input_tokens_details", None), "cached_tokens", 0) or 0
            step_cost = ((u.input_tokens - cached) * p_in + cached * p_cached + u.output_tokens * p_out) / 1e6
            cost += step_cost
            record(event="model", turn=turn, status=resp.status, latency=round(time.time() - t0, 2),
                   input_tokens=u.input_tokens, cached=cached, output_tokens=u.output_tokens, cost=round(step_cost, 6))
            if resp.output_text and resp.output_text.strip():
                print(f"  💭 {resp.output_text.strip()}")

            # carry the model's own output items (reasoning, messages, calls) into the next turn
            items.extend(o.model_dump(exclude_none=True) for o in resp.output)
            calls = [o for o in resp.output if o.type == "function_call"]
            if not calls:
                status, summary = "needs_user", (resp.output_text or "model stopped without calling finish").strip()
                break

            finished, outputs = None, []
            for i, c in enumerate(calls):
                if i > 0:  # parallel calls slipped through: refuse extras, the screen has changed
                    outputs.append({"type": "function_call_output", "call_id": c.call_id, "output": "Skipped: one action per turn."})
                    continue
                try:
                    args = json.loads(c.arguments or "{}")
                except json.JSONDecodeError:
                    outputs.append({"type": "function_call_output", "call_id": c.call_id, "output": "Error: arguments were not valid JSON"})
                    continue
                print(f"  → [{turn}] {c.name} {json.dumps(args)}  ({time.time() - t0:.1f}s, ≈${cost:.4f})")
                out = ex.run(c.name, args)
                if out.screenshot:
                    (log_dir / f"step_{turn:02d}.jpg").write_bytes(out.screenshot)
                head = out.content if isinstance(out.content, str) else out.content[0]["text"].split("\n")[0]
                if out.is_error:
                    print(f"     ⚠ {head}")
                record(event="tool", turn=turn, name=c.name, input=args, error=out.is_error, result=head)
                if isinstance(out.content, str):
                    outputs.append({"type": "function_call_output", "call_id": c.call_id, "output": out.content})
                else:
                    outputs.append({"type": "function_call_output", "call_id": c.call_id,
                                    "output": self._parts(out.content), "_screen": True})
                finished = out.finished
            if any(isinstance(o["output"], list) for o in outputs):
                self._prune(items)  # a new screen is coming: older screens -> one line
            items.extend(outputs)
            if finished:
                status, summary = finished["status"], finished["summary"]
                break

        result = RunResult(status, summary, ex.step, round(time.time() - started, 1), round(cost, 4), log_dir)
        record(event="end", **{k: v for k, v in result.__dict__.items() if k != "log_dir"})
        log.close()
        return result
