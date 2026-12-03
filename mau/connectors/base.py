"""Connector = everything app-specific, in one place.

The core agent stays generic (see / tap / type). A connector teaches it one app:
- which packages it is and how to open it fastest (deep link vs launcher)
- popups to dismiss deterministically (zero tokens)
- an app guide injected the first time the agent sees that app in a run
- per-workflow instructions (e.g. how to read ride fares in *this* app)
- extra button words that are irreversible in *this* app (e.g. Uber "Choose Go Sedan")

Add an app = add one Connector. Everything in a guide should come from actually
driving the app (see README "Test log"), not from guesses.
"""

from __future__ import annotations

from dataclasses import dataclass, field


@dataclass(frozen=True)
class PopupRule:
    name: str
    must_contain: tuple[str, ...] = ()       # texts that must be on screen (case-insensitive substring)
    press: tuple[str, ...] = ()              # press first clickable whose label equals one of these...
    press_prefix: tuple[str, ...] = ()       # ...or starts with one of these (case-insensitive)
    must_have_ids: tuple[str, ...] = ()      # resource-id suffixes that must be present (tightens matching)
    package: str | None = None               # filled in from the connector; None = any app


@dataclass(frozen=True)
class Connector:
    id: str                                  # "uber"
    name: str                                # "Uber"
    category: str                            # "ride" | "grocery" | "system"
    packages: tuple[str, ...]
    aliases: tuple[str, ...] = ()
    guide: str = ""                          # injected once per run when the app is first on screen
    workflows: dict[str, str] = field(default_factory=dict)  # workflow id -> app-specific instructions
    popups: tuple[PopupRule, ...] = ()
    hard_words: tuple[str, ...] = ()         # extra irreversible button words for this app
    verified: bool = True                    # False = guide not yet checked on a real device

    def entry_hint(self, workflow: str) -> str:
        return self.workflows.get(workflow, "")
