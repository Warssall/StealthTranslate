#!/usr/bin/env python3
"""Generates modelmanager/src/main/resources/model-catalog.json.

Input (default: scripts/data/mozilla-translation-catalog.json, vendored from
Ngoroth/offline-translator-android, Apache-2.0 — an adapter over Mozilla's
Firefox Translations GCS listings):

    { "baseUrl": ..., "routes": [ { source, target, architecture, version,
                                    directory, files: [[role, filename,
                                    compressedBytes, uncompressedBytes, sha256,
                                    generation, v2RecordId], ...] }, ... ] }

Output: StealthTranslate catalog (version 1) with absolute https artifact
URLs, download sizes, and the SHA-256 that must match AFTER decompression.

The script is deterministic (no timestamps unless --stamp) so CI can diff the
result. Run from the repository root:

    python3 scripts/generate_model_catalog.py

Network mode (CI): pass --source-url <raw catalog url> to fetch a fresh
adapter file instead of the vendored copy.
"""
from __future__ import annotations

import argparse
import datetime
import json
import re
import sys
import urllib.request
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
DEFAULT_SOURCE = REPO_ROOT / "scripts" / "data" / "mozilla-translation-catalog.json"
DEFAULT_OUT = REPO_ROOT / "modelmanager" / "src" / "main" / "resources" / "model-catalog.json"

SHA_RE = re.compile(r"^[0-9a-f]{64}$")


def load_source(args: argparse.Namespace) -> dict:
    if args.source_url:
        with urllib.request.urlopen(args.source_url, timeout=60) as resp:  # noqa: S310 - explicit user-provided URL
            return json.loads(resp.read().decode("utf-8"))
    path = Path(args.source)
    if not path.is_file():
        sys.exit(f"source catalog not found: {path}")
    return json.loads(path.read_text(encoding="utf-8"))


def convert(src: dict) -> dict:
    base_url = src["baseUrl"].rstrip("/")
    routes = []
    for route in src["routes"]:
        files = []
        for entry in route["files"]:
            role, name, compressed, uncompressed, sha, _gen, _rid = entry
            if not SHA_RE.match(sha):
                sys.exit(f"bad sha256 for {name}: {sha}")
            if compressed <= 0 or uncompressed <= 0:
                sys.exit(f"bad sizes for {name}")
            files.append(
                {
                    "role": role,
                    "fileName": name,
                    "url": f"{base_url}/{route['directory']}{name}",
                    "downloadBytes": compressed,
                    "installBytes": uncompressed,
                    "sha256": sha,
                }
            )
        if not files:
            continue
        routes.append(
            {
                "source": route["source"],
                "target": route["target"],
                "architecture": route["architecture"],
                "version": route.get("version", "0"),
                "files": files,
            }
        )
    if len(routes) < 10:
        sys.exit(f"suspiciously few routes: {len(routes)}")
    ids = [f"{r['source']}-{r['target']}-{r['architecture']}" for r in routes]
    if len(ids) != len(set(ids)):
        sys.exit("duplicate route ids")
    return {
        "version": 1,
        "generatedAt": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        if True
        else "",
        "source": {
            "project": "mozilla/firefox-translations-models + moz-fx-translations-data GCS",
            "catalogAdapter": "Ngoroth/offline-translator-android mozilla-translation-catalog.json (Apache-2.0)",
            "gcsGenerated": src.get("gcsGenerated", ""),
            "license": "MPL-2.0 (models)",
        },
        "routes": routes,
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", default=str(DEFAULT_SOURCE))
    parser.add_argument("--source-url", default="")
    parser.add_argument("--out", default=str(DEFAULT_OUT))
    parser.add_argument("--stamp", action="store_true", help="keep generatedAt timestamp")
    args = parser.parse_args()

    catalog = convert(load_source(args))
    if not args.stamp:
        catalog["generatedAt"] = "1970-01-01T00:00:00Z"
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(catalog, indent=1, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"wrote {out} ({len(catalog['routes'])} routes)")


if __name__ == "__main__":
    main()
