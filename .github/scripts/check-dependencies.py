#!/usr/bin/env python3
"""Fails when a library that ends up in the APK has a known vulnerability.

  python3 -I .github/scripts/check-dependencies.py deps.txt

deps.txt is the output of `./gradlew -q :app:dependencies --configuration releaseRuntimeClasspath`.
Every resolved Maven coordinate is looked up in the OSV database (https://osv.dev, the source GitHub's
and Google's advisories feed into) with one batch request; only names and versions of public libraries
are sent. Advisories listed in .github/osv-ignore.txt (one id per line, "#" comments: say why) are
waived. If OSV can't be reached the check warns and passes, so an outage never blocks a release. The
weekly run sets OSV_REQUIRED=true: it tries three times, about a minute apart, and then fails, so it is
never green without a check.
"""
import json, os, re, sys, time, urllib.request

deps = set()
for line in open(sys.argv[1], encoding="utf-8"):
    m = re.search(r"[+\\]--- ([\w.\-]+):([\w.\-]+)(?::(\S+|\{[^}]*\}))?(?: -> (\S+))?", line)
    if not m:
        continue
    # "1.2 -> 1.4": the resolved version is the second; "{strictly 1.2} -> 1.2" and "name -> 1.2" likewise.
    version = m.group(4) or m.group(3)
    if not version or not re.fullmatch(r"[\w.\-+]+", version):
        continue
    deps.add((f"{m.group(1)}:{m.group(2)}", version))
deps = sorted(deps)
if not deps:
    sys.exit("::error title=Dependency check::no dependencies found in " + sys.argv[1])

ignore = set()
path = ".github/osv-ignore.txt"
if os.path.exists(path):
    for line in open(path, encoding="utf-8"):
        line = line.split("#")[0].strip()
        if line:
            ignore.add(line)

body = json.dumps({"queries": [{"package": {"ecosystem": "Maven", "name": n}, "version": v} for n, v in deps]}).encode()
required = os.environ.get("OSV_REQUIRED") == "true"
tries = 3 if required else 1
for attempt in range(1, tries + 1):
    try:
        req = urllib.request.Request("https://api.osv.dev/v1/querybatch", data=body, headers={"Content-Type": "application/json"})
        with urllib.request.urlopen(req, timeout=60) as r:
            results = json.load(r)["results"]
        if len(results) != len(deps):
            raise ValueError("unexpected answer")
        break
    except Exception as e:  # noqa: BLE001
        if attempt < tries:
            print(f"OSV could not be asked ({type(e).__name__}), try {attempt} of {tries}; trying again in a minute", flush=True)
            time.sleep(60)
        elif required:
            sys.exit(f"::error title=Dependency check::The vulnerability database (osv.dev) could not be asked ({type(e).__name__}), {tries} tries. None of the {len(deps)} libraries were checked. Run this check again later.")
        else:
            print(f"::warning title=Dependency check skipped::OSV could not be asked ({type(e).__name__}); {len(deps)} libraries not checked this time")
            sys.exit(0)

bad = 0
for (name, version), res in zip(deps, results):
    ids = [v["id"] for v in res.get("vulns", [])]
    open_ids = [i for i in ids if i not in ignore]
    for i in ids:
        if i in ignore:
            print(f"waived: {name}:{version} {i}")
    if open_ids:
        bad += 1
        print(f"::error title=Vulnerable library::{name}:{version} has {', '.join(open_ids)} (https://osv.dev/vulnerability/{open_ids[0]}). Update it, or waive it in {path} with a reason.")
if bad:
    sys.exit(1)
print(f"No known vulnerabilities in the {len(deps)} libraries of the release build.")
