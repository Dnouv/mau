"""Known interruptions handled deterministically, before the model ever sees the screen.

Rules live on connectors (app-specific) plus a few global ones (see connectors/__init__.py).
Rules may only press dismiss-style buttons, never anything that pays, rates, tips or books;
the executor double-checks every press against the irreversible-word list.
"""

from __future__ import annotations

from . import connectors
from .connectors import PopupRule
from .screen import Element


def match(package: str, elements: list[Element]) -> tuple[PopupRule, Element] | None:
    norm = lambda t: " ".join(t.split()).lower()  # noqa: E731 - apps pad labels with odd whitespace
    labels = [norm(e.label) for e in elements if e.label]
    ids = [e.res_id for e in elements if e.res_id]
    for rule in connectors.popup_rules(package):
        if not all(any(t in l for l in labels) for t in rule.must_contain):
            continue
        if not all(any(i.endswith("/" + suffix) or i == suffix for i in ids) for suffix in rule.must_have_ids):
            continue
        for e in elements:
            lab = norm(e.label)
            if not lab or not (e.clickable or e.cls.endswith("Button")):
                continue
            if lab in rule.press or any(lab.startswith(p) for p in rule.press_prefix):
                return rule, e
    return None
