# SPDX-License-Identifier: AGPL-3.0-or-later
"""Reads `gradle dependencies` output files, asks OSV.dev about each resolved Maven package, and
prints any with published advisories. Exit code 1 if there are some."""
import json
import re
import sys
import urllib.request

packages = set()
for path in sys.argv[1:]:
    with open(path) as f:
        for line in f:
            m = re.search(r"--- ([\w.\-]+):([\w.\-]+):([\w.\-]+)(?: -> ([\w.\-]+))?", line)
            if m:
                packages.add((m[1], m[2], m[4] or m[3]))
packages = sorted(packages)
query = {"queries": [{"package": {"ecosystem": "Maven", "name": f"{g}:{a}"}, "version": v} for g, a, v in packages]}
req = urllib.request.Request("https://api.osv.dev/v1/querybatch", data=json.dumps(query).encode(),
                             headers={"Content-Type": "application/json", "User-Agent": "dependency-audit"})
with urllib.request.urlopen(req, timeout=60) as res:
    results = json.load(res)["results"]
bad = [(f"{g}:{a}:{v}", [x["id"] for x in r["vulns"]]) for (g, a, v), r in zip(packages, results) if r.get("vulns")]
print(f"{len(packages)} Maven packages checked, {len(bad)} with advisories")
for name, ids in bad:
    print(f"  {name}: {', '.join(ids)} (https://osv.dev/vulnerability/{ids[0]})")
sys.exit(1 if bad else 0)
