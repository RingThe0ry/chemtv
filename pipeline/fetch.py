"""Step 1 (GitHub Actions, daily): pull journal RSS feeds, enrich, shortlist.

Writes data/candidates.json: the shortlist Claude ranks each morning.
"""
import calendar
import html
import datetime as dt
import re
import sys
import time
from urllib.parse import quote

import feedparser

from common import (DATA, DOI_RE, MAILTO, clean_doi, get, keyword_score,
                    load_config, load_json, save_json, strip_html)

NOW = dt.datetime.now(dt.timezone.utc)
TODAY = NOW.date().isoformat()
IMG_RE = re.compile(r"<img[^>]+src=[\"']([^\"']+)[\"']", re.I)


def entry_date(e):
    for key in ("published_parsed", "updated_parsed", "created_parsed"):
        v = e.get(key)
        if v:
            return dt.datetime.fromtimestamp(calendar.timegm(v), dt.timezone.utc).date().isoformat()
    for key in ("dc_date", "prism_publicationdate", "prism_coverdate"):
        v = e.get(key)
        if v and re.match(r"\d{4}-\d{2}-\d{2}", v):
            return v[:10]
    return None


def entry_doi(e):
    for key in ("prism_doi", "dc_identifier", "id", "link"):
        d = clean_doi(e.get(key, ""))
        if d:
            return d
    return None


def entry_authors(e):
    names = [a.get("name", "").strip() for a in e.get("authors", []) if a.get("name")]
    if len(names) == 1 and ("," in names[0] or " and " in names[0]):
        names = [n.strip() for n in re.split(r",| and ", names[0]) if n.strip()]
    return names


def parse_feed(journal, url, log):
    try:
        r = get(url, headers={"Accept": "application/rss+xml, application/xml;q=0.9, */*;q=0.8"})
    except Exception as ex:
        log.append(f"FAIL {journal['abbrev']} {url}: {ex}")
        return []
    if r.status_code != 200:
        log.append(f"FAIL {journal['abbrev']} {url}: HTTP {r.status_code}")
        return []
    feed = feedparser.parse(r.content)
    out = []
    for e in feed.entries:
        doi = entry_doi(e)
        title = strip_html(e.get("title", ""))
        if not doi or not title:
            continue
        body_html = ""
        if e.get("content"):
            body_html = e["content"][0].get("value", "")
        body_html = body_html or e.get("summary", "") or e.get("description", "")
        img = None
        all_html = " ".join([c.get("value", "") for c in e.get("content", [])] + [e.get("summary", "") or ""])
        m = IMG_RE.search(all_html or body_html or "")
        if m:
            img = html.unescape(m.group(1))
            if img.startswith("/"):
                img = "https://pubs.acs.org" + img if "acs.org" in url else img
        text = strip_html(body_html)
        # Feeds often prefix the body with the citation line / DOI; drop it.
        text = re.sub(r"^.*?(DOI:\s*" + re.escape(doi) + r"|doi:" + re.escape(doi) + r")\s*", "", text, flags=re.I)
        text = DOI_RE.sub("", text).strip(" .")
        # Wiley puts a one-line TOC blurb before "ABSTRACT"; keep the real abstract.
        if re.search(r"\bABSTRACT\b", text):
            text = re.split(r"\bABSTRACT\b", text, maxsplit=1)[1].strip(" :")
        out.append({
            "doi": doi,
            "title": title,
            "journal": journal["name"],
            "abbrev": journal["abbrev"],
            "link": e.get("link") or f"https://doi.org/{doi}",
            "published": entry_date(e),
            "authors": entry_authors(e),
            "rss_text": text if len(text) > 250 else "",
            "image_url": img,
        })
    log.append(f"ok   {journal['abbrev']:<22} {len(out):>3} items  {url}")
    return out


SKIP_TITLES = re.compile(r"^(issue (editorial masthead|publication information)|correction to|retraction|"
                         r"expression of concern|editorial|in this issue|masthead)", re.I)


def crossref_journal(journal, cutoff, log):
    """ACS blocks RSS from cloud runners; Crossref lists the same papers (often with abstracts)."""
    for issn in journal["crossref_issn"]:
        out, cursor = [], "*"
        try:
            for _ in range(6):
                url = (f"https://api.crossref.org/journals/{issn}/works?filter=from-created-date:{cutoff},"
                       f"type:journal-article&rows=500&cursor={cursor}"
                       f"&select=DOI,title,author,created,abstract,URL")
                if MAILTO:
                    url += f"&mailto={MAILTO}"
                r = get(url, timeout=60)
                if r.status_code != 200:
                    raise RuntimeError(f"HTTP {r.status_code}")
                msg = r.json()["message"]
                items = msg.get("items", [])
                for it in items:
                    title = strip_html((it.get("title") or [""])[0])
                    doi = (it.get("DOI") or "").lower()
                    if not doi or not title or SKIP_TITLES.match(title):
                        continue
                    parts = (it.get("created") or {}).get("date-parts", [[None]])[0]
                    published = "-".join(f"{x:02d}" for x in parts) if parts and parts[0] else None
                    authors = [" ".join(x for x in (a.get("given"), a.get("family")) if x)
                               for a in it.get("author", [])]
                    abstract = re.sub(r"^(Abstract|ABSTRACT)\s*:?\s*", "", strip_html(it.get("abstract", "")))
                    out.append({
                        "doi": doi, "title": title, "journal": journal["name"], "abbrev": journal["abbrev"],
                        "link": it.get("URL") or f"https://doi.org/{doi}", "published": published,
                        "authors": [a for a in authors if a],
                        "rss_text": abstract if len(abstract) > 250 else "", "image_url": None,
                    })
                cursor = msg.get("next-cursor")
                if len(items) < 500 or not cursor:
                    break
            log.append(f"ok   {journal['abbrev']:<22} {len(out):>3} items  crossref:{issn}")
            return out
        except Exception as ex:
            log.append(f"FAIL {journal['abbrev']} crossref:{issn}: {ex}")
    return []


def springer_figure(doi):
    """Nature-family papers: Figure 1 on Springer's static CDN, derived from the DOI."""
    m = re.match(r"10\.1038/s(\d{5})-(\d{3})-(\d{5})-\w$", doi)
    if not m:
        return None
    j, yr, num = m.groups()
    return (f"https://static-content.springer.com/image/art%3A{quote(doi, safe='')}/MediaObjects/"
            f"{j}_{2000 + int(yr) % 1000}_{int(num)}_Fig1_HTML.png")


def openalex(doi):
    url = f"https://api.openalex.org/works/doi:{doi}"
    if MAILTO:
        url += f"?mailto={MAILTO}"
    r = get(url)
    if r.status_code != 200:
        return {}
    w = r.json()
    res = {}
    inv = w.get("abstract_inverted_index")
    if inv:
        pos = sorted((p, word) for word, ps in inv.items() for p in ps)
        res["abstract"] = " ".join(word for _, word in pos)
    auths = w.get("authorships") or []
    if auths:
        res["authors"] = [a["author"]["display_name"] for a in auths if a.get("author")]
        corr = [a for a in auths if a.get("is_corresponding")] or auths[-1:]
        c = corr[-1]
        inst = (c.get("institutions") or [{}])[0].get("display_name")
        name = c["author"]["display_name"]
        res["lab"] = f"{name.split()[-1]} Lab · {inst}" if inst else f"{name.split()[-1]} Lab"
        res["corresponding"] = name
    if w.get("publication_date"):
        res["published"] = w["publication_date"]
    return res


def crossref_abstract(doi):
    url = f"https://api.crossref.org/works/{doi}"
    if MAILTO:
        url += f"?mailto={MAILTO}"
    r = get(url)
    if r.status_code != 200:
        return ""
    return strip_html(r.json().get("message", {}).get("abstract", ""))


def enrich(p, cache):
    c = cache.get(p["doi"])
    if c is None:
        c = {"cached": TODAY}
        try:
            c.update(openalex(p["doi"]))
        except Exception as ex:
            print(f"  openalex failed {p['doi']}: {ex}")
        if not c.get("abstract") and not p.get("rss_text"):
            try:
                c["abstract"] = crossref_abstract(p["doi"])
            except Exception as ex:
                print(f"  crossref failed {p['doi']}: {ex}")
        cache[p["doi"]] = c
        time.sleep(0.15)
    abstract = p.get("rss_text") or c.get("abstract") or ""
    abstract = re.sub(r"^(Abstract|ABSTRACT)\s*:?\s*", "", abstract).strip()
    p["abstract"] = abstract
    if c.get("authors"):
        p["authors"] = c["authors"]
    p["lab"] = c.get("lab", "")
    if not p.get("published") and c.get("published"):
        p["published"] = c["published"]
    return p


def main():
    cfg = load_config()
    window = int(cfg.get("window_days", 14))
    cutoff = (NOW - dt.timedelta(days=window)).date().isoformat()
    seen = load_json(DATA / "seen.json", {})
    cache = load_json(DATA / "cache.json", {})
    log = []

    papers = {}
    for j in cfg["journals"]:
        found = []
        for url in j.get("urls", []):          # publisher feed first: it carries the TOC graphic
            found += parse_feed(j, url, log)
        if j.get("crossref_issn"):
            found += crossref_journal(j, cutoff, log)
        for p in found:
            have = papers.get(p["doi"])
            if have is None:
                papers[p["doi"]] = p
            else:
                for k in ("image_url", "rss_text", "published"):
                    if not have.get(k) and p.get(k):
                        have[k] = p[k]
    # Feeds only list the newest few days, so remember every graphic link we have ever seen.
    images = load_json(DATA / "images.json", {})
    for p in papers.values():
        if p.get("image_url"):
            images[p["doi"]] = {"url": p["image_url"], "seen": TODAY}
        p["image_url"] = (p.get("image_url") or (images.get(p["doi"]) or {}).get("url")
                          or springer_figure(p["doi"]))
    print("\n".join(log))

    for doi, p in papers.items():
        seen.setdefault(doi, TODAY)
        # Feeds sometimes list only the issue date; the first day we saw a paper is a good proxy.
        p["published"] = p.get("published") or seen[doi]
        if p["published"] > TODAY:
            p["published"] = seen[doi]
    recent = [p for p in papers.values() if max(p["published"], seen[p["doi"]]) >= cutoff]
    print(f"{len(papers)} papers in feeds, {len(recent)} within {window} days")

    for p in recent:
        p["kw_score"], p["kw_topics"] = keyword_score(cfg, p["title"], p.get("rss_text", ""))
    recent.sort(key=lambda p: -p["kw_score"])

    # Enrich the most promising titles, then rescore with full abstracts.
    to_enrich = [p for p in recent if p["kw_score"] > 0][:200]
    for i, p in enumerate(to_enrich):
        enrich(p, cache)
        p["kw_score"], p["kw_topics"] = keyword_score(cfg, p["title"], p["abstract"])
    to_enrich.sort(key=lambda p: -p["kw_score"])
    shortlist = [p for p in to_enrich if p.get("abstract")][: int(cfg.get("claude_shortlist", 80))]

    out = []
    for i, p in enumerate(shortlist, 1):
        out.append({
            "id": i, "doi": p["doi"], "title": p["title"], "journal": p["journal"], "abbrev": p["abbrev"],
            "published": p["published"], "authors": p["authors"], "lab": p.get("lab", ""),
            "abstract": p["abstract"], "image_url": p.get("image_url"), "image_rss": p.get("image_rss", []),
            "link": p["link"],
            "kw_score": p["kw_score"], "kw_topics": p["kw_topics"],
        })
    save_json(DATA / "candidates.json", {
        "generated_at": NOW.isoformat(timespec="seconds"),
        "window_days": window,
        "feed_log": log,
        "papers": out,
    })

    keep_after = (NOW - dt.timedelta(days=window + 21)).date().isoformat()
    save_json(DATA / "seen.json", {d: s for d, s in seen.items() if s >= keep_after})
    save_json(DATA / "images.json", {d: v for d, v in images.items() if v.get("seen", TODAY) >= keep_after})
    save_json(DATA / "cache.json", {d: c for d, c in cache.items() if c.get("cached", TODAY) >= keep_after})
    print(f"shortlisted {len(out)} papers -> data/candidates.json")
    if not out:
        sys.exit("No candidates found; check feed_log above.")


if __name__ == "__main__":
    main()
