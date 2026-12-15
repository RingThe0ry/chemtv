#!/usr/bin/env python3
"""ChemTV graphics helper (runs on your Mac).

Publishers show bot checks to servers and to the TV, but not to your everyday Chrome.
This opens a background Chrome window, visits each feed paper that has no graphic yet,
grabs its TOC / graphical-abstract image from inside the page, and pushes the images to
the repo. The repo's "Paper feed" Action then adds them to feed.json for the TV.

Runs every 2 hours via launchd (see 05_graphics_setup.sh), only while Chrome is open.
Needs Chrome > View > Developer > "Allow JavaScript from Apple Events".
"""
import base64
import random
import json
import re
import subprocess
import sys
import tempfile
import time
from pathlib import Path

HOME = Path.home() / ".chemtv"
REPO = HOME / "repo"
LOG = HOME / "graphics.log"
MAX_PER_RUN = 40
MAX_ACS_PER_RUN = 8        # ACS rate-limits quick page loads ("crawl prevention")
ACS_PAUSE = (20, 40)       # seconds between ACS pages


def log(msg):
    line = time.strftime("%m-%d %H:%M:%S ") + msg
    print(line, flush=True)
    with open(LOG, "a") as f:
        f.write(line + "\n")


def sh(*args, check=True, cwd=None):
    return subprocess.run(args, cwd=cwd, check=check, capture_output=True, text=True)


def osa(script, *argv):
    r = subprocess.run(["osascript", "-e", script, *argv], capture_output=True, text=True)
    if r.returncode != 0:
        raise RuntimeError(r.stderr.strip())
    return r.stdout.strip()


NEW_WINDOW = '''
on run argv
  tell application "Google Chrome"
    set w to make new window
    return id of w
  end tell
end run'''
SET_URL = '''
on run argv
  tell application "Google Chrome" to set URL of active tab of (window id ((item 1 of argv) as integer)) to (item 2 of argv)
end run'''
EXEC_JS = '''
on run argv
  tell application "Google Chrome" to return execute active tab of (window id ((item 1 of argv) as integer)) javascript (item 2 of argv)
end run'''
CLOSE = '''
on run argv
  tell application "Google Chrome" to close (window id ((item 1 of argv) as integer))
end run'''

LIST_JS = r"""
(function () {
  if (/just a moment|attention required|verify you are human/i.test(document.title)) return 'challenge';
  if (document.readyState !== 'complete') return 'loading';
  window.scrollTo(0, Math.min(document.body.scrollHeight, 1200));  // wake lazy-loaded figures
  return JSON.stringify(Array.prototype.slice.call(document.images).map(function (i) {
    var box = i.closest('figure, section, [class*="abstract"], [class*="Abstract"]');
    var lazy = i.getAttribute('data-src') || i.getAttribute('data-original') || i.getAttribute('data-lazy-src') || '';
    if (lazy && !/^http/.test(lazy)) { try { lazy = new URL(lazy, location.href).href; } catch (e) {} }
    var real = i.currentSrc || i.src || '';
    return { s: (lazy && (!real || /^data:|blank|placeholder|loading/i.test(real))) ? lazy : real,
             a: i.alt || '', w: i.naturalWidth, h: i.naturalHeight,
             c: (i.className || '') + ' ' + (box ? (box.className || '') + ' ' + (box.id || '') : '') };
  }));
})();
"""

# Opened as a top-level page, an image is same-origin, so its pixels can be copied.
COPY_JS = r"""
(function () {
  var i = document.images[0];
  if (!i || !i.complete || !i.naturalWidth) return '';
  var c = document.createElement('canvas');
  c.width = i.naturalWidth; c.height = i.naturalHeight;
  var g = c.getContext('2d');
  g.fillStyle = '#fff'; g.fillRect(0, 0, c.width, c.height);
  g.drawImage(i, 0, 0);
  return c.toDataURL('image/png');
})();
"""

SKIP = re.compile(r"crawlprevention|governor|SiteBuilderAssets|cover|logo|icon|banner|badge|avatar|orcid|altmetric|crossmark|\.svg|"
                  r"pixel|spacer|ad[sx]?/|advert|journal-image|social", re.I)


def choose(images):
    best, best_score = None, 0
    for im in images:
        src = im.get("s", "")
        if not src.startswith("http") or SKIP.search(src):
            continue
        w, h = im.get("w") or 0, im.get("h") or 0
        loaded = w > 0
        if loaded and (w < 250 or h < 100):
            continue
        ctx = (im.get("a", "") + " " + im.get("c", "")).lower()
        score = (1 + min(w * h / 2e5, 3)) if loaded else 0.5  # not loaded yet (lazy) still counts
        if re.search(r"abstract|toc|graphic", ctx):
            score += 6
        if re.search(r"content_public|asset/images|-gra-|/fig|graphical", src, re.I):
            score += 3
        if score > best_score:
            best, best_score = src, score
    return best


def slug(doi):
    return re.sub(r"[^a-z0-9]+", "-", doi.lower()).strip("-")


def article_url(p):
    doi = p["doi"]
    if doi.startswith("10.1021/"):
        return f"https://pubs.acs.org/doi/{doi}"
    if doi.startswith("10.1002/"):
        return f"https://onlinelibrary.wiley.com/doi/{doi}"
    return f"https://doi.org/{doi}"


class Throttled(Exception):
    pass


def js(win, code):
    try:
        return osa(EXEC_JS, win, code)
    except RuntimeError as e:
        if "Apple Events" in str(e) or "JavaScript" in str(e):
            log("Chrome blocks JavaScript from Apple Events. Turn on Chrome > View > Developer > "
                "Allow JavaScript from Apple Events, then run again.")
            sys.exit(2)
        return "error"


def grab(win, p):
    src = p.get("image_remote")
    if not src:
        osa(SET_URL, win, article_url(p))
        # Keep looking until the abstract graphic shows up; ACS fills it in after the page "loads".
        deadline, res, images, loaded_at = time.time() + 45, "", [], None
        while time.time() < deadline:
            time.sleep(1.5)
            if "crawlprevention" in js(win, "location.href"):
                raise Throttled()
            res = js(win, LIST_JS)
            if not res.startswith("["):
                continue
            images = json.loads(res)
            src = choose(images)
            if src:
                break
            loaded_at = loaded_at or time.time()
            if time.time() - loaded_at > 15:
                break
        if not src:
            if not res.startswith("["):
                return None, f"page never loaded ({res})"
            real = [im for im in images if (im.get("w") or 0) > 2 and "adroll" not in im.get("s", "")]
            seen = "; ".join(f"{im['s'].split('?')[0][-50:]} {im['w']}x{im['h']}" for im in real)[:300]
            return None, f"no graphic after 15 s ({len(real)} real images: {seen})"
    osa(SET_URL, win, src)
    for _ in range(20):
        time.sleep(1.5)
        data = js(win, COPY_JS)
        if data.startswith("data:image"):
            return base64.b64decode(data.split(",", 1)[1]), "ok " + src[:90]
    return None, "image would not load: " + src[:120]


def main():
    HOME.mkdir(exist_ok=True)
    if sh("pgrep", "-x", "Google Chrome", check=False).returncode != 0:
        log("Chrome isn't open; skipping this run.")
        return
    sh("git", "pull", "-q", "--rebase", "origin", "main", cwd=REPO)
    feed = json.loads((REPO / "feed" / "feed.json").read_text())
    img_dir = REPO / "feed" / "img"
    img_dir.mkdir(parents=True, exist_ok=True)
    todo = [p for p in feed["papers"] if not p.get("image") and not (img_dir / f"{slug(p['doi'])}.png").exists()]
    log(f"{len(feed['papers'])} papers in feed, {len(todo)} need graphics")
    if not todo:
        return

    win = osa(NEW_WINDOW)
    added = []
    try:
        acs_done = 0
        for p in todo[:MAX_PER_RUN]:
            is_acs = p["doi"].startswith("10.1021/")
            if is_acs:
                if acs_done >= MAX_ACS_PER_RUN:
                    continue
                if acs_done:
                    time.sleep(random.uniform(*ACS_PAUSE))
                acs_done += 1
            try:
                data, why = grab(win, p)
            except Throttled:
                log("ACS is rate-limiting this browser (crawl prevention). Stopping; the next run will continue.")
                break
            except RuntimeError as e:
                data, why = None, str(e)[:120]
            if not data:
                log(f"  -  {p['doi']}: {why}")
                continue
            with tempfile.NamedTemporaryFile(suffix=".img", delete=False) as t:
                t.write(data)
            out = img_dir / f"{slug(p['doi'])}.png"
            r = subprocess.run(["sips", "-s", "format", "png", "-Z", "1400", t.name, "--out", str(out)],
                               capture_output=True, text=True)
            Path(t.name).unlink(missing_ok=True)
            if r.returncode != 0 or not out.exists():
                log(f"  -  {p['doi']}: could not convert image")
                continue
            added.append(out)
            log(f"  ok {p['doi']} ({out.stat().st_size // 1024} KB)  {why[3:]}")
    finally:
        try:
            osa(CLOSE, win)
        except RuntimeError:
            pass

    if added:
        sh("git", "add", *[str(a.relative_to(REPO)) for a in added], cwd=REPO)
        sh("git", "-c", "user.name=ChemTV Mac helper", "-c", "user.email=chemtv@localhost",
           "commit", "-qm", f"graphics: {len(added)} from Mac helper", cwd=REPO)
        for _ in range(3):
            if sh("git", "push", "-q", "origin", "main", cwd=REPO, check=False).returncode == 0:
                log(f"pushed {len(added)} graphics; the feed rebuilds in ~1 minute")
                break
            sh("git", "pull", "-q", "--rebase", "origin", "main", cwd=REPO, check=False)
        else:
            log("push failed; will retry next run")


if __name__ == "__main__":
    main()
