#!/usr/bin/env python3
"""Quick live health checker for Lagoon Movies backends.json.

Usage:
    python3 scripts/check-servers.py [--all] [--timeout 10]
"""
import argparse
import concurrent.futures
import json
import ssl
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
CTX = ssl.create_default_context()


def fetch_json(url, headers=None, timeout=10):
    hdrs = {"User-Agent": UA, "Accept": "application/json, */*"}
    if headers:
        hdrs.update(headers)
    req = urllib.request.Request(url, headers=hdrs)
    t0 = time.monotonic()
    try:
        with urllib.request.urlopen(req, timeout=timeout, context=CTX) as r:
            body = r.read(262144).decode("utf-8", "replace")
            return r.status, int((time.monotonic() - t0) * 1000), body, None
    except urllib.error.HTTPError as e:
        return e.code, int((time.monotonic() - t0) * 1000), "", f"HTTP {e.code}"
    except Exception as e:
        return 0, int((time.monotonic() - t0) * 1000), "", f"{type(e).__name__}: {e}"


def probe_backend(spec, timeout):
    base = spec["baseUrl"].rstrip("/")
    typ = spec["type"]
    name = spec["name"]
    stage = spec.get("stage", 2)
    enabled = spec.get("enabled", True)
    tmo = min(max(timeout, (spec.get("listingTimeoutMs", 0) or 0) / 1000.0 + 2), 20)
    results = []

    if typ == "stremio":
        checks = [("manifest", f"{base}/manifest.json")]
        if "movie" in spec.get("mediaTypes", []):
            checks.append(("matrix", f"{base}/stream/movie/tt0133093.json"))
            checks.append(("rrr", f"{base}/stream/movie/tt8178634.json"))
            checks.append(("sita_ramam", f"{base}/stream/movie/tt20850406.json"))
        if "series" in spec.get("mediaTypes", []):
            checks.append(("bb_s1e1", f"{base}/stream/series/tt0903747:1:1.json"))
        for label, url in checks:
            st, ms, body, err = fetch_json(url, timeout=tmo)
            detail = err or ""
            if st == 200 and label != "manifest":
                try:
                    arr = json.loads(body).get("streams") or []
                    direct = sum(
                        1 for s in arr
                        if isinstance(s, dict)
                        and str(s.get("url", "")).startswith(("http://", "https://"))
                        and not s.get("infoHash")
                    )
                    detail = f"{direct}/{len(arr)} direct"
                except Exception:
                    detail = "bad-json"
            elif st == 200:
                try:
                    detail = f"v{json.loads(body).get('version', '?')}"
                except Exception:
                    detail = "bad-json"
            results.append((label, st, ms, detail))
    elif typ == "vegaplay":
        hdrs = {"Referer": spec.get("referer") or f"{base}/", "Origin": base}
        for label, path in [("rrr", "/watch/tt8178634"), ("bb_s1e1", "/series/tt0903747/s-01/ep-01")]:
            st, ms, body, err = fetch_json(base + path, headers=hdrs, timeout=timeout)
            detail = err or ("__PA_PLAY__" if "__PA_PLAY__" in body else "no-payload")
            results.append((label, st, ms, detail))
    elif typ == "lemovie":
        hdrs = {"Referer": spec.get("referer") or f"{base}/", "Origin": base}
        st, ms, body, err = fetch_json(f"{base}/api/check/movie/603", headers=hdrs, timeout=timeout)
        detail = err or body[:60].replace("\n", " ")
        results.append(("check_matrix", st, ms, detail))
    elif typ == "archive-direct":
        q = urllib.parse.quote('title:"Sita Ramam" AND mediatype:movies')
        st, ms, body, err = fetch_json(
            f"{base}/advancedsearch.php?q={q}&fl[]=identifier&rows=3&output=json", timeout=timeout
        )
        if st == 200:
            try:
                detail = f"numFound={json.loads(body).get('response', {}).get('numFound', 0)}"
            except Exception:
                detail = "bad-json"
        else:
            detail = err or ""
        results.append(("search", st, ms, detail))

    return {"id": spec["id"], "name": name, "stage": stage, "enabled": enabled, "results": results}


def main():
    parser = argparse.ArgumentParser(description="Health check Lagoon Movies backends.json")
    parser.add_argument("--all", action="store_true", help="Include disabled backends")
    parser.add_argument("--timeout", type=int, default=10, help="Default HTTP timeout in seconds")
    parser.add_argument("--file", default="freedooom/assets/backends.json", help="Path to backends.json")
    args = parser.parse_args()

    specs = json.loads(Path(args.file).read_text())
    targets = [s for s in specs if args.all or s.get("enabled", True)]
    with concurrent.futures.ThreadPoolExecutor(max_workers=min(16, max(1, len(targets)))) as ex:
        rows = list(ex.map(lambda s: probe_backend(s, args.timeout), targets))

    healthy = 0
    for r in rows:
        flag = "ON " if r["enabled"] else "OFF"
        summary = " | ".join(f"{k}:{st} {ms}ms ({d})" for k, st, ms, d in r["results"])
        ok = any(st == 200 and k != "manifest" and not d.startswith(("0/", "no-payload", "bad-json")) for k, st, _, d in r["results"])
        if r["enabled"] and ok:
            healthy += 1
        mark = "OK  " if ok else "FAIL"
        print(f"[{mark}] [{flag} S{r['stage']}] {r['name']:14s}  {summary}")
    print(f"\nHealthy enabled servers: {healthy} / {sum(1 for r in rows if r['enabled'])}")


if __name__ == "__main__":
    main()
