"""Turn a uiautomator XML dump into a compact, numbered element list for the model.

The same shape will later come from AccessibilityNodeInfo on-device.
"""

from __future__ import annotations

import re
import xml.etree.ElementTree as ET
from dataclasses import dataclass

_BOUNDS = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")


@dataclass
class Element:
    id: int
    cls: str
    text: str
    desc: str
    res_id: str
    bounds: tuple[int, int, int, int]
    clickable: bool
    long_clickable: bool
    scrollable: bool
    editable: bool
    checkable: bool
    checked: bool
    selected: bool
    focused: bool

    @property
    def center(self) -> tuple[int, int]:
        x1, y1, x2, y2 = self.bounds
        return (x1 + x2) // 2, (y1 + y2) // 2

    @property
    def label(self) -> str:
        return (self.text or self.desc or self.res_id.split("/")[-1]).strip()

    def render(self) -> str:
        kind = self.cls.rsplit(".", 1)[-1]
        parts = [f"[{self.id}] {kind}"]
        if self.text:
            parts.append(f'"{_clip(self.text)}"')
        if self.desc and self.desc != self.text:
            parts.append(f'desc="{_clip(self.desc)}"')
        if not self.text and not self.desc and self.res_id:
            parts.append(f"id={self.res_id.split('/')[-1]}")
        flags = [
            name
            for name, on in (
                ("click", self.clickable),
                ("longclick", self.long_clickable),
                ("scroll", self.scrollable),
                ("edit", self.editable),
                ("checked" if self.checked else "unchecked", self.checkable),
                ("selected", self.selected),
                ("focused", self.focused),
            )
            if on
        ]
        if flags:
            parts.append("{" + ",".join(flags) + "}")
        x, y = self.center
        parts.append(f"@({x},{y})")
        return " ".join(parts)


def _clip(s: str, n: int = 80) -> str:
    s = " ".join(s.split())
    return s if len(s) <= n else s[: n - 1] + "…"


def parse(xml: str, screen_w: int, screen_h: int) -> list[Element]:
    root = ET.fromstring(xml)
    elements: list[Element] = []
    for node in root.iter("node"):
        a = node.attrib
        m = _BOUNDS.match(a.get("bounds", ""))
        if not m:
            continue
        x1, y1, x2, y2 = map(int, m.groups())
        # drop off-screen / zero-size nodes
        x1, y1, x2, y2 = max(0, x1), max(0, y1), min(screen_w, x2), min(screen_h, y2)
        if x2 - x1 < 4 or y2 - y1 < 4:
            continue
        t = lambda k: a.get(k) == "true"  # noqa: E731
        cls = a.get("class", "")
        el = Element(
            id=0,
            cls=cls,
            text=a.get("text", ""),
            desc=a.get("content-desc", ""),
            res_id=a.get("resource-id", ""),
            bounds=(x1, y1, x2, y2),
            clickable=t("clickable"),
            long_clickable=t("long-clickable"),
            scrollable=t("scrollable"),
            editable="EditText" in cls or (t("focusable") and "edit" in cls.lower()),
            checkable=t("checkable"),
            checked=t("checked"),
            selected=t("selected"),
            focused=t("focused"),
        )
        interesting = (
            el.clickable or el.long_clickable or el.scrollable or el.editable or el.checkable or el.text or el.desc
        )
        if interesting:
            elements.append(el)
    # stable reading order: top-to-bottom, left-to-right
    elements.sort(key=lambda e: (e.bounds[1], e.bounds[0]))
    for i, el in enumerate(elements, 1):
        el.id = i
    return elements


def render(elements: list[Element], package: str, screen_w: int, screen_h: int) -> str:
    head = f"App: {package} | screen {screen_w}x{screen_h} px | {len(elements)} elements"
    return head + "\n" + "\n".join(e.render() for e in elements)


def element_at(elements: list[Element], x: int, y: int) -> Element | None:
    """Smallest clickable element containing the point (what a tap would hit)."""
    hits = [
        e
        for e in elements
        if e.bounds[0] <= x <= e.bounds[2] and e.bounds[1] <= y <= e.bounds[3]
    ]
    if not hits:
        return None
    area = lambda e: (e.bounds[2] - e.bounds[0]) * (e.bounds[3] - e.bounds[1])  # noqa: E731
    clickable = [e for e in hits if e.clickable] or hits
    return min(clickable, key=area)
