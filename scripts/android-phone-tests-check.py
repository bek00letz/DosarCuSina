#!/usr/bin/env python3
"""Fails unless every test in android/app/src/androidTest ran and passed on each build named.

    scripts/android-phone-tests-check.py <androidTest-results/connected> debug release

Gradle can count an instrumentation run whose process crashed before any test as a success; its
results then hold one "testRunFailed" case. Each build must hold the same test names as the sources
declare (functions marked @Test), each passed.
"""
import pathlib, re, sys
import xml.etree.ElementTree as ET

root = pathlib.Path(sys.argv[1])
sources = pathlib.Path(__file__).resolve().parent.parent / "android/app/src/androidTest"
declared = set()
for f in sources.rglob("*.kt"):
    declared |= {a or b for a, b in re.findall(r"@Test\s+fun\s+(?:`([^`]+)`|(\w+))", f.read_text())}
status = 0
for build in sys.argv[2:]:
    ran, failed = set(), []
    for x in (root / build).glob("*.xml"):
        for case in ET.parse(x).getroot().iter("testcase"):
            name = case.get("name")
            ran.add(name)
            problem = case.find("failure") if case.find("failure") is not None else case.find("error")
            if problem is not None:
                failed.append(f"{name}: {(problem.text or problem.get('message') or '').strip().splitlines()[:1]}")
    missing = sorted(declared - ran)
    if failed or missing or not declared:
        status = 1
        print(f"::error title=android-launch::the tests on the phone didn't all pass on the {build} build")
        for line in failed:
            print(f"  failed {line}")
        for name in missing:
            print(f"  never ran {name}")
    else:
        print(f"{build}: all {len(declared)} tests on the phone ran and passed.")
sys.exit(status)
