"""Multi-app workflows: one focused agent run per app, then a deterministic comparison in Python.

Why per-app runs: each app gets a short, app-specific prompt (from its connector) and a small context, and a
failure in one app doesn't poison the others.
Why compare in Python: the model only *reads* prices off the screen; ranking, per-kg maths, cart deltas and
"did we restore the cart" are computed here, and every reported price is checked against text that was actually
on screen (anything not found is flagged instead of trusted).
"""

from __future__ import annotations

import datetime as dt
import json
import pathlib
import re
import time
from dataclasses import dataclass, field
from typing import Any, Callable

from . import connectors
from .device import Device
from .tools import Executor, Policy

# ---------------------------------------------------------------------------
# agent factory (shared with the CLI)
# ---------------------------------------------------------------------------


def build_agent(provider: str, device: Device, *, model: str | None, effort: str | None, vision: bool,
                max_steps: int, max_usd: float, detail: str = "high"):
    if provider == "openai":
        from .agent_openai import OpenAIAgent

        return OpenAIAgent(device, model=model or "gpt-6-luna", effort=effort, vision=vision,
                           max_steps=max_steps, max_usd=max_usd, image_detail=detail)
    from .agent import Agent

    return Agent(device, model=model or "claude-opus-5-5", effort=effort, vision=vision, max_steps=max_steps)


# ---------------------------------------------------------------------------
# parsing helpers
# ---------------------------------------------------------------------------
_NUM = re.compile(r"\d[\d,]*(?:\.\d+)?")


def money(s: str | None) -> tuple[float, float] | None:
    """'₹218.01' -> (218.01, 218.01); '₹203-₹208' / 'ranges from ₹203 to ₹208' -> (203, 208)."""
    if not s:
        return None
    nums = [float(n.replace(",", "")) for n in _NUM.findall(s)]
    if not nums:
        return None
    return (min(nums[:2]), max(nums[:2]))


def kilos(unit: str | None) -> float | None:
    """'1 kg' -> 1; '2 x 1 kg' -> 2; '500 g' -> 0.5; '1 l' -> 1 (litres treated like kg for ranking)."""
    if not unit:
        return None
    u = unit.lower().replace(" ", "")
    m = re.search(r"(?:(\d+)x)?([\d.]+)(kg|ltr|litre|ml|g|l)(?![a-z])", u)  # finds "1kg" inside "1pack(1kg)"
    if not m:
        return None
    v = float(m.group(2)) * (1 / 1000 if m.group(3) in ("g", "ml") else 1)
    return v * (float(m.group(1)) if m.group(1) else 1.0)


def seen_on_screen(price: str, seen: str) -> bool:
    rng = money(price)
    if not rng:
        return False
    def found(v: float) -> bool:
        txt = f"{v:.2f}".rstrip("0").rstrip(".")
        cands = {txt, f"{v:.2f}", f"{v:,.2f}", f"{int(v):,}" if v == int(v) else txt}
        return any(re.search(rf"(?<![\d.,]){re.escape(c)}(?![\d])", seen) for c in cands)
    return all(found(v) for v in set(rng))


RIDE_CLASSES = (  # first match wins
    ("XL / SUV", ("xl", "uberxl", "suv")),
    ("Premium", ("premier", "premium", "prime plus", "black", "comfort")),
    ("Sedan", ("sedan",)),
    ("Auto", ("auto",)),
    ("Bike / Scooty", ("bike", "moto", "scooty")),
    ("Any (range)", ("book any",)),
    ("Economy car", ("go", "mini", "economy", "cab", "priority")),
)
# Not point-to-point passenger rides: never compared, whatever an app reports.
NOT_A_RIDE = re.compile(r"\b(parcel|rental|rentals|hourly|intercity|outstation|delivery|send)\b", re.I)


def ride_class(name: str) -> str:
    n = name.lower()
    for cls, keys in RIDE_CLASSES:
        if any(re.search(rf"\b{k}\b", n) for k in keys):
            return cls
    return "Other"


# ---------------------------------------------------------------------------
# runner
# ---------------------------------------------------------------------------
@dataclass
class AppRun:
    app: str
    status: str
    summary: str
    seconds: float
    cost_usd: float
    reports: list[dict[str, Any]] = field(default_factory=list)
    seen: str = ""
    log_dir: str = ""
    adds: int = 0      # cart taps counted by the executor (ground truth, not the model's word)
    removes: int = 0


def _leave_app(device: Device) -> None:
    for _ in range(3):
        device.key("KEYCODE_BACK")
        time.sleep(0.4)
    device.key("KEYCODE_HOME")
    time.sleep(0.8)


def run_per_app(kind: str, query: str, apps: list[str], *, provider: str, device: Device, agent_kwargs: dict[str, Any],
                ask: Callable, confirm: Callable, cart_check: bool = False) -> list[AppRun]:
    runs: list[AppRun] = []
    for app_id in apps:
        conn = connectors.get(app_id)
        if not any(p in device.list_packages() for p in conn.packages):
            print(f"\n■ {conn.name}: not installed, skipping")
            runs.append(AppRun(conn.name, "skipped", "not installed", 0, 0))
            continue
        if kind == "rides":
            task = (f"Get ride prices in {conn.name} from my current location to: {query}. Open {conn.name} directly.\n"
                    f"{conn.entry_hint('ride_quote')}\nThen call report_quotes(app='{conn.name}', ...) and finish.")
        else:
            task = (f"Price check in {conn.name} for: {query}. Open {conn.name} directly.\n{conn.entry_hint('grocery_quote')}"
                    + (conn.entry_hint("grocery_cart") if cart_check else "- Do NOT add anything to the cart.\n")
                    + f"Then call report_quotes(app='{conn.name}', ...) and finish.")
        if not conn.verified:
            task += "\n(Note: this app's guide is unverified; be extra careful.)"
        print(f"\n■ {conn.name}")
        device.key("KEYCODE_HOME")
        agent = build_agent(provider, device, **agent_kwargs)
        ex = Executor(device, vision=agent.vision, ask=ask, confirm=confirm, policy=Policy(cart_edits=cart_check))
        r = agent.run(task, executor=ex)
        print(f"  {r.status}: {r.summary}  ({r.steps} actions, {r.seconds}s, ≈${r.cost_usd})")
        runs.append(AppRun(conn.name, r.status, r.summary, r.seconds, r.cost_usd, ex.reports,
                           " \n ".join(ex.seen_text).replace(",", ""), str(r.log_dir), ex.adds, ex.removes))
        if ex.adds > ex.removes:
            print(f"  ⚠⚠ {conn.name}: added {ex.adds} unit(s) but removed only {ex.removes} - CHECK THE {conn.name.upper()} CART")
        _leave_app(device)
    return runs


# ---------------------------------------------------------------------------
# comparison + report
# ---------------------------------------------------------------------------
def _quotes(run: AppRun) -> list[dict[str, Any]]:
    out = []
    for rep in run.reports:
        if rep["kind"] == "quotes":
            for it in rep["items"]:
                rng = money(it.get("price"))
                if not rng:
                    continue
                out.append({**it, "app": run.app, "low": rng[0], "high": rng[1],
                            "verified": seen_on_screen(it["price"], run.seen)})
    return out


def compare_rides(runs: list[AppRun]) -> dict[str, Any]:
    quotes = [q | {"class": ride_class(q["name"])} for r in runs for q in _quotes(r) if not NOT_A_RIDE.search(q["name"])]
    by_class: dict[str, list[dict[str, Any]]] = {}
    for q in quotes:
        by_class.setdefault(q["class"], []).append(q)
    best = {c: min(qs, key=lambda q: q["low"]) for c, qs in by_class.items()}
    return {"quotes": quotes, "best_per_class": best,
            "cheapest_overall": min((q for q in quotes if q["class"] != "Any (range)"), key=lambda q: q["low"], default=None)}


def compare_grocery(runs: list[AppRun], query: str = "") -> dict[str, Any]:
    """Best listing per app = the requested pack size if the query names one (cheapest such listing), else the
    lowest price per kg. Apps are ranked by that listing's price; cart deltas are shown as the real payable amount
    only when the cart check used that same listing (otherwise they would compare different packs)."""
    want_kg = kilos(next(iter(re.findall(r"\d+(?:\.\d+)?\s*(?:kg|g|l|ml)\b", query.lower())), None))
    per_app = []
    for r in runs:
        qs = _quotes(r)
        for q in qs:
            kg = kilos(q.get("unit_size"))
            q["per_kg"] = round(q["low"] / kg, 2) if kg else None
        carts = {rep["stage"]: rep for rep in r.reports if rep["kind"] == "cart"}
        cart_info: dict[str, Any] = {}
        if carts or r.adds:
            before, with_item, after = (carts.get(k) for k in ("before", "with_item", "after"))
            norm = lambda c: sorted((l["name"].lower()[:30], int(l.get("qty", 1))) for l in (c or {}).get("lines", []))  # noqa: E731
            cart_info = {
                "to_pay_before": (money(before["to_pay"]) or (None,))[0] if before else None,
                "to_pay_with_item": (money(with_item["to_pay"]) or (None,))[0] if with_item else None,
                "fees_with_item": with_item.get("fees") if with_item else None,
                # restored only if the model's before/after match AND the executor saw as many removes as adds
                "restored": bool(before and after and norm(before) == norm(after)) and r.adds == r.removes,
                "adds": r.adds, "removes": r.removes,
                "before_lines": (before or {}).get("lines"), "after_lines": (after or {}).get("lines"),
            }
            if cart_info["to_pay_before"] is not None and cart_info["to_pay_with_item"] is not None:
                cart_info["delta"] = round(cart_info["to_pay_with_item"] - cart_info["to_pay_before"], 2)
        exact = [q for q in qs if want_kg and kilos(q.get("unit_size")) == want_kg]
        best = (min(exact, key=lambda q: q["low"]) if exact
                else min(qs, key=lambda q: (q["per_kg"] if q["per_kg"] else q["low"])) if qs else None)
        if best and cart_info:
            with_lines = next((rep["lines"] for rep in r.reports if rep["kind"] == "cart" and rep["stage"] == "with_item"), [])
            key = best["name"].lower()[:18]
            cart_info["same_listing"] = any(
                key in l["name"].lower() and (not l.get("price") or (money(l["price"]) or (None,))[0] == best["low"])
                for l in with_lines)
        per_app.append({"app": r.app, "status": r.status, "quotes": qs, "cart": cart_info, "best": best,
                        "size_match": bool(exact)})
    ranked = sorted((a for a in per_app if a["best"]), key=lambda a: (not a["size_match"], a["best"]["low"]))
    return {"per_app": per_app, "ranking": [a["app"] for a in ranked]}


def _flag(q: dict[str, Any]) -> str:
    return "" if q["verified"] else "  ⚠ not found in on-screen text (screenshot-only / unverified)"


def print_rides(cmp: dict[str, Any], runs: list[AppRun], dest: str) -> None:
    print(f"\n══ Ride prices to {dest} ══")
    for cls, q in sorted(cmp["best_per_class"].items(), key=lambda kv: kv[1]["low"]):
        others = [o for o in cmp["quotes"] if o["class"] == cls and o is not q]
        alt = "; ".join(f"{o['app']} {o['name']} {o['price']}" for o in sorted(others, key=lambda o: o["low"]))
        promo = f" (was {q['original_price']})" if q.get("original_price") else ""
        print(f"  {cls:<14} cheapest: {q['app']} {q['name']} {q['price']}{promo}{_flag(q)}" + (f"\n{'':17}also: {alt}" if alt else ""))
    if cmp["cheapest_overall"]:
        c = cmp["cheapest_overall"]
        print(f"\n  ➜ Cheapest overall: {c['app']} {c['name']} at {c['price']}")
    for r in runs:
        notes = "; ".join(rep.get("notes", "") for rep in r.reports if rep["kind"] == "quotes" and rep.get("notes"))
        print(f"  · {r.app}: {r.status}" + (f" — {notes}" if notes else ""))


def print_grocery(cmp: dict[str, Any], query: str) -> None:
    print(f"\n══ Price check: {query} ══")
    for a in cmp["per_app"]:
        b = a["best"]
        if not b:
            print(f"  {a['app']:<17} no matching listing reported ({a['status']})")
            continue
        per = f", ₹{b['per_kg']}/kg" if b.get("per_kg") else ""
        was = f" (MRP {b['original_price']})" if b.get("original_price") else ""
        print(f"  {a['app']:<17} {b['name']} {b.get('unit_size') or ''}: {b['price']}{was}{per}{_flag(b)}")
        if b.get("promo"):
            print(f"  {'':17} offer: {b['promo']}")
        c = a["cart"]
        if c:
            if "delta" in c:
                tag = "" if c.get("same_listing", True) else "  [cart check used a different pack - not comparable]"
                print(f"  {'':17} real payable: To Pay ₹{c['to_pay_before']:g} → ₹{c['to_pay_with_item']:g} "
                      f"(+₹{c['delta']:g} incl. fees){tag}")
                if c.get("fees_with_item"):
                    print(f"  {'':17} bill: {c['fees_with_item']}")
            why = "" if c["restored"] else f" (added {c.get('adds', 0)}, removed {c.get('removes', 0)})"
            print(f"  {'':17} cart restored: {'✅ yes' if c['restored'] else '❌ NO - check your cart!'}{why}")
    if cmp["ranking"]:
        print(f"\n  ➜ Cheapest listing: {cmp['ranking'][0]}  (ranking by item price: {' < '.join(cmp['ranking'])})")
        same = [a for a in cmp["per_app"] if a["cart"].get("same_listing") and "delta" in a["cart"]]
        if len(same) >= 2:
            w = min(same, key=lambda a: a["cart"]["delta"])
            print(f"  ➜ Cheapest to actually order (incl. fees): {w['app']} (+₹{w['cart']['delta']:g})")


def save(kind: str, query: str, runs: list[AppRun], cmp: dict[str, Any], runs_dir: pathlib.Path = pathlib.Path("runs")) -> pathlib.Path:
    runs_dir.mkdir(exist_ok=True)
    p = runs_dir / f"compare-{kind}-{dt.datetime.now():%Y%m%d-%H%M%S}.json"
    p.write_text(json.dumps({"kind": kind, "query": query, "comparison": cmp,
                             "runs": [{k: v for k, v in r.__dict__.items() if k != "seen"} for r in runs]},
                            indent=2, default=str, ensure_ascii=False))
    return p
