"""One-time backfill: graphic links for papers already past the ACS feed window, from ChemASAP's public feed."""
import json
import sys
import urllib.request

from common import DATA, load_json, save_json

seen = load_json(DATA / "seen.json", {})
want = {d for d in seen if d.startswith(("10.1021/", "10.1038/"))}
req = urllib.request.Request(
    "https://api.baranlab.org/api/feed?journals=jacs,ol,joc,acscatal,jmedchem,acsmedchemlett,medchemlett,nchem&limit=0",
    headers={"User-Agent": "ChemTV personal screensaver (one-time backfill)"})
try:
    data = json.load(urllib.request.urlopen(req, timeout=60))
except Exception as ex:
    sys.exit(f"ChemASAP fetch failed: {ex}")
images = load_json(DATA / "images.json", {})
added = 0
for a in data.get("articles", []):
    d = (a.get("doi") or "").lower()
    if d in want and a.get("imageUrl") and d not in images:
        images[d] = {"url": a["imageUrl"], "seen": seen[d]}
        added += 1
save_json(DATA / "images.json", images)
print(f"backfill: {len(data.get('articles', []))} ChemASAP articles, {added} graphic links added for our papers")
