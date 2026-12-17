import html, json, os, re, time
from pathlib import Path

import requests
import yaml

ROOT = Path(__file__).resolve().parent.parent
DATA = ROOT / "data"
FEED = ROOT / "feed"
IMG = FEED / "img"

UA = ("Mozilla/5.0 (Macintosh; Intel Mac OS X 14_5) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/126.0 Safari/537.36 ChemTV/1.0 (personal RSS reader)")
MAILTO = os.environ.get("CHEMTV_MAILTO", "")

session = requests.Session()
session.headers.update({"User-Agent": UA, "Accept-Language": "en-US,en;q=0.9"})

DOI_RE = re.compile(r"10\.\d{4,9}/[^\s\"'<>?#]+", re.I)
TAG_RE = re.compile(r"<[^>]+>")


def load_config():
    with open(ROOT / "config" / "interests.yml") as f:
        return yaml.safe_load(f)


def load_json(path, default):
    try:
        with open(path) as f:
            return json.load(f)
    except (FileNotFoundError, json.JSONDecodeError):
        return default


def save_json(path, obj):
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = str(path) + ".tmp"
    with open(tmp, "w") as f:
        json.dump(obj, f, indent=1, ensure_ascii=False)
    os.replace(tmp, path)


def strip_html(s):
    if not s:
        return ""
    s = re.sub(r"(?is)<(script|style).*?</\1>", " ", s)
    s = TAG_RE.sub(" ", s)
    for _ in range(3):  # some feeds escape entities twice ("&amp;gt;")
        u = html.unescape(s)
        if u == s:
            break
        s = u
    return re.sub(r"\s+", " ", s).strip()


def clean_doi(s):
    if not s:
        return None
    m = DOI_RE.search(s)
    if not m:
        return None
    doi = m.group(0).rstrip(".,;)").lower()
    # ACS/Nature/Wiley DOIs have no "/" after the prefix; article URLs append more path after them.
    prefix, _, rest = doi.partition("/")
    if prefix in ("10.1021", "10.1038", "10.1002"):
        doi = prefix + "/" + rest.split("/")[0]
    return doi


def slug(doi):
    return re.sub(r"[^a-z0-9]+", "-", doi.lower()).strip("-")


def get(url, retries=2, **kw):
    kw.setdefault("timeout", 25)
    last = None
    for i in range(retries + 1):
        try:
            r = session.get(url, **kw)
            if r.status_code == 429:
                time.sleep(3 * (i + 1))
                continue
            return r
        except requests.RequestException as e:
            last = e
            time.sleep(1.5 * (i + 1))
    raise last if last else RuntimeError(f"GET failed: {url}")


def keyword_score(cfg, title, text):
    """Cheap relevance score used to shortlist papers (and as a fallback ranking)."""
    t, a = (title or "").lower(), (text or "").lower()
    score, topics = 0.0, {}
    for topic, spec in cfg["topics"].items():
        s = 0.0
        for kw in spec["keywords"]:
            kw = kw.lower()
            s += 3.0 * t.count(kw) + 1.0 * min(a.count(kw), 3)
        s *= spec.get("weight", 1.0)
        if s > 0:
            topics[topic] = s
        score += s
    for kw in cfg.get("boost_keywords", []):
        if kw.lower() in t or kw.lower() in a:
            score += 1.5
    for kw in cfg.get("penalty_keywords", []):
        if kw.lower() in t or kw.lower() in a:
            score -= 6.0
    ranked = [k for k, _ in sorted(topics.items(), key=lambda kv: -kv[1]) if topics[k] >= 3.0][:2]
    return round(score, 2), ranked
