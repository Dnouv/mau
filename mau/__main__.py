"""CLI.

  uv run mau doctor                          # check device + credentials
  uv run mau observe                         # what the agent "sees" right now (no LLM)
  uv run mau act tap '{"element_id": 5}'     # run ONE tool by hand (no LLM) - for testing the harness
  uv run mau run "set an alarm for 6:30 tomorrow"            # provider auto-detected from .env
  uv run mau run "book me a cab" --provider openai --model gpt-6.1-terra --max-usd 0.10
"""

from __future__ import annotations

import argparse
import json
import os
import pathlib
import sys

from dotenv import load_dotenv

from .device import Device, DeviceError

load_dotenv()


def _device(args: argparse.Namespace) -> Device:
    try:
        d = Device(args.serial)
        d.wait_for_boot()
        return d
    except DeviceError as e:
        sys.exit(f"device: {e}")


def _provider(args: argparse.Namespace) -> str:
    if args.provider != "auto":
        return args.provider
    if os.environ.get("OPENAI_API_KEY") and not os.environ.get("ANTHROPIC_API_KEY"):
        return "openai"
    return "anthropic"


def cmd_connectors(args: argparse.Namespace) -> None:
    from . import connectors

    for c in connectors.ALL:
        print(f"{c.id:<11} {c.name:<17} {c.category:<8} {','.join(c.packages):<34} "
              f"workflows={','.join(c.workflows) or '-'} popups={len(c.popups)}{'' if c.verified else '  (unverified)'}")


def cmd_doctor(args: argparse.Namespace) -> None:
    d = _device(args)
    g = lambda p: d.shell(f"getprop {p}").strip()  # noqa: E731
    print(f"device   {d.serial}  {g('ro.product.manufacturer')} {g('ro.product.model')}  "
          f"{d.size.width}x{d.size.height}  android {g('ro.build.version.release')}")
    print(f"focused  {d.foreground_app()}")
    print(f"openai   {'key found' if os.environ.get('OPENAI_API_KEY') else '-'}")
    print(f"claude   {'key found' if os.environ.get('ANTHROPIC_API_KEY') else '- (or `ant auth login`)'}")


def _print_obs(out, save_as: str = "runs/observe.jpg") -> None:
    if isinstance(out.content, str):
        print(("ERROR: " if out.is_error else "") + out.content)
        return
    print(out.content[0]["text"])
    if out.screenshot:
        p = pathlib.Path(save_as)
        p.parent.mkdir(exist_ok=True)
        p.write_bytes(out.screenshot)
        print(f"\nscreenshot -> {p.resolve()}")


def cmd_observe(args: argparse.Namespace) -> None:
    from .tools import Executor

    _print_obs(Executor(_device(args), vision=not args.no_vision).observe())


def cmd_act(args: argparse.Namespace) -> None:
    """Manual single step. Observes first so element ids match the screen you last saw."""
    from .tools import Executor

    ex = Executor(
        _device(args),
        vision=not args.no_vision,
        ask=lambda q, o: "(no answer: manual mode)",
        confirm=lambda s: (print(f"[confirmation requested] {s} -> auto-DECLINED in manual mode"), False)[1],
    )
    ex.observe()
    params = json.loads(args.json)
    if args.expect and "element_id" in params:
        el = next((e for e in ex.elements if e.id == params["element_id"]), None)
        if el is None or args.expect.lower() not in el.label.lower():
            sys.exit(f"refused: element [{params['element_id']}] is {el.label if el else 'missing'!r}, expected {args.expect!r}")
    _print_obs(ex.run(args.tool, params))


def _agent_kwargs(args: argparse.Namespace) -> dict:
    return dict(model=args.model, effort=args.effort, vision=not args.no_vision, max_steps=args.max_steps,
                max_usd=args.max_usd, detail=args.detail)


def _io(args: argparse.Namespace):
    answers = list(args.answer or [])
    scripted = bool(answers) or not sys.stdin.isatty()

    def ask(q, opts):
        a = answers.pop(0) if answers else ("(no answer available)" if scripted else input(f"  🙋 {q} {opts or ''} > "))
        print(f"  🙋 {q}  -> {a}")
        return a

    def confirm(summary):
        if scripted:  # unattended runs can never approve anything irreversible
            print(f"  🛑 confirmation requested: {summary}  -> auto-DECLINED (unattended run)")
            return False
        return input(f"  🛑 {summary}  approve? [y/N] > ").strip().lower() in {"y", "yes"}

    return ask, confirm


def cmd_compare(args: argparse.Namespace) -> None:
    from . import workflows as wf

    provider = _provider(args)
    dev = _device(args)
    default_apps = {"rides": "uber,ola,rapido", "grocery": "zepto,instamart,amazon_now"}[args.kind]
    apps = [a.strip() for a in (args.apps or default_apps).split(",") if a.strip()]
    ask, confirm = _io(args)
    print(f"▶ compare {args.kind}: {args.query!r} across {', '.join(apps)}   [{provider}:{args.model or 'default'}, "
          f"≤${args.max_usd}/app]{'  + cart check' if args.cart_check else ''}")
    runs = wf.run_per_app(args.kind, args.query, apps, provider=provider, device=dev, agent_kwargs=_agent_kwargs(args),
                          ask=ask, confirm=confirm, cart_check=args.cart_check)
    if args.kind == "rides":
        cmp = wf.compare_rides(runs)
        wf.print_rides(cmp, runs, args.query)
    else:
        cmp = wf.compare_grocery(runs, args.query)
        wf.print_grocery(cmp, args.query)
    total = sum(r.cost_usd for r in runs)
    path = wf.save(args.kind, args.query, runs, cmp)
    print(f"\n  total ≈${total:.4f} · {sum(r.seconds for r in runs):.0f}s · details {path}")


def cmd_run(args: argparse.Namespace) -> None:
    task = args.task or input("What should I do? > ")
    provider = _provider(args)
    dev = _device(args)
    from .tools import Executor
    from .workflows import build_agent

    agent = build_agent(provider, dev, **_agent_kwargs(args))
    ask, confirm = _io(args)
    print(f"▶ {task}   [{provider}:{agent.model}{', effort=' + args.effort if args.effort else ''}]")
    r = agent.run(task, executor=Executor(dev, vision=not args.no_vision, ask=ask, confirm=confirm))
    icon = {"success": "✅", "failed": "❌", "needs_user": "🙋"}.get(r.status, "•")
    print(f"\n{icon} {r.status}: {r.summary}")
    print(f"   {r.steps} actions · {r.seconds}s · ≈${r.cost_usd} · log {r.log_dir}")


def main() -> None:
    p = argparse.ArgumentParser(prog="mau")
    p.add_argument("--serial", help="adb serial (default: first device)")
    sub = p.add_subparsers(dest="cmd", required=True)
    sub.add_parser("doctor").set_defaults(fn=cmd_doctor)

    o = sub.add_parser("observe")
    o.add_argument("--no-vision", action="store_true")
    o.set_defaults(fn=cmd_observe)

    a = sub.add_parser("act", help="run one tool by hand, no LLM")
    a.add_argument("tool")
    a.add_argument("json", nargs="?", default="{}")
    a.add_argument("--no-vision", action="store_true")
    a.add_argument("--expect", help="refuse unless the target element's label contains this text")
    a.set_defaults(fn=cmd_act)

    r = sub.add_parser("run")
    r.add_argument("task", nargs="?")
    c = sub.add_parser("compare", help="compare prices across apps (rides | grocery)")
    c.add_argument("kind", choices=["rides", "grocery"])
    c.add_argument("query", help="destination (rides) or product (grocery)")
    c.add_argument("--apps", help="comma-separated connector ids (default rides: uber,ola,rapido; grocery: zepto,instamart,amazon_now)")
    c.add_argument("--cart-check", action="store_true",
                   help="grocery: add 1 unit, read the real To Pay incl. fees, then restore the cart exactly")
    c.set_defaults(fn=cmd_compare)
    sub.add_parser("connectors", help="list app connectors").set_defaults(fn=cmd_connectors)
    for sp in (r, c):
        _common(sp)
    r.set_defaults(fn=cmd_run)

    args = p.parse_args()
    args.fn(args)


def _common(r: argparse.ArgumentParser) -> None:
    r.add_argument("--provider", choices=["auto", "openai", "anthropic"], default="auto")
    r.add_argument("--model", help="default: gpt-6-luna (openai) / claude-opus-5-5 (anthropic)")
    r.add_argument("--effort", help="reasoning effort (openai: minimal|low|medium|high; anthropic: low..max)")
    r.add_argument("--no-vision", action="store_true", help="element list only, no screenshots")
    r.add_argument("--detail", default="high", choices=["low", "high", "auto", "original"], help="openai image detail")
    r.add_argument("--max-steps", type=int, default=30)
    r.add_argument("--answer", action="append", help="scripted reply to ask_user (repeatable); implies unattended mode")
    r.add_argument("--max-usd", type=float, default=0.25, help="hard per-run spend cap, per app in compare (openai backend)")


if __name__ == "__main__":
    main()
