"""Fails if the pure Rust code reads files, clocks or random values."""
import pathlib
import re
import sys

root = pathlib.Path(__file__).parent.parent
bad = []
BANNED = {
    r"\bstd::(fs|net|io|env|process)\b": "files, network or the system",
    r"\bstd::thread\b|\basync\b": "threads",
    r"\bSystemTime\b|\bInstant\b": "a clock",
    r"\brand\b": "random values",
    r"\be?print(ln)?!": "output",
}
for path in sorted(p for m in ("orgzly", "rules") for p in (root / "rust" / m / "src").rglob("*.rs")):
    for number, line in enumerate(path.read_text().splitlines(), 1):
        for pattern, what in BANNED.items():
            if re.search(pattern, line.split("//")[0]):
                bad.append(f"{path.relative_to(root)}:{number}: uses {what}. Pass it in from the outer layer.")
print("\n".join(bad))
sys.exit(1 if bad else 0)
