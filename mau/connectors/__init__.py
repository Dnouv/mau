"""Connector registry: look connectors up by id, alias or package."""

from __future__ import annotations

from .base import Connector, PopupRule
from .grocery import CONNECTORS as _GROCERY
from .rides import CONNECTORS as _RIDES

ALL: tuple[Connector, ...] = (*_RIDES, *_GROCERY)
BY_ID: dict[str, Connector] = {c.id: c for c in ALL}

# Generic rules that are safe in any app.
GLOBAL_POPUPS: tuple[PopupRule, ...] = (
    PopupRule("tooltip", press=("ok, got it!", "ok, got it", "got it", "got it!", "okay, got it")),
)


def get(id_or_alias: str) -> Connector:
    key = id_or_alias.strip().lower()
    for c in ALL:
        if key == c.id or key in c.aliases or key == c.name.lower():
            return c
    raise KeyError(f"no connector {id_or_alias!r}; known: {', '.join(BY_ID)}")


def for_package(package: str) -> Connector | None:
    # Several connectors could share a package (Amazon / Amazon Now); the first registered wins for briefing.
    return next((c for c in ALL if package in c.packages), None)


def popup_rules(package: str) -> list[PopupRule]:
    rules = [r for r in GLOBAL_POPUPS]
    for c in ALL:
        if package in c.packages:
            rules.extend(c.popups)
    return rules


def hard_words(package: str) -> tuple[str, ...]:
    return tuple(w for c in ALL if package in c.packages for w in c.hard_words)


def aliases() -> dict[str, tuple[str, ...]]:
    out: dict[str, tuple[str, ...]] = {}
    for c in ALL:
        for a in (c.id, c.name.lower(), *c.aliases):
            out.setdefault(a, c.packages)
    return out


__all__ = ["ALL", "BY_ID", "Connector", "PopupRule", "get", "for_package", "popup_rules", "hard_words", "aliases"]
