"""Checks a uiautomator dump for claude-phone accessibility problems.

Usage: python a11y_check.py <dump.xml> [--package dev.clavent] [--min-px 156]
Prints "<file> | unlabeled: [...] | <48dp: [...]". 156 px = 48 dp at the test phone's 520 dpi.
"""

import argparse
import os
import re
import sys
import xml.etree.ElementTree as ET


SCRIMS = {"Gezinme menüsünü kapat", "Close navigation menu"}


def check(path: str, package: str, min_px: int) -> tuple[list, list]:
    root = ET.parse(path).getroot()
    unlabeled, small = [], []
    for n in root.iter("node"):
        if n.get("package") != package or n.get("clickable") != "true":
            continue
        own = (n.get("text") or "") + (n.get("content-desc") or "")
        kids = "".join((c.get("text") or "") + (c.get("content-desc") or "") for c in n.iter("node"))
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds", "[0,0][0,0]")))
        # Nodes clipped by a scroll edge are a few px tall; they are not real targets.
        # The drawer scrim ("close navigation menu") is Material's own dismiss area, not a control.
        if (n.get("content-desc") or "") in SCRIMS:
            continue
        if (y2 - y1) < 24 or (x2 - x1) < 24:
            continue
        if not own and not kids:
            unlabeled.append(n.get("bounds"))
        if (x2 - x1) < min_px or (y2 - y1) < min_px:
            small.append(((own or kids)[:24], n.get("bounds")))
    return unlabeled, small


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("dump")
    ap.add_argument("--package", default="dev.clavent")
    ap.add_argument("--min-px", type=int, default=156)
    a = ap.parse_args()
    try:
        unlabeled, small = check(a.dump, a.package, a.min_px)
    except ET.ParseError as e:
        print(f"{os.path.basename(a.dump)} | parse error: {e}")
        return 2
    print(f"{os.path.basename(a.dump)} | unlabeled: {unlabeled} | <48dp: {small}")
    return 0 if not unlabeled and not small else 1


if __name__ == "__main__":
    sys.exit(main())
