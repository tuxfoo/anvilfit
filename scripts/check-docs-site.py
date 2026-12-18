#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-or-later
"""Checks the built documentation site: every internal link and #anchor exists, every page is in the
menu, nothing is loaded from other sites, and working notes aren't published.
Usage: check-docs-site.py <built site> [base path, e.g. /anvilfit]"""
import sys
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import unquote, urlsplit

root = Path(sys.argv[1]).resolve()
base = sys.argv[2].rstrip("/") if len(sys.argv) > 2 else ""
PRIVATE = ["plan.html", "play-store.html", "plan.md", "play-store.md"]


class Page(HTMLParser):
    def __init__(self):
        super().__init__()
        self.ids, self.links, self.loads, self.h1 = set(), [], [], 0

    def handle_starttag(self, tag, attrs):
        a = dict(attrs)
        if a.get("id"): self.ids.add(a["id"])
        if tag == "h1": self.h1 += 1
        if tag == "a" and a.get("href"): self.links.append(a["href"])
        if tag == "link" and a.get("href"): self.loads.append(a["href"])
        if a.get("src"): self.loads.append(a["src"])


pages = {}
for f in root.rglob("*.html"):
    p = Page(); p.feed(f.read_text(encoding="utf-8")); pages[f] = p

errors = [f"{n}: a working note is published" for n in PRIVATE if (root / n).exists()]
if root / "index.html" not in pages: errors.append("no index.html")


def target(page, path):
    if not path: return page
    if path.startswith("/"):
        if base and not (path + "/").startswith(base + "/"): return None
        f = root / path[len(base):].lstrip("/")
    else: f = page.parent / path
    f = f.resolve()
    return f / "index.html" if f.is_dir() else f


linked = set()
for f, p in pages.items():
    name = f.relative_to(root)
    if p.h1 != 1: errors.append(f"{name}: {p.h1} main headings instead of 1")
    for href in p.links + p.loads:
        u = urlsplit(href)
        if u.scheme or u.netloc:
            if href in p.loads: errors.append(f"{name}: loads {href} from another site")
            continue
        t = target(f, unquote(u.path))
        if t is None or not t.is_file(): errors.append(f"{name}: broken link {href}"); continue
        if t != f: linked.add(t)
        if u.fragment and t in pages and unquote(u.fragment) not in pages[t].ids: errors.append(f"{name}: no such heading {href}")
errors += [f"{f.relative_to(root)}: no page links to it" for f in pages if f not in linked and f.name != "index.html"]
print("\n".join(errors) or f"{len(pages)} pages, all links work")
sys.exit(bool(errors))
