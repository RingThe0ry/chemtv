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
    try
      set minimized of w to true
    end try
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

START_JS = r"""
(function () {
  if (/just a moment|attention required|verify you are human/i.test(document.title)) return 'challenge';
  if (window.__ct) return 'started';
  var src = __KNOWN__;
  if (!src) {
    var imgs = Array.prototype.slice.call(document.images);
    var pick = imgs.find(function (i) {
      var s = i.currentSrc || i.src || '', a = i.alt || '';
      return /asset\/images\/(large|medium)|-gra-0001|graphical/i.test(s) ||
             /abstract image|toc graphic|graphical abstract/i.test(a);
    });
    if (pick) src = pick.currentSrc || pick.src;
    if (!src) {
      var m = document.querySelector('meta[property="og:image"]');
      if (m && m.content && !/cover|logo|default|placeholder/i.test(m.content)) src = m.content;
    }
  }
  if (!src) return document.readyState === 'complete' ? 'none' : 'loading';
  var urls = [src];
  if (/\/medium\//.test(src)) urls.unshift(src.replace('/medium/', '/large/'));
  var errors = [];
  function fromImg(img) {
    // The page already shows the graphic; copy its pixels (same-origin, so no network needed).
    var c = document.createElement('canvas');
    c.width = img.naturalWidth; c.height = img.naturalHeight;
    var g = c.getContext('2d');
    g.fillStyle = '#fff'; g.fillRect(0, 0, c.width, c.height);
    g.drawImage(img, 0, 0);
    return c.toDataURL('image/png');
  }
  window.__ct = { state: 'busy' };
  (async function () {
    for (const u of urls) {
      try {
        const r = await fetch(u, { credentials: 'include' });
        if (!r.ok) { errors.push('HTTP ' + r.status + ' ' + u); continue; }
        const b = await r.blob();
        if (b.type && !/^image\//.test(b.type)) { errors.push('type ' + b.type + ' ' + u); continue; }
        const d = await new Promise(function (res) {
          const fr = new FileReader(); fr.onload = function () { res(fr.result); }; fr.readAsDataURL(b);
        });
        window.__ct = { state: 'done', data: d, src: u };
        return;
      } catch (e) { errors.push(String(e) + ' ' + u); }
    }
    try {
      var el = Array.prototype.slice.call(document.images).find(function (i) {
        return (i.currentSrc || i.src) === src && i.complete && i.naturalWidth > 0;
      });
      if (!el) {
        el = new Image(); el.src = src;
        await new Promise(function (res, rej) { el.onload = res; el.onerror = function () { rej('img load error'); }; });
      }
      window.__ct = { state: 'done', data: fromImg(el), src: src };
      return;
    } catch (e) { errors.push('canvas: ' + String(e)); }
    window.__ct = { state: 'fail', why: errors.join(' | ').slice(0, 300) };
  })();
  return 'started';
})();
"""


def slug(doi):
    return re.sub(r"[^a-z0-9]+", "-", doi.lower()).strip("-")


def article_url(p):
    doi = p["doi"]
    if doi.startswith("10.1021/"):
        return f"https://pubs.acs.org/doi/{doi}"
    if doi.startswith("10.1002/"):
        return f"https://onlinelibrary.wiley.com/doi/{doi}"
    return f"https://doi.org/{doi}"


def grab(win, p):
    osa(SET_URL, win, article_url(p))
    known = json.dumps(p.get("image_remote") or "")
    js = START_JS.replace("__KNOWN__", known)
    deadline = time.time() + 45
    state = ""
    while time.time() < deadline:
        time.sleep(2)
        try:
            state = osa(EXEC_JS, win, js)
        except RuntimeError as e:
            if "Apple Events" in str(e) or "JavaScript" in str(e):
                log("Chrome blocks JavaScript from Apple Events. Turn on Chrome > View > Developer > "
                    "Allow JavaScript from Apple Events, then run again.")
                sys.exit(2)
            state = "error"
            continue
        if state in ("started",):
            break
        if state == "none" and time.time() > deadline - 30:
            return None, "no graphic found on page"
    if state != "started":
        return None, f"page state {state!r}"
    for _ in range(20):
        time.sleep(1)
        st = osa(EXEC_JS, win, "window.__ct ? window.__ct.state : 'none'")
        if st == "done":
            data = osa(EXEC_JS, win, "window.__ct.data")
            return base64.b64decode(data.split(",", 1)[1]), "ok"
        if st == "fail":
            return None, "image fetch refused: " + osa(EXEC_JS, win, "window.__ct.why || ''")
    return None, "image fetch timed out"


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
        for p in todo[:MAX_PER_RUN]:
            try:
                data, why = grab(win, p)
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
            log(f"  ok {p['doi']} ({out.stat().st_size // 1024} KB)")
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
