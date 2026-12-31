#!/usr/bin/env python3
"""Fail CI for failed, skipped OR absent JUnit tests. Never turn skipped into pass."""
import argparse
import glob
import json
import sys
import xml.etree.ElementTree as ET
from pathlib import Path


def summarize(patterns, required_classes=(), minimum_tests=1, required_counts=None):
    paths = sorted({path for pattern in patterns for path in glob.glob(pattern, recursive=True)})
    result = dict(tests=0, failures=0, errors=0, skipped=0, report_files=len(paths))
    class_tests = {}
    diagnostics = []
    observations = []
    for path in paths:
        root = ET.parse(path).getroot()
        # Passive lifecycle evidence from the actual Android test. Never use
        # stdout to compute counts/success, even when it contains pass-like text.
        for output in root.iter("system-out"):
            observations.extend(line.strip()[:1500] for line in (output.text or "").splitlines()
                                if line.strip().startswith(("[v220-overlay] ", "[v230-gate] ")))
        for case in root.iter("testcase"):
            class_name = case.get("classname", "")
            class_tests[class_name] = class_tests.get(class_name, 0) + 1
            result["tests"] += 1
            for tag in ("failure", "error"):
                detail = case.find(tag)
                if detail is not None:
                    # Gradle's message is often only NullPointerException. Keep
                    # the body too: it contains the originating Kotlin/framework
                    # frame and any nested cause, accessible without artifact URLs.
                    message = (detail.get("message") or detail.get("type") or tag).strip()
                    body = (detail.text or "").strip()
                    if body and body != message:
                        message += "\n" + body
                    if len(message) > 11000:
                        message = message[:8000] + "\n[bounded; full stack in JUnit XML]\n" + message[-2500:]
                    diagnostics.append(f"{case.get('classname', '')}.{case.get('name', '')}: " + message)
            result["failures"] += int(case.find("failure") is not None)
            result["errors"] += int(case.find("error") is not None)
            result["skipped"] += int(case.find("skipped") is not None or case.get("status") in {"notrun", "skipped"})
    result["diagnostics"] = diagnostics[:20]
    result["observations"] = observations[:20]
    result["class_tests"] = class_tests
    result["missing_classes"] = sorted(set(required_classes) - class_tests.keys())
    result["insufficient_classes"] = {
        name: {"actual": class_tests.get(name, 0), "required": count}
        for name, count in (required_counts or {}).items() if class_tests.get(name, 0) < count
    }
    result["hard_failures"] = result["failures"] + result["errors"]
    result["incomplete"] = not paths or result["tests"] < minimum_tests or bool(result["missing_classes"]) or bool(result["insufficient_classes"])
    result["passed"] = result["tests"] - result["failures"] - result["errors"] - result["skipped"]
    result["success"] = not (result["hard_failures"] or result["skipped"] or result["incomplete"])
    return result


def class_count(value):
    try:
        name, raw_count = value.rsplit("=", 1)
        count = int(raw_count)
        if not name or count < 1:
            raise ValueError
        return name, count
    except ValueError as error:
        raise argparse.ArgumentTypeError("expected nonempty CLASS=POSITIVE_COUNT") from error


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("patterns", nargs="+")
    parser.add_argument("--require-class", action="append", default=[])
    parser.add_argument("--minimum-tests", type=int, default=1)
    parser.add_argument("--require-class-count", action="append", type=class_count, default=[],
                        metavar="CLASS=COUNT", help="minimum executions in this class, not unrelated suites")
    parser.add_argument("--out", type=Path)
    args = parser.parse_args()
    result = summarize(args.patterns, args.require_class, args.minimum_tests, dict(args.require_class_count))
    text = json.dumps(result, ensure_ascii=False, indent=2)
    print(text)
    if "GITHUB_ACTIONS" in __import__("os").environ:
        from annotate_ci_failure import escape
        print("::notice::JUnit result: " + escape(json.dumps({key: result[key] for key in
              ("tests", "passed", "hard_failures", "skipped", "incomplete", "class_tests", "insufficient_classes", "success")})))
        for diagnostic in result["diagnostics"]:
            print("::error::" + escape(diagnostic))
        for observation in result["observations"]:
            print("::notice::Lifecycle observation (not a result gate): " + escape(observation))
    if args.out:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(text + "\n")
    return 0 if result["success"] else 1


if __name__ == "__main__":
    sys.exit(main())
