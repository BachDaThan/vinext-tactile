#!/usr/bin/env python3
"""Expose bounded build/test diagnostics in Actions annotations as well as logs."""
import argparse
import re
from pathlib import Path


def escape(message):
    return message.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("logs", nargs="+")
    parser.add_argument("--metrics", action="store_true")
    args = parser.parse_args()
    seen = set()
    emitted = 0
    pattern = re.compile(r"\[bench\]|\[wasm-bench\]|\[BS-11|hard_failures=|^\[v220-focus\] " if args.metrics else
                         r"^e: |Caused by:|AssertionError|Exception:|Error:|FAILURE:| FAILED|error:|What went wrong|> .*(failed|Failed|Could not)")
    for name in args.logs:
        path = Path(name)
        if not path.is_file():
            continue
        lines = path.read_text(errors="replace").splitlines()
        for line in lines:
            if emitted < 20 and pattern.search(line) and line not in seen:
                seen.add(line)
                kind = "notice" if args.metrics else "error"
                print(f"::{kind}::{escape(line[:2000])}")
                emitted += 1
        if not args.metrics and lines:
            # A timed-out Test task may not have written XML. Surface the last
            # started/completed methods instead of only the Gradle stack footer.
            progress = [line for line in lines if re.search(r" > .* (STARTED|PASSED|FAILED)$", line)]
            if progress:
                print("::notice::" + escape("Last test events (not a pass):\n" + "\n".join(progress[-8:])))
            tail = "\n".join(lines[-15:])[-6000:]
            print(f"::notice::{escape(f'Diagnostic tail ({path.name}; not a pass):' + chr(10) + tail)}")


if __name__ == "__main__":
    main()
