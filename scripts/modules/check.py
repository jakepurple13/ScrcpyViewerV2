"""Checks that no Kotlin file imports from a module above its own, using map.txt and deps.txt beside this script.

map.txt: one rule per line, `<module> <package>` (matches the package and its subpackages, relative to
com.programmersbox.scrcpyviewer; `.` is the root package alone) or `<module> file:<path under kotlin/>`. A file rule
beats a package rule; a longer package beats a shorter one. `<module> name:<Name>` places a root-package declaration
that no scanned file declares (the generated BuildInfo and APP_VERSION).

deps.txt: `<module>: <dep> <dep> ...`, a module's direct allowed dependencies. Their closure is allowed.

Usage:
  python3 -I scripts/modules/check.py            exit 0 when no wrong-way import is left, else 1
  python3 -I scripts/modules/check.py --module M list the files (main and test) mapped to M
"""
import argparse
import os
import re
import sys

BASE = "com.programmersbox.scrcpyviewer"
SOURCE_SETS = ("jvmMain", "jvmTest")
TESTING = "core:testing"


def read_rules(root):
    packages, files, names = {}, {}, {}
    with open(os.path.join(root, "scripts/modules/map.txt")) as f:
        for line in f:
            line = line.split("#", 1)[0].strip()
            if not line:
                continue
            module, pattern = line.split()
            if pattern.startswith("file:"):
                files[pattern[5:]] = module
            elif pattern.startswith("name:"):
                names[pattern[5:]] = module
            else:
                packages[pattern] = module
    deps = {}
    with open(os.path.join(root, "scripts/modules/deps.txt")) as f:
        for line in f:
            line = line.split("#", 1)[0].strip()
            if not line:
                continue
            tokens = line.split()
            deps[tokens[0].rstrip(":")] = tokens[1:]
    return packages, files, names, deps


def closure(deps):
    out = {}
    for m in deps:
        seen, stack = set(), list(deps[m])
        while stack:
            d = stack.pop()
            if d not in seen:
                seen.add(d)
                stack.extend(deps.get(d, []))
        out[m] = seen
    return out


def module_of_package(pkg, packages):
    if pkg == "" and "." in packages:
        return packages["."]
    best = None
    for p, m in packages.items():
        if p != "." and (pkg == p or pkg.startswith(p + ".")) and (best is None or len(p) > len(best[0])):
            best = (p, m)
    return best[1] if best else None


def source_roots(root):
    candidates = ["composeApp"]
    for group in ("core", "feature"):
        g = os.path.join(root, group)
        if os.path.isdir(g):
            candidates += [os.path.join(group, d) for d in sorted(os.listdir(g))]
    for c in candidates:
        for s in SOURCE_SETS:
            k = os.path.join(root, c, "src", s, "kotlin")
            if os.path.isdir(k):
                yield k, s


def kotlin_files(root):
    for k, s in source_roots(root):
        for dp, _, fs in os.walk(k):
            for f in sorted(fs):
                if f.endswith(".kt"):
                    full = os.path.join(dp, f)
                    yield full, os.path.relpath(full, k).replace(os.sep, "/"), s


def package_of(src):
    m = re.search(r"^package\s+([\w.]+)", src, re.M)
    if not m or not (m.group(1) == BASE or m.group(1).startswith(BASE + ".")):
        return None
    return m.group(1)[len(BASE) + 1:]


def imported_package(imp):
    parts = imp.split(".")
    segs = []
    for x in parts:
        if x[:1].islower():
            segs.append(x)
        else:
            break
    if len(segs) == len(parts):
        segs = segs[:-1]
    return ".".join(segs)


def strip_comments_and_strings(src):
    src = re.sub(r"/\*.*?\*/", " ", src, flags=re.S)
    src = re.sub(r'"""(?:.|\n)*?"""', '""', src)
    src = re.sub(r'"(?:\\.|[^"\\\n])*"', '""', src)
    src = re.sub(r"'(?:\\.|[^'\\\n])'", "''", src)
    return re.sub(r"//[^\n]*", "", src)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..")))
    ap.add_argument("--module")
    a = ap.parse_args()
    packages, files, names, deps = read_rules(a.root)
    allowed = closure(deps)

    def module_of(rel, pkg):
        return files.get(rel) or module_of_package(pkg, packages)

    # Same-package files may move to different modules, so an import's module is decided by the file that declares
    # the imported name when one is found; otherwise by its package.
    entries, declared = [], {}
    # Non-private top-level declarations by (package, name): {source set: {modules}}, for same-package references.
    visible = {}
    for full, rel, s in kotlin_files(a.root):
        src = open(full, encoding="utf8").read()
        pkg = package_of(src)
        if pkg is None:
            continue
        mod = module_of(rel, pkg)
        own = set()
        for mods, name in re.findall(
                r"^(?:@\S+\s+)*((?:(?:public|internal|private|expect|actual|data|sealed|enum|value|inline|abstract|open|annotation|fun|const|operator|infix|suspend|tailrec)\s+)*)"
                r"(?:class|object|interface|fun|val|var|typealias)\s+(?:<[^>]*>\s*)?(?:[\w.<>?, ]+\.)?(\w+)",
                src, re.M):
            declared.setdefault((pkg, name), mod)
            own.add(name)
            if "private" not in mods.split():
                visible.setdefault((pkg, name), {}).setdefault(s, set()).add(mod)
        entries.append((full, rel, s, pkg, mod, src, own))

    if a.module:
        for full, rel, s, pkg, mod, src, own in entries:
            if mod == a.module:
                print(os.path.relpath(full, a.root).replace(os.sep, "/"))
        return 0

    def ok(mod, target, s):
        return target == mod or target in allowed.get(mod, ()) or (s == "jvmTest" and target == TESTING)

    bad, unmapped = [], []
    for full, rel, s, pkg, mod, src, own in entries:
        shown = os.path.relpath(full, a.root).replace(os.sep, "/")
        if mod is None:
            unmapped.append(shown)
            continue
        for imp in re.findall(r"^import\s+" + re.escape(BASE) + r"\.([\w.]+)", src, re.M):
            ipkg = imported_package(imp)
            name = imp.split(".")[-1] if imp.split(".")[-1] != "*" else None
            target = (declared.get((ipkg, name)) or (names.get(name) if ipkg == "" else None)
                      or module_of_package(ipkg, packages))
            if target is None or ok(mod, target, s):
                continue
            bad.append(f"{shown} ({mod}) -> {imp} ({target})")
        # Names used without an import from the file's own package: a capitalized name, or a call not on a receiver.
        body = strip_comments_and_strings(src)
        body = "\n".join(l for l in body.split("\n") if not l.startswith(("package ", "import ")))
        used = set(re.findall(r"\b([A-Z]\w*)\b", body)) | set(re.findall(r"(?<![.\w])([a-z]\w*)\s*[({]", body))
        for name in sorted(used - own):
            by_set = visible.get((pkg, name))
            if not by_set:
                continue
            mods = set(by_set.get("jvmMain", ()))
            if s == "jvmTest":
                mods |= by_set.get("jvmTest", set())
            if mods and not any(ok(mod, m, s) for m in mods):
                target = sorted(mods)[0]
                bad.append(f"{shown} ({mod}) -> {pkg + '.' if pkg else ''}{name} ({target}) [same package]")
    for u in unmapped:
        print("UNMAPPED " + u)
    for b in bad:
        print(b)
    print(f"{'OK' if not bad and not unmapped else 'FAIL'}: {len(entries)} files, {len(bad)} wrong-way imports")
    return 1 if bad or unmapped else 0


if __name__ == "__main__":
    sys.exit(main())
