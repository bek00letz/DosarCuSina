#!/usr/bin/env python3
"""Which side's checks a pull request needs: the iPhone app's, Android's, or both.

The required checks are jobs, never whole workflows: a workflow a path filter leaves out never
reports, and GitHub waits for it forever, while a job skipped by its own `if` counts as passed.
So each workflow's first job, `changes`, runs this script, and the heavy jobs read its answer:
build-and-test and release-build (.github/workflows/checks.yml) run when the iPhone side is
touched, android-build-and-test, android-lint and android-launch (.github/workflows/android.yml)
when Android's is. privacy-check and architecture-check always run.

What each side reads is listed once, below. A changed file counts for every side whose list
names it; a file on no list, and notes no check reads, are told apart: notes need neither side,
anything else needs both. Whenever in doubt, both run: a push to main, a pull request whose
files can't be listed, a file no list names.

  python3 scripts/changed-sides.py --base <sha> --head <sha>   # a pull request's files
  python3 scripts/changed-sides.py --all                       # a push: both sides
  python3 scripts/changed-sides.py --files a b c               # these files
  python3 scripts/changed-sides.py --self-test

It prints `ios=true|false` and `android=true|false`, and adds them to $GITHUB_OUTPUT when set.

The self-test checks the rules against fixtures, and that the list of iPhone files Android reads
still holds every one it reads today: each file or folder an Android build script resolves from
outside android/, each `ios/…` path an Android test or script names, and each script android.yml
runs. A new read there fails it until the list names it.
"""

import os
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

# --- What each side reads -------------------------------------------------------------------
# A pattern ending in "/" is a folder and all under it; any other is one file.

# The iPhone app's checks: the app, its tests and test runner, the scripts they run, the shared
# data its tests write or read (Android's goldens included), the pages its tests check, and the
# workflows (any change to how checks run is checked on both sides).
IOS = [
    "ios/",
    "shared/",
    "scripts/",
    "tests/",
    "docs/COPY_MATRIX.md",  # CopyMatrixTests
    "docs/site/",  # PublicPagesTests
    "site/",  # PublicPagesTests
    ".github/",
]

# Android's checks: the app, the shared data, the scripts android.yml runs, this script, and the
# iPhone files Android's words and tests are made from or checked against.
ANDROID = [
    "android/",
    "shared/",
    "scripts/android-words.py",
    "scripts/android-launch-check.sh",
    "scripts/android-phone-tests-check.py",
    "scripts/changed-sides.py",
    ".github/workflows/android.yml",
    # Android's words are the String Catalogs' (scripts/android-words.py).
    "ios/DosarCuSina/Resources/Localizable.xcstrings",
    "ios/Shared/Shared.xcstrings",
    "ios/DosarCuSinaWidgets/Localizable.xcstrings",
    # android/store pins its store to the iOS models' shape and repairs (`iosShape`, `iosRepairs`).
    "ios/DosarCuSina/Services/Persistence/RecordState.swift",
    "ios/DosarCuSina/Services/Persistence/RecordContents.swift",
    "ios/DosarCuSina/Services/Persistence/ParentLinks.swift",
    "ios/DosarCuSina/Services/Archive/DossierArchiveV3.swift",
    "ios/DosarCuSina/Services/Repairs/",
    # android/core's ReadinessRulesTest: the readiness sentences are the iOS app's.
    "ios/DosarCuSina/Services/Readiness/ReadinessWords.swift",
]

# Notes no check reads (only the privacy and architecture checks, which always run): a change to
# these alone needs neither side.
NOTES = [
    "README.md",
    "CONTRIBUTING.md",
    "SECURITY.md",
    "SPEC.md",
    "AGENTS.md",
    "LICENSE",
    "docs/HANDOFF.md",
    "docs/ANDROID_PLAN.md",
    "docs/DECISIONS.md",
    "docs/COPY_GUIDE.md",
]


def matches(path, patterns):
    return any(path.startswith(p) if p.endswith("/") else path == p for p in patterns)


def sides(files):
    """The sides a change to `files` needs, as (ios, android)."""
    ios = android = False
    for path in files:
        on_ios, on_android = matches(path, IOS), matches(path, ANDROID)
        if not (on_ios or on_android or matches(path, NOTES)):
            return True, True
        ios, android = ios or on_ios, android or on_android
    return ios, android


def changed(base, head, repository=ROOT):
    """The files a pull request changes, from where it left its base; None when git can't say."""
    try:
        # --no-renames: a file moved counts where it was and where it went, so moving one out
        # of a side still runs that side's checks.
        out = subprocess.run(["git", "diff", "--name-only", "--no-renames", "-z", f"{base}...{head}"], cwd=repository,
                             capture_output=True, check=True).stdout
    except (subprocess.CalledProcessError, OSError):
        return None
    return [p for p in out.decode("utf-8", "surrogateescape").split("\0") if p]


def answer(ios, android, why):
    lines = [f"ios={'true' if ios else 'false'}", f"android={'true' if android else 'false'}"]
    print("\n".join(lines))
    print(why, file=sys.stderr)
    output = os.environ.get("GITHUB_OUTPUT")
    if output:
        with open(output, "a", encoding="utf-8") as f:
            f.write("\n".join(lines) + "\n")


# --- Self-test ------------------------------------------------------------------------------

FIXTURES = [
    # (files, ios, android)
    (["ios/DosarCuSina/Views/Upcoming/UpcomingRoot.swift"], True, False),
    (["ios/DosarCuSinaTests/CodesInBackupsTests.swift"], True, False),
    (["ios/DosarCuSina/Resources/Localizable.xcstrings"], True, True),
    (["ios/Shared/Shared.xcstrings"], True, True),
    (["ios/DosarCuSina/Services/Persistence/RecordState.swift"], True, True),
    (["ios/DosarCuSina/Services/Repairs/DataRepairs.swift"], True, True),
    (["ios/DosarCuSina/Services/Readiness/ReadinessWords.swift"], True, True),
    (["ios/DosarCuSina/Services/Readiness/ReadinessEngine.swift"], True, False),
    (["android/app/src/main/kotlin/com/ar/dosarcusina/ui/shell/AppRoute.kt"], False, True),
    (["android/build.gradle.kts", "android/gradle/libs.versions.toml"], False, True),
    (["shared/strings/android-differs.json"], True, True),
    (["shared/fixtures/golden/android/household.dosar"], True, True),
    (["scripts/android-words.py"], True, True),
    (["scripts/architecture-check.sh"], True, False),
    (["tests/run_tests.sh"], True, False),
    ([".github/workflows/android.yml"], True, True),
    ([".github/workflows/checks.yml"], True, False),
    (["docs/COPY_MATRIX.md"], True, False),
    (["docs/site/privacy.ro.md"], True, False),
    (["docs/HANDOFF.md", "docs/DECISIONS.md"], False, False),
    (["README.md", "docs/ANDROID_PLAN.md"], False, False),
    (["docs/HANDOFF.md", "android/core/build.gradle.kts"], False, True),
    # Neither list nor a note: everything runs.
    (["marketing/frame-screenshots.swift"], True, True),
    (["docs/SOMETHING_NEW.md"], True, True),
    ([".gitignore"], True, True),
    (["docs/HANDOFF.md", ".gitignore"], True, True),
    # Nothing changed (a pull request of merges only): nothing to check on either side.
    ([], False, False),
]


def android_reads(root):
    """Every path outside android/ that Android's builds, tests and workflow read today,
    repository-relative, as found in their text."""
    reads = set()
    android = root / "android"
    for script in android.rglob("*.gradle.kts"):
        if "build" in script.relative_to(android).parts[:-1] or "Legacy" in script.parts:
            continue
        text = script.read_text(encoding="utf-8")
        bases = {}
        for name, path in re.findall(r'val\s+(\w+)\s*=\s*rootDir\.resolve\("\.\./([^"]+)"\)', text):
            bases[name] = path.rstrip("/")
        for path in re.findall(r'rootDir\.resolve\("\.\./([^"]+)"\)', text):
            if not path.startswith("ios/"):
                reads.add(path.rstrip("/"))
        for name, base in bases.items():
            for leaf in re.findall(rf'\b{name}\.resolve\("([^"]+)"\)', text):
                reads.add(f"{base}/{leaf}")
            for items in re.findall(rf'listOf\(([^)]*)\)\s*\.map\(\s*{name}::resolve\s*\)', text, re.S):
                reads.update(f"{base}/{leaf}" for leaf in re.findall(r'"([^"]+)"', items))
    ios_folders = {p.name for p in (root / "ios").iterdir() if p.is_dir()}
    for source in android.rglob("*.kt"):
        if "Legacy" in source.relative_to(android).parts or "build" in source.relative_to(android).parts:
            continue
        for line in source.read_text(encoding="utf-8").splitlines():
            if re.match(r"\s*(\*|//|/\*)", line):
                continue
            # A path from the repository's root into the iPhone app's folders (a path under
            # another folder that happens to start with ios/, like the goldens', isn't one).
            reads.update(path for path in re.findall(r'"(ios/[^"]+)"', line)
                         if path.split("/")[1] in ios_folders)
            reads.update(f"ios/DosarCuSina/{leaf}" for leaf in re.findall(r'File\(\s*iosSources\s*,\s*"([^"]+)"', line))
    workflow = (root / ".github/workflows/android.yml").read_text(encoding="utf-8")
    for line in workflow.splitlines():
        if line.lstrip().startswith("#"):
            continue
        reads.update(re.findall(r'(scripts/[\w.-]+)', line))
    words = (root / "scripts/android-words.py").read_text(encoding="utf-8")
    reads.update(re.findall(r'catalog\(\s*"(ios/[^"]+\.xcstrings)"', words))
    return reads


def reads_a_new_file_found():
    """Whether android_reads finds a new iPhone file a build script or a test starts reading."""
    import tempfile
    with tempfile.TemporaryDirectory() as folder:
        root = Path(folder)
        (root / "ios/DosarCuSina").mkdir(parents=True)
        (root / ".github/workflows").mkdir(parents=True)
        (root / ".github/workflows/android.yml").write_text("run: ../scripts/android-new-check.sh\n")
        (root / "scripts").mkdir()
        (root / "scripts/android-words.py").write_text('catalog("ios/New.xcstrings", {})\n')
        store = root / "android/store"
        store.mkdir(parents=True)
        (store / "build.gradle.kts").write_text(
            'val ios = rootDir.resolve("../ios/DosarCuSina")\n'
            'val iosShape = listOf(\n    "Services/A.swift",\n    "Services/B.swift",\n).map(ios::resolve)\n'
            'inputs.dir(ios.resolve("Services/C"))\n'
            'val shared = rootDir.resolve("../shared")\n')
        (store / "T.kt").write_text('val a = File(iosSources, "Services/D.swift")\n'
                                    'val b = File(repository, "ios/DosarCuSina/E.swift")\n'
                                    'val c = File(golden, "ios/expected")\n'
                                    '// File(repository, "ios/DosarCuSina/InAComment.swift")\n')
        found = android_reads(root)
    expected = {"ios/DosarCuSina/Services/A.swift", "ios/DosarCuSina/Services/B.swift", "ios/DosarCuSina/Services/C",
                "ios/DosarCuSina/Services/D.swift", "ios/DosarCuSina/E.swift", "shared",
                "scripts/android-new-check.sh", "ios/New.xcstrings"}
    return found == expected, found


def a_move_counts_both_ways():
    """Whether a file moved out of the iPhone app into android/ still counts for the iPhone side,
    in a throwaway repository with a real move."""
    import tempfile
    with tempfile.TemporaryDirectory() as folder:
        def git(*args):
            return subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@exemplu.ro", *args], cwd=folder,
                                  capture_output=True, check=True, text=True).stdout.strip()
        git("init", "-q")
        Path(folder, "ios").mkdir()
        Path(folder, "ios/Moved.swift").write_text("let moved = \"long enough to be told apart as a rename\"\n")
        git("add", "-A")
        git("commit", "-qm", "base")
        base = git("rev-parse", "HEAD")
        Path(folder, "android").mkdir()
        git("mv", "ios/Moved.swift", "android/Moved.swift")
        git("commit", "-qm", "move")
        files = changed(base, git("rev-parse", "HEAD"), Path(folder))
    return files is not None and sorted(files) == ["android/Moved.swift", "ios/Moved.swift"] and sides(files) == (True, True), files


def self_test():
    failures = []
    ok, files = a_move_counts_both_ways()
    if not ok:
        failures.append(f"A file moved from ios/ to android/ lists as {files}: both paths must count")
    ok, found = reads_a_new_file_found()
    if not ok:
        failures.append(f"android_reads on a made-up tree found {sorted(found)}")
    for files, ios, android in FIXTURES:
        got = sides(files)
        if got != (ios, android):
            failures.append(f"{files}: ios={got[0]} android={got[1]}, expected ios={ios} android={android}")
    for pattern in NOTES:
        if matches(pattern, IOS) or matches(pattern, ANDROID):
            failures.append(f"{pattern} is a note and on a side's list")
    reads = android_reads(ROOT)
    for needed in ["ios/DosarCuSina/Services/Repairs", "ios/DosarCuSina/Services/Readiness/ReadinessWords.swift",
                   "scripts/android-words.py", "ios/Shared/Shared.xcstrings"]:
        if needed not in reads:
            failures.append(f"The self-test no longer finds Android reading {needed}: teach android_reads how it reads it now")
    for path in sorted(reads):
        if path.startswith("android/"):
            continue
        if not (ROOT / path).exists():
            failures.append(f"Android reads {path}, which isn't in the repository")
        elif not matches(path, ANDROID) and not matches(path + "/", ANDROID):
            failures.append(f"Android reads {path}, which ANDROID in scripts/changed-sides.py doesn't list")
    for pattern in ANDROID:
        if not (ROOT / pattern).exists():
            failures.append(f"ANDROID lists {pattern}, which isn't in the repository")
    if failures:
        print("changed-sides self-test failed:", *failures, sep="\n  ", file=sys.stderr)
        return 1
    print(f"changed-sides self-test: every rule holds ({len(FIXTURES)} cases, {len(reads)} reads Android makes outside android/ listed)")
    return 0


def main(argv):
    if argv[:1] == ["--self-test"]:
        return self_test()
    if argv[:1] == ["--all"]:
        answer(True, True, "Both sides: not a pull request.")
        return 0
    if argv[:1] == ["--files"]:
        files = argv[1:]
    elif len(argv) == 4 and argv[0] == "--base" and argv[2] == "--head":
        files = changed(argv[1], argv[3])
        if files is None:
            answer(True, True, "Both sides: git couldn't list the pull request's files.")
            return 0
    else:
        print(__doc__, file=sys.stderr)
        return 2
    ios, android = sides(files)
    answer(ios, android, f"{len(files)} files changed.")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
