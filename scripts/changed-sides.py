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
  python3 scripts/changed-sides.py --main-push <sha>           # a push to main: both sides, but
                                                               # an iPhone job that passed on the
                                                               # same files is skipped
  python3 scripts/changed-sides.py --files a b c               # these files
  python3 scripts/changed-sides.py --self-test

It prints `ios=true|false` and `android=true|false`, and each iPhone job's own answer
(`build_and_test`, `release_build`), and adds them to $GITHUB_OUTPUT when set.

On a push to main both sides run, but an iPhone job is skipped when that same job really passed
on another commit and nothing the iPhone checks read differs between it and this one: the merged
pull request's head (when it already held the main commit it was merged onto), one of main's
earlier commits, or the head one of those merged (on the same condition). It asks GitHub for those runs with $GH_TOKEN (actions: read), says which pass it
stood on in the log and the run's summary, and runs every job whenever anything is in doubt.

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
    # What the launch check and the Play screenshots share on an emulator.
    "scripts/android-emulator.sh",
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
    # The stores' listing texts, pasted by hand; marketing/check-listing.py is run by hand too
    # (`listing_readers` fails once a check names either).
    "marketing/app-store/ro.md",
    "marketing/google-play/ro.md",
]


# Scripts only a workflow of their own runs (it starts on its own changes), so neither side's checks
# read them: the Play images' (play-images.yml).
OWN_WORKFLOW = {
    "scripts/play-screenshots.sh": ".github/workflows/play-images.yml",
    "scripts/play-images-check.py": ".github/workflows/play-images.yml",
}


def matches(path, patterns):
    return any(path.startswith(p) if p.endswith("/") else path == p for p in patterns)


def sides(files):
    """The sides a change to `files` needs, as (ios, android)."""
    ios = android = False
    for path in files:
        if path in OWN_WORKFLOW:
            continue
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


def answer(ios, android, why, jobs=None):
    """Prints the sides, and each iPhone job's own answer (the side's, unless a push to main
    found a pass to stand on), and adds them to $GITHUB_OUTPUT; says why in the log and, on a
    push to main, in the run's summary."""
    jobs = jobs if jobs is not None else {job: ios for job in IOS_JOBS}
    said = {"ios": ios, "android": android, **{job.replace("-", "_"): runs for job, runs in jobs.items()}}
    lines = [f"{name}={'true' if value else 'false'}" for name, value in said.items()]
    print("\n".join(lines))
    why = why if isinstance(why, list) else [why]
    print("\n".join(why), file=sys.stderr)
    output = os.environ.get("GITHUB_OUTPUT")
    if output:
        with open(output, "a", encoding="utf-8") as f:
            f.write("\n".join(lines) + "\n")


# --- Repeats on main ------------------------------------------------------------------------
# A push to main runs every check, except an iPhone job that already passed on files that are,
# for everything the iPhone checks read (IOS above), the ones main has now: merged pull requests
# often leave main exactly as their head was, and the Macs are the scarce part. Each job is
# judged on its own (one can have passed while the other got no Mac), and only a real pass
# counts: a job skipped, by its side or by this rule, concludes "skipped", never "success", so
# skips can't stand on each other. Any doubt runs the job.

IOS_JOBS = ("build-and-test", "release-build")
CHECKS_WORKFLOW = "checks.yml"
# How far back along main to look, and how many commits to ask GitHub about.
MAIN_DEPTH = 30
MOST_ASKED = 12


class Doubt(Exception):
    """Something that leaves a skip in doubt: every job then runs."""


def git_lines(args, repository):
    try:
        out = subprocess.run(["git", *args], cwd=repository, capture_output=True, check=True).stdout
    except (subprocess.CalledProcessError, OSError) as error:
        raise Doubt(f"git {' '.join(args)} failed") from error
    return out.decode("utf-8", "surrogateescape").split()


def candidates(head, repository=ROOT, depth=MAIN_DEPTH):
    """The commits whose passes a push of `head` to main may stand on, newest first, each with the
    event of the runs that count for it and a note when one is passed over.

    The merged pull request's head counts with its pull request runs only when it already held the
    main commit it was merged onto: a pull request run tests GitHub's merge of the head with the
    base main had then, and every base it can have had is that commit or an earlier one, so the
    files it tested were the head's own. (GitHub keeps no record of that base once the pull request
    is closed.) A squash merge has no head among its parents; main's earlier commits count with
    their push runs, and each one that merged a pull request is followed by that pull request's
    head, on the same condition: its own push run may have skipped the jobs, standing on that
    head's pass, and a skip never stands on a skip."""
    parents = git_lines(["rev-list", "--parents", "-n", "1", head], repository)[1:]
    if len(parents) > 2:
        raise Doubt(f"{head[:8]} has {len(parents)} parents")
    found, notes = [], []
    if len(parents) == 2:
        found += merged_head(*parents, repository, notes)
    if parents:
        for row in git_rows(["rev-list", "--first-parent", "--parents", f"--max-count={depth}", parents[0]], repository):
            commit, earlier = row[0], row[1:]
            found.append((commit, "push"))
            if len(earlier) == 2:
                found += merged_head(*earlier, repository, notes)
            elif len(earlier) > 2:
                raise Doubt(f"{commit[:8]} has {len(earlier)} parents")
    return found, notes


def merged_head(base, merged, repository, notes):
    """The pull request head a merge onto `base` took in, with its pull request runs, when it held
    `base`; else nothing, and a note says so."""
    held = subprocess.run(["git", "merge-base", "--is-ancestor", base, merged], cwd=repository,
                          capture_output=True).returncode
    if held == 0:
        return [(merged, "pull_request")]
    if held == 1:
        notes.append(f"The merged head {merged[:8]} didn't hold main's {base[:8]}, so its pull request runs tested other files.")
        return []
    raise Doubt(f"git couldn't tell whether {merged[:8]} holds {base[:8]}")


def git_rows(args, repository):
    """git's output, line by line, each line's words apart."""
    try:
        out = subprocess.run(["git", *args], cwd=repository, capture_output=True, check=True).stdout
    except (subprocess.CalledProcessError, OSError) as error:
        raise Doubt(f"git {' '.join(args)} failed") from error
    return [line.split() for line in out.decode("utf-8", "surrogateescape").splitlines() if line.strip()]


def same_for_ios(commit, head, repository=ROOT):
    """Whether everything the iPhone checks read is the same at `commit` and at `head`."""
    files = git_lines(["diff", "--name-only", "--no-renames", commit, head], repository)
    return not sides(files)[0]


def passes(commit, event, github):
    """The iPhone jobs that really passed on `commit`, in a run of `event` on main's checks, each
    with where: {job: run}."""
    passed = {}
    for run in github.runs(commit):
        if run.get("head_sha") != commit or run.get("event") != event:
            continue
        if event == "push" and run.get("head_branch") != "main":
            continue
        for job in github.jobs(run["id"]):
            name = job.get("name")
            if name in IOS_JOBS and job.get("conclusion") == "success" and name not in passed:
                passed[name] = run
    return passed


def repeats(head, github, repository=ROOT):
    """For each iPhone job, the commit and run whose pass a push of `head` to main stands on, or
    None when the job must run; with notes for the log. Raises Doubt."""
    found, notes = candidates(head, repository)
    relied = {job: None for job in IOS_JOBS}
    asked = 0
    for commit, event in found:
        if all(relied.values()) or asked == MOST_ASKED:
            break
        if not same_for_ios(commit, head, repository):
            continue
        asked += 1
        for job, run in passes(commit, event, github).items():
            if relied[job] is None:
                relied[job] = (commit, run)
    return relied, notes


class GitHubRuns:
    """main's runs of the checks, read from GitHub's API with the job's token (actions: read)."""

    def __init__(self, repository, token, api="https://api.github.com"):
        self.base = f"{api}/repos/{repository}"
        self.token = token

    def get_all(self, path, key):
        import json
        import urllib.request
        items, page = [], 1
        while True:
            request = urllib.request.Request(f"{self.base}/{path}&per_page=100&page={page}", headers={
                "Authorization": f"Bearer {self.token}", "Accept": "application/vnd.github+json",
                "X-GitHub-Api-Version": "2022-11-28"})
            try:
                with urllib.request.urlopen(request, timeout=30) as response:
                    body = json.load(response)
            except (OSError, ValueError) as error:
                raise Doubt(f"GitHub didn't answer for {path}: {error}") from error
            if not isinstance(body, dict) or not isinstance(body.get(key), list) or not isinstance(body.get("total_count"), int):
                raise Doubt(f"GitHub's answer for {path} isn't one this script reads")
            items += body[key]
            if len(items) >= body["total_count"] or not body[key]:
                if len(items) != body["total_count"]:
                    raise Doubt(f"GitHub listed {len(items)} of {body['total_count']} for {path}")
                return items
            page += 1

    def runs(self, commit):
        return self.get_all(f"actions/workflows/{CHECKS_WORKFLOW}/runs?head_sha={commit}", "workflow_runs")

    def jobs(self, run_id):
        return self.get_all(f"actions/runs/{run_id}/jobs?filter=all", "jobs")


def main_push(head, github, repository=ROOT):
    """What a push of `head` to main runs: (ios, android, {job: runs}, lines saying why)."""
    try:
        relied, notes = repeats(head, github, repository)
    except Doubt as doubt:
        return {job: True for job in IOS_JOBS}, [f"Every iPhone job runs: {doubt}."]
    except Exception as error:  # An answer of a shape this script doesn't read: run, never guess.
        return {job: True for job in IOS_JOBS}, [f"Every iPhone job runs: GitHub's answer couldn't be read ({type(error).__name__})."]
    lines = list(notes)
    for job in IOS_JOBS:
        if relied[job] is None:
            lines.append(f"{job} runs: no pass of it found on files the same as these for the iPhone checks.")
        else:
            commit, run = relied[job]
            where = run.get("html_url") or f"run {run.get('id')}"
            lines.append(f"{job} is skipped: it passed on {commit[:8]} ({run.get('event')} run, {where}), "
                         f"and nothing the iPhone checks read differs between {commit[:8]} and {head[:8]}.")
    return {job: relied[job] is None for job in IOS_JOBS}, lines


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
    # The stores' listing texts are notes; what is beside them isn't.
    (["marketing/app-store/ro.md"], False, False),
    (["marketing/google-play/ro.md"], False, False),
    (["marketing/app-store/ro.md", "ios/DosarCuSina.xcodeproj/project.pbxproj"], True, False),
    (["marketing/app-store/ro.md", "marketing/app-store/captions.json"], True, True),
    # Neither list nor a note: everything runs.
    (["marketing/frame-screenshots.swift"], True, True),
    (["docs/SOMETHING_NEW.md"], True, True),
    ([".gitignore"], True, True),
    (["docs/HANDOFF.md", ".gitignore"], True, True),
    # Run only by a workflow of their own: neither side, unless something beside them needs one.
    (["scripts/play-screenshots.sh"], False, False),
    (["scripts/play-screenshots.sh", "scripts/play-images-check.py"], False, False),
    (["scripts/play-screenshots.sh", "android/app/src/debug/kotlin/com/ar/dosarcusina/app/ScreenshotStage.kt"], False, True),
    ([".github/workflows/play-images.yml"], True, False),
    # What the launch check shares with them is Android's too, as every script is the iPhone's.
    (["scripts/android-emulator.sh"], True, True),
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


def listing_readers(root):
    """Every workflow, script, test or Android source that names a store's listing text, or the
    script that checks them: none does while they are notes. A comment, and a path a workflow's
    filter leaves out ('!…'), don't count."""
    names = [note for note in NOTES if note.startswith("marketing/")] + ["check-listing"]
    found = set()
    for folder in (".github", "scripts", "tests", "ios/DosarCuSinaTests", "android"):
        for source in (root / folder).rglob("*"):
            parts = source.relative_to(root).parts
            if source.suffix not in {".yml", ".sh", ".py", ".swift", ".kt", ".kts"} or not source.is_file() \
                    or "Legacy" in parts or "build" in parts or parts == ("scripts", Path(__file__).name):
                continue
            for line in source.read_text(encoding="utf-8", errors="replace").splitlines():
                if not re.match(r"\s*(#|//|\*|/\*|- *['\"]?!)", line) and any(name in line for name in names):
                    found.add(str(source.relative_to(root)))
    return found


def a_listing_reader_is_found():
    """Whether listing_readers finds a check that starts reading a listing text, and only that."""
    import tempfile
    with tempfile.TemporaryDirectory() as folder:
        root = Path(folder)
        (root / ".github/workflows").mkdir(parents=True)
        (root / ".github/workflows/reads.yml").write_text("      - run: python3 marketing/check-listing.py\n")
        (root / ".github/workflows/leaves-out.yml").write_text("      - '!marketing/app-store/ro.md'\n")
        (root / "ios/DosarCuSinaTests").mkdir(parents=True)
        (root / "ios/DosarCuSinaTests/Reads.swift").write_text('let text = read("marketing/google-play/ro.md")\n')
        (root / "ios/DosarCuSinaTests/Comments.swift").write_text("// marketing/app-store/ro.md is pasted by hand.\n")
        found = listing_readers(root)
    return found == {".github/workflows/reads.yml", "ios/DosarCuSinaTests/Reads.swift"}, found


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


class FakeRuns:
    """GitHub's runs of the checks, made up for the self-test; `answers` False stands for no answer."""

    def __init__(self, runs, answers=True):
        self.all, self.answers = runs, answers

    def runs(self, commit):
        if not self.answers:
            raise Doubt("GitHub didn't answer")
        return [run for run in self.all if run["head_sha"] == commit]

    def jobs(self, run_id):
        return next(run["jobs"] for run in self.all if run["id"] == run_id)


def repeat_cases():
    """Each push to main the self-test makes up, in a throwaway repository: (what it is, its
    head, the runs GitHub has, the jobs that must run, the commit each skip stands on)."""
    import tempfile
    folder = tempfile.mkdtemp()

    def git(*args):
        return subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@exemplu.ro", *args], cwd=folder,
                              capture_output=True, check=True, text=True).stdout.strip()

    def commit(parent, path, text):
        if parent:
            git("checkout", "-q", "--detach", parent)
        Path(folder, path).parent.mkdir(parents=True, exist_ok=True)
        Path(folder, path).write_text(text)
        git("add", "-A")
        git("commit", "-qm", path)
        return git("rev-parse", "HEAD")

    def merge(base, head):
        git("checkout", "-q", "--detach", base)
        git("merge", "-q", "--no-ff", "-m", "Merge pull request", head)
        return git("rev-parse", "HEAD")

    runs = []

    def run(commit_id, event, **conclusions):
        runs.append({"id": len(runs) + 1, "head_sha": commit_id, "event": event,
                     "head_branch": "main" if event == "push" else "topic",
                     "html_url": f"https://github.invalid/runs/{len(runs) + 1}",
                     "jobs": [{"name": job.replace("_", "-"), "conclusion": c} for job, c in conclusions.items()]})

    git("init", "-q")
    first = commit(None, "ios/App.swift", "1")
    main = commit(first, "android/App.kt", "1")
    run(main, "push", build_and_test="success", release_build="success")

    same = commit(main, "ios/App.swift", "same")
    run(same, "pull_request", build_and_test="failure", release_build="success")
    run(same, "pull_request", build_and_test="success")
    android_only = commit(main, "android/App.kt", "android only")
    run(android_only, "pull_request", build_and_test="skipped", release_build="skipped")
    skipped = commit(main, "ios/App.swift", "skipped")
    run(skipped, "pull_request", build_and_test="skipped", release_build="skipped")
    cancelled = commit(main, "ios/App.swift", "cancelled")
    run(cancelled, "pull_request", build_and_test="cancelled", release_build="cancelled")
    one = commit(main, "ios/App.swift", "one of two")
    run(one, "pull_request", build_and_test="success", release_build="cancelled")
    # A commit whose push run was on another branch, then pushed to main with a note.
    elsewhere = commit(first, "README.md", "pushed elsewhere first")
    run(elsewhere, "push", build_and_test="success", release_build="success")
    runs[-1]["head_branch"] = "topic"
    # main moves on with Android alone while a pull request that passed hasn't taken it in.
    moved = commit(main, "android/App.kt", "main moved")
    behind = commit(main, "ios/App.swift", "behind")
    run(behind, "pull_request", build_and_test="success", release_build="success")
    # Each job stands on the newest pass of its own: the head's for one, main's for the other.
    newest = commit(main, "android/App.kt", "newest")
    run(newest, "pull_request", build_and_test="success", release_build="cancelled")
    # A commit that reached main as it was, whose only pass is a pull request run's: on main's
    # commits only push runs count, since the base a pull request run merged with isn't known.
    as_it_was = commit(main, "ios/App.swift", "reached main as it was")
    run(as_it_was, "pull_request", build_and_test="success", release_build="success")
    # A note changed after a pass on main itself.
    noted = commit(main, "README.md", "a note")
    # A pull request's pass that main's merge of it skipped on, then one Android-only merge after
    # another: the pass stands two merges back, on the head the earlier one took in.
    passed_earlier = commit(main, "ios/App.swift", "passed in its pull request")
    run(passed_earlier, "pull_request", build_and_test="success", release_build="success")
    took_it_in = merge(main, passed_earlier)
    run(took_it_in, "push", build_and_test="skipped", release_build="skipped")
    android_after = commit(took_it_in, "android/App.kt", "android after")
    run(android_after, "pull_request", build_and_test="skipped", release_build="skipped")
    second_merge = merge(took_it_in, android_after)
    run(second_merge, "push", build_and_test="skipped", release_build="skipped")
    android_again = commit(second_merge, "android/App.kt", "android again")
    # The same, but the head the earlier merge took in hadn't held its base.
    moved_again = commit(main, "android/App.kt", "main moved again")
    behind_again = commit(main, "ios/App.swift", "behind again")
    run(behind_again, "pull_request", build_and_test="success", release_build="success")
    took_behind = merge(moved_again, behind_again)
    run(took_behind, "push", build_and_test="skipped", release_build="skipped")
    android_on_behind = commit(took_behind, "android/App.kt", "android on behind")

    both = ("build-and-test", "release-build")
    return folder, runs, [
        ("the same files passed in the pull request", merge(main, same), (), {"build-and-test": same, "release-build": same}),
        ("an Android-only change after a real pass on main", merge(main, android_only), (), {job: main for job in both}),
        ("a note after a real pass on main, pushed straight", noted, (), {job: main for job in both}),
        ("each job's newest pass", merge(main, newest), (), {"build-and-test": newest, "release-build": main}),
        ("a pull request run on main's own commit", commit(as_it_was, "README.md", "a note after"), both, {}),
        ("a skipped run", merge(main, skipped), both, {}),
        ("a cancelled run", merge(main, cancelled), both, {}),
        ("one job passed and the other not", merge(main, one), ("release-build",), {"build-and-test": one}),
        ("a push run on another branch", commit(elsewhere, "README.md", "then on main"), both, {}),
        ("a head that didn't hold its base", merge(moved, behind), both, {}),
        ("a pass on the head an earlier merge took in", merge(took_it_in, android_after), (), {job: passed_earlier for job in both}),
        ("two Android-only merges after that pass", merge(second_merge, android_again), (), {job: passed_earlier for job in both}),
        ("an earlier merge's head that didn't hold its base", merge(took_behind, android_on_behind), both, {}),
    ]


def repeats_hold():
    """The failures of the skip-on-main rule against the made-up pushes."""
    import shutil
    folder, runs, cases = repeat_cases()
    failures = []
    try:
        for what, head, must_run, stands_on in cases:
            jobs, lines = main_push(head, FakeRuns(runs), folder)
            ran = tuple(job for job in IOS_JOBS if jobs[job])
            if ran != tuple(must_run):
                failures.append(f"Repeats on main, {what}: ran {ran}, expected {tuple(must_run)}: {lines}")
                continue
            for job, commit in stands_on.items():
                if not any(line.startswith(f"{job} is skipped: it passed on {commit[:8]} ") for line in lines):
                    failures.append(f"Repeats on main, {what}: {job} doesn't say it stood on {commit[:8]}: {lines}")
        head = cases[0][1]
        jobs, lines = main_push(head, FakeRuns(runs, answers=False), folder)
        if not all(jobs.values()) or "GitHub didn't answer" not in lines[0]:
            failures.append(f"Repeats on main, no answer from GitHub: {jobs}, {lines}")
    finally:
        shutil.rmtree(folder, ignore_errors=True)
    return failures, len(cases) + 1


def self_test():
    failures = []
    ok, files = a_move_counts_both_ways()
    if not ok:
        failures.append(f"A file moved from ios/ to android/ lists as {files}: both paths must count")
    ok, found = reads_a_new_file_found()
    if not ok:
        failures.append(f"android_reads on a made-up tree found {sorted(found)}")
    ok, found = a_listing_reader_is_found()
    if not ok:
        failures.append(f"listing_readers on a made-up tree found {sorted(found)}")
    for reader in sorted(listing_readers(ROOT)):
        failures.append(f"{reader} reads the stores' listing texts: they are a side's, not notes")
    repeat_failures, repeat_count = repeats_hold()
    failures += repeat_failures
    for files, ios, android in FIXTURES:
        got = sides(files)
        if got != (ios, android):
            failures.append(f"{files}: ios={got[0]} android={got[1]}, expected ios={ios} android={android}")
    for path, workflow in OWN_WORKFLOW.items():
        readers = sorted(str(found.relative_to(ROOT)) for found in (ROOT / ".github").rglob("*.yml")
                         if path in found.read_text(encoding="utf-8"))
        if readers != [workflow]:
            failures.append(f"{path} is run by {readers}, not only by {workflow}: it is a side's again")
        for script in (ROOT / "scripts").iterdir():
            if script.is_file() and script.name not in (Path(path).name, Path(__file__).name) \
                    and Path(path).name in script.read_text(encoding="utf-8", errors="replace") \
                    and str(script.relative_to(ROOT)) not in OWN_WORKFLOW:
                failures.append(f"{path} is run by {script.relative_to(ROOT)} too: it is a side's again")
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
    print(f"changed-sides self-test: every rule holds ({len(FIXTURES)} cases, {repeat_count} pushes to main, {len(reads)} reads Android makes outside android/ listed)")
    return 0


def main(argv):
    if argv[:1] == ["--self-test"]:
        return self_test()
    if argv[:1] == ["--all"]:
        answer(True, True, "Both sides: not a pull request.")
        return 0
    if len(argv) == 2 and argv[0] == "--main-push":
        repository, token = os.environ.get("GITHUB_REPOSITORY"), os.environ.get("GH_TOKEN")
        if repository and token:
            jobs, why = main_push(argv[1], GitHubRuns(repository, token))
        else:
            jobs, why = {job: True for job in IOS_JOBS}, ["Every iPhone job runs: no repository or token to ask GitHub with."]
        answer(True, True, ["Both sides: a push to main.", *why], jobs)
        summary = os.environ.get("GITHUB_STEP_SUMMARY")
        if summary:
            with open(summary, "a", encoding="utf-8") as f:
                f.write("### The iPhone checks on this push\n\n" + "".join(f"- {line}\n" for line in why))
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
