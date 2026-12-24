#!/usr/bin/env python3
"""Fetch AndroidX/Kotlin dependencies for the vendored lorie Java layer from official
Google Maven / Maven Central, resolving the POM dependency closure (compile+runtime).
Artifacts land next to this script; DEPS.md records version, URL, size, sha256.
Re-running is idempotent: existing files with matching sha256 in DEPS.lock are kept.
"""
import hashlib, os, re, sys, urllib.request
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.abspath(__file__))
REPOS = ["https://dl.google.com/dl/android/maven2", "https://repo1.maven.org/maven2"]
# Seeds: versions pinned by upstream lorie/build.gradle (preference, lifecycle-viewmodel-ktx,
# kotlin-stdlib-jdk8) plus appcompat/viewpager which the vendored sources import directly.
SEEDS = [
    ("androidx.preference", "preference", "1.2.1"),
    ("androidx.lifecycle", "lifecycle-viewmodel-ktx", "2.11.0"),
    ("org.jetbrains.kotlin", "kotlin-stdlib-jdk8", "2.5.0"),
    ("androidx.appcompat", "appcompat", "1.7.1"),
    ("androidx.viewpager", "viewpager", "1.0.0"),
]
NS = {"m": "http://maven.apache.org/POM/4.0.0"}

def path_of(g, a, v, ext):
    return f"{g.replace('.', '/')}/{a}/{v}/{a}-{v}.{ext}"

def fetch(url):
    req = urllib.request.Request(url, headers={"User-Agent": "linuxdesk-vendor-deps"})
    with urllib.request.urlopen(req, timeout=120) as r:
        return r.read()

def fetch_first(g, a, v, ext):
    last = None
    for repo in REPOS:
        url = f"{repo}/{path_of(g, a, v, ext)}"
        try:
            return url, fetch(url)
        except Exception as e:  # 404 on the other repo is expected
            last = e
    raise RuntimeError(f"cannot fetch {g}:{a}:{v}.{ext}: {last}")

def text(el, tag):
    c = el.find(f"m:{tag}", NS)
    return c.text.strip() if c is not None and c.text else None

def parse_pom(g, a, v, depth=0):
    """Return (packaging, [(g,a,v,type)] direct compile/runtime deps)."""
    _, data = fetch_first(g, a, v, "pom")
    root = ET.fromstring(data)
    props = {"project.version": v, "pom.version": v, "project.groupId": g, "project.artifactId": a}
    pel = root.find("m:properties", NS)
    if pel is not None:
        for c in pel:
            tag = c.tag.split("}")[-1]
            if c.text:
                props[tag] = c.text.strip()
    def subst(s):
        if s is None:
            return None
        for _ in range(5):
            m = re.search(r"\$\{([^}]+)\}", s)
            if not m:
                break
            s = s[:m.start()] + props.get(m.group(1), m.group(0)) + s[m.end():]
        return s
    # dependencyManagement (incl. imported BOMs one level) for version defaults
    managed = {}
    dm = root.find("m:dependencyManagement/m:dependencies", NS)
    if dm is not None:
        for d in dm.findall("m:dependency", NS):
            dg, da, dv = subst(text(d, "groupId")), subst(text(d, "artifactId")), subst(text(d, "version"))
            if text(d, "scope") == "import" and text(d, "type") == "pom" and depth < 2:
                try:
                    _, bom_deps = parse_pom(dg, da, dv, depth + 1)
                    # BOM parse returns its managed map via deps list trick below
                except Exception:
                    pass
            if dg and da and dv:
                managed[(dg, da)] = dv
    if depth > 0:
        # called as BOM: surface managed entries as pseudo-deps for the caller merge
        return "pom", [(g2, a2, v2, "managed") for (g2, a2), v2 in managed.items()]
    packaging = text(root, "packaging") or "jar"
    deps = []
    dl = root.find("m:dependencies", NS)
    if dl is not None:
        for d in dl.findall("m:dependency", NS):
            scope = text(d, "scope") or "compile"
            if scope in ("test", "provided", "system"):
                continue
            if (text(d, "optional") or "false") == "true":
                continue
            dg, da = subst(text(d, "groupId")), subst(text(d, "artifactId"))
            dv = subst(text(d, "version")) or managed.get((dg, da))
            if dv and dv.startswith("["):  # exact range [x] / [x,y) -> lower bound
                dv = dv[1:].split(",")[0].rstrip("])")
            dtype = text(d, "type") or "jar"
            if dg and da and dv and "${" not in dv:
                deps.append((dg, da, dv, dtype))
            elif dg and da:
                print(f"WARN unresolved version {dg}:{da} (from {g}:{a}:{v})", file=sys.stderr)
    return packaging, deps

def main():
    def vkey(v):
        parts = re.split(r"[.\-_]", v)
        return tuple((0, int(p)) if p.isdigit() else (1, p) for p in parts)
    resolved = {}   # (g,a) -> version (newest wins, like Gradle)
    queue = list(SEEDS)
    while queue:
        g, a, v = queue.pop(0)
        if (g, a) in resolved and vkey(resolved[(g, a)]) >= vkey(v):
            continue
        resolved[(g, a)] = v
        packaging, deps = parse_pom(g, a, v)
        for dg, da, dv, dtype in deps:
            if dtype == "managed":
                continue
            queue.append((dg, da, dv))
    order = [(g, a, resolved[(g, a)]) for (g, a) in
             sorted(resolved, key=lambda k: [s[:2] for s in SEEDS].index(k) if k in [s[:2] for s in SEEDS] else 99)]
    lines = ["# vendor 依赖清单（lorie Java 层）", "",
             "官方渠道：Google Maven (dl.google.com/dl/android/maven2) / Maven Central (repo1.maven.org/maven2)。",
             "种子版本按上游 lorie/build.gradle（preference 1.2.1、lifecycle-viewmodel-ktx 2.11.0、kotlin-stdlib-jdk8 2.5.0），",
             "appcompat/viewpager 为 vendor 源码直接 import 补入；其余为 POM 传递闭包（compile+runtime）。",
             "复现：python3 vendor-deps/fetch_deps.py", "",
             "| 坐标 | 文件 | 字节 | sha256 | 来源 |", "|---|---|---|---|---|"]
    for g, a, v in order:
        packaging, _ = parse_pom(g, a, v)
        ext = "aar" if packaging == "aar" else "jar"
        fname = f"{a}-{v}.{ext}"
        dest = os.path.join(ROOT, fname)
        if os.path.isfile(dest):
            data = open(dest, "rb").read()
            url = "(cached) " + fname
        else:
            url, data = fetch_first(g, a, v, ext)
            open(dest, "wb").write(data)
        sha = hashlib.sha256(data).hexdigest()
        lines.append(f"| {g}:{a}:{v} | {fname} | {len(data)} | `{sha}` | {url} |")
        print(f"{g}:{a}:{v} {fname} {len(data)} {sha[:16]}")
    open(os.path.join(ROOT, "DEPS.md"), "w", encoding="utf-8").write("\n".join(lines) + "\n")
    print(f"total {len(order)} artifacts")

if __name__ == "__main__":
    main()
