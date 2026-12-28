#!/usr/bin/env python3
"""Fail CI for failed, skipped OR absent JUnit tests. Never turn skipped into pass."""
import argparse
import glob
import json
import sys
import xml.etree.ElementTree as ET
from pathlib import Path


def summarize(patterns, required_classes=(), minimum_tests=1):
    paths = sorted({path for pattern in patterns for path in glob.glob(pattern, recursive=True)})
    result = dict(tests=0, failures=0, errors=0, skipped=0, report_files=len(paths))
    classes = set()
    diagnostics = []
    for path in paths:
        root = ET.parse(path).getroot()
        for case in root.iter("testcase"):
            classes.add(case.get("classname", ""))
            result["tests"] += 1
            for tag in ("failure", "error"):
                detail = case.find(tag)
                if detail is not None:
                    diagnostics.append(f"{case.get('classname', '')}.{case.get('name', '')}: " +
                                       (detail.get('message') or (detail.text or '')).strip()[:2500])
            result["failures"] += int(case.find("failure") is not None)
            result["errors"] += int(case.find("error") is not None)
            result["skipped"] += int(case.find("skipped") is not None or case.get("status") in {"notrun", "skipped"})
    result["diagnostics"] = diagnostics[:20]
    result["missing_classes"] = sorted(set(required_classes) - classes)
    result["hard_failures"] = result["failures"] + result["errors"]
    result["incomplete"] = not paths or result["tests"] < minimum_tests or bool(result["missing_classes"])
    result["passed"] = result["tests"] - result["failures"] - result["errors"] - result["skipped"]
    result["success"] = not (result["hard_failures"] or result["skipped"] or result["incomplete"])
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("patterns", nargs="+")
    parser.add_argument("--require-class", action="append", default=[])
    parser.add_argument("--minimum-tests", type=int, default=1)
    parser.add_argument("--out", type=Path)
    args = parser.parse_args()
    result = summarize(args.patterns, args.require_class, args.minimum_tests)
    text = json.dumps(result, ensure_ascii=False, indent=2)
    print(text)
    if "GITHUB_ACTIONS" in __import__("os").environ:
        from annotate_ci_failure import escape
        print("::notice::JUnit result: " + escape(json.dumps({key: result[key] for key in
              ("tests", "passed", "hard_failures", "skipped", "incomplete", "success")})))
        for diagnostic in result["diagnostics"]:
            print("::error::" + escape(diagnostic))
    if args.out:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(text + "\n")
    return 0 if result["success"] else 1


if __name__ == "__main__":
    sys.exit(main())
