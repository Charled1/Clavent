"""Check the four required Blood suites from one Gradle run. Never print test payloads."""
from pathlib import Path
from xml.etree import ElementTree
import sys

ROOT = Path(__file__).resolve().parents[1]
SUITES = {"brain": ["BrainTest", "BrainDeskTest"], "engine": ["BrainChatTest", "BrainTaskEngineTest"]}


def verify(root, since=0):
    total = 0
    for module, names in SUITES.items():
        for name in names:
            path = root / module / "build/test-results/testDebugUnitTest" / f"TEST-dev.clavent.{module}.{name}.xml"
            if not path.is_file() or path.stat().st_mtime < since:
                raise ValueError(f"{name} missing or stale")
            suite = ElementTree.parse(path).getroot()
            count = int(suite.attrib["tests"])
            cases = suite.findall("testcase")
            if not count or count != len(cases) or any(int(suite.attrib[key]) for key in ("skipped", "failures", "errors")):
                raise ValueError(f"{name} incomplete, skipped or failed")
            if any(case.find(tag) is not None for case in cases for tag in ("failure", "error", "skipped")):
                raise ValueError(f"{name} has unverified cases")
            print(name, count)
            total += count
    return total


if __name__ == "__main__":
    try:
        print("Passed", verify(ROOT, float(sys.argv[1]) if len(sys.argv) > 1 else 0))
    except (ValueError, KeyError, OSError, ElementTree.ParseError) as exc:
        sys.exit(str(exc))
