"""Step 2: merge Claude's rankings (or the keyword fallback), fetch graphics, write feed/feed.json."""
import datetime as dt
import io
import re
from html import unescape

from PIL import Image

from common import (DATA, FEED, IMG, get, load_config, load_json, save_json, slug)

NOW = dt.datetime.now(dt.timezone.utc)
OG_RE = re.compile(r'<meta[^>]+property=["\']og:image["\'][^>]+content=["\']([^"\']+)', re.I)
MAX_W = 1400


def parse_ts(s):
    try:
        return dt.datetime.fromisoformat(s.replace("Z", "+00:00"))
    except Exception:
        return None


def fetch_image(p):
    """Download the TOC/graphical abstract, normalise to PNG; return relative path or None."""
    name = f"{slug(p['doi'])}.png"
    path = IMG / name
    if path.exists():
        return f"img/{name}"
    urls = [u for u in [p.get("image_url")] if u]
    if not urls:
        try:
            r = get(p["link"], headers={"Accept": "text/html"})
            m = OG_RE.search(r.text) if r.status_code == 200 else None
            if m:
                urls.append(m.group(1))
                p["og_image"] = m.group(1)
        except Exception:
            pass
    for u in urls:
        try:
            r = get(u, headers={"Accept": "image/avif,image/webp,image/png,image/*;q=0.8",
                                "Referer": p["link"]})
            if r.status_code != 200 or not r.headers.get("content-type", "").startswith("image"):
                print(f"  image HTTP {r.status_code} {u}")
                continue
            data = r.content
            if "svg" in r.headers.get("content-type", "") or u.split("?")[0].endswith(".svg"):
                import cairosvg  # ACS often serves the TOC graphic as SVG
                data = cairosvg.svg2png(bytestring=data, output_width=MAX_W, background_color="white")
            im = Image.open(io.BytesIO(data))
            im = im.convert("RGBA") if im.mode in ("P", "LA", "RGBA") else im.convert("RGB")
            if im.mode == "RGBA":  # TOC art goes on a white card
                bg = Image.new("RGB", im.size, "white")
                bg.paste(im, mask=im.split()[3])
                im = bg
            if im.width > MAX_W:
                im = im.resize((MAX_W, round(im.height * MAX_W / im.width)), Image.LANCZOS)
            if im.width < 120 or im.height < 60:
                continue  # logos/spacers, not a graphic
            if not 0.6 <= im.width / im.height <= 12:
                print(f"  image rejected (odd shape {im.width}x{im.height}) {u}")
                continue
            IMG.mkdir(parents=True, exist_ok=True)
            im.save(path, "PNG")
            return f"img/{name}"
        except Exception as ex:
            print(f"  image failed {u}: {ex}")
    return None


def main():
    cfg = load_config()
    n = int(cfg.get("feed_size", 30))
    cand = load_json(DATA / "candidates.json", {"papers": []})
    ranks = load_json(DATA / "rankings.json", {})

    papers = cand["papers"]
    ranked_by = "keywords"
    rmap = {}
    rts = parse_ts(ranks.get("generated_at", "")) if ranks else None
    if rts and NOW - rts < dt.timedelta(hours=60):
        rmap = {r["doi"].lower(): r for r in ranks.get("rankings", []) if r.get("doi")}
        ranked_by = "claude"

    top_kw = max([p["kw_score"] for p in papers] + [1])
    for p in papers:
        r = rmap.get(p["doi"])
        if r:
            p["score"] = int(r.get("score", 0))
            p["topics"] = r.get("topics") or p["kw_topics"]
            p["why"] = r.get("why", "")
            p["highlights"] = r.get("highlights", [])
        else:
            # Unranked papers get a damped keyword score so Claude-ranked ones lead.
            p["score"] = int(70 * p["kw_score"] / top_kw) if not rmap else int(30 * p["kw_score"] / top_kw)
            p["topics"] = p["kw_topics"]
            p["why"], p["highlights"] = "", []

    papers.sort(key=lambda p: p["published"], reverse=True)
    papers.sort(key=lambda p: -p["score"])
    chosen = [p for p in papers if p["score"] > 0][:n]

    for p in chosen:  # older pipeline runs may have stored text with leftover entities
        for k in ("title", "abstract"):
            p[k] = re.sub(r"\s+", " ", unescape(unescape(p.get(k) or ""))).strip()
    out = []
    for p in chosen:
        img = fetch_image(p)
        # Publishers often block cloud servers but not home networks: let the TV try the original.
        remote = None if img else (p.get("image_url") or p.get("og_image"))
        out.append({
            "doi": p["doi"], "title": p["title"], "journal": p["journal"], "abbrev": p["abbrev"],
            "published": p["published"], "authors": p["authors"], "lab": p.get("lab", ""),
            "abstract": p["abstract"], "image": img, "image_remote": remote,
            "image_rss": [] if (img or remote) else p.get("image_rss", []), "topics": p["topics"][:2],
            "score": p["score"], "why": p["why"], "highlights": p["highlights"],
            "url": f"https://doi.org/{p['doi']}",
        })

    keep = {o["image"].split("/", 1)[1] for o in out if o["image"]}
    for f in IMG.glob("*.png"):
        if f.name not in keep:
            f.unlink()

    save_json(FEED / "feed.json", {
        "generated_at": NOW.isoformat(timespec="seconds"),
        "ranked_by": ranked_by,
        "papers": out,
    })
    with_img = sum(1 for o in out if o["image"])
    print(f"feed.json: {len(out)} papers ({with_img} with graphics), ranked by {ranked_by}")


if __name__ == "__main__":
    main()
