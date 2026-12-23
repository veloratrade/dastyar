#!/usr/bin/env python3
"""2.32.21 owner decisions A and B: a check SKIPped on API 34/35 «judged only on API 30» counts only if the SAME check PASSed on API 30
in the same run. One decision point: `verdict(rows30, row)`. Runs in the release job before the tested APK is uploaded.

    api30_gate.py <dir with emulator-api*/results.json>      exit 1 when any such SKIP has no API 30 PASS
    api30_gate.py --selftest                                  table test of verdict()
"""
import glob, json, os, sys


def verdict(rows30, row):
    """None = fine; otherwise the reason the release must stop."""
    if not row.get("needs_api30_pass"):
        return None
    same = [r for r in rows30 if r.get("check") == row.get("check")]
    if not same:
        return f"API {row.get('api')} «{row.get('check')}» SKIPped for API 30, but API 30 has no such check"
    if any(r.get("status") != "PASS" for r in same):
        return f"API {row.get('api')} «{row.get('check')}» SKIPped for API 30, but API 30 was {', '.join(r.get('status', '?') for r in same)}"
    return None


TABLE = [
    # (API 30 rows, API 34 row, stops the release?)
    ([], {"check": "c", "status": "PASS"}, False),
    ([], {"check": "c", "status": "SKIP", "needs_api30_pass": False}, False),          # e.g. API 35 kernel SKIP: not this rule
    ([], {"check": "c", "status": "SKIP", "needs_api30_pass": True}, True),            # API 30 never ran it
    ([{"check": "c", "status": "PASS"}], {"check": "c", "status": "SKIP", "needs_api30_pass": True}, False),
    ([{"check": "c", "status": "FAIL"}], {"check": "c", "status": "SKIP", "needs_api30_pass": True}, True),
    ([{"check": "c", "status": "SKIP"}], {"check": "c", "status": "SKIP", "needs_api30_pass": True}, True),
    ([{"check": "d", "status": "PASS"}], {"check": "c", "status": "SKIP", "needs_api30_pass": True}, True),  # another check's PASS
]


def selftest():
    bad = [(i, t) for i, t in enumerate(TABLE) if (verdict(t[0], t[1]) is not None) != t[2]]
    for i, t in bad:
        print(f"row {i}: expected stop={t[2]}, got {verdict(t[0], t[1])}")
    print(f"api30_gate selftest: {len(TABLE) - len(bad)}/{len(TABLE)} rows OK")
    return 1 if bad else 0


def main(root):
    rows = {}
    for p in glob.glob(os.path.join(root, "**", "results.json"), recursive=True):
        for r in json.load(open(p, encoding="utf-8")):
            rows.setdefault(str(r.get("api")), []).append(r)
    if "30" not in rows:
        print("::error::api30_gate: no API 30 results.json found under", root)
        return 1
    stops = [v for api, rs in rows.items() if api != "30" for r in rs for v in [verdict(rows["30"], r)] if v]
    n = sum(1 for api, rs in rows.items() if api != "30" for r in rs if r.get("needs_api30_pass"))
    for s in stops:
        print("::error::" + s)
    print(f"api30_gate: {n} check(s) judged only on API 30, {len(stops)} without an API 30 PASS (APIs seen: {sorted(rows)})")
    return 1 if stops else 0


if __name__ == "__main__":
    sys.exit(selftest() if sys.argv[1:] == ["--selftest"] else main(sys.argv[1] if len(sys.argv) > 1 else "."))
