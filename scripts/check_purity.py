"""Fails if a pure module reads files, clocks or random values, or uses Android."""
import pathlib
import re
import sys

BANNED = {
    r"\bandroidx?\.": "Android",
    r"\bjava\.(io|nio|net)\b": "files or network",
    r"\bjava\.util\.concurrent\b|\bThread\b|\bkotlinx\.coroutines\b": "threads",
    r"\.now\(|\bSystem\.|\bClock\.system|\bInstant\.now|\bZoneId\.systemDefault": "a clock or the system",
    r"\bRandom\b|\bUUID\.random": "random values",
    r"\bprintln\(": "output",
}
root = pathlib.Path(__file__).parent.parent
bad = []
for module in ("liborgzly", "core"):
    for path in sorted((root / module / "src/main").rglob("*.kt")):
        for number, line in enumerate(path.read_text().splitlines(), 1):
            code = re.sub(r'"(?:\\.|[^"\\])*"', '""', line.split("//")[0])
            if code.lstrip().startswith("*"):
                continue
            for pattern, what in BANNED.items():
                if re.search(pattern, code):
                    bad.append(f"{path.relative_to(root)}:{number}: uses {what}. Pass it in from :app.")
RUST = {
    r"\bstd::(fs|net|io|env|process)\b": "files, network or the system",
    r"\bstd::thread\b|\basync\b": "threads",
    r"\bSystemTime\b|\bInstant\b": "a clock",
    r"\brand\b": "random values",
    r"\be?print(ln)?!": "output",
}
for path in sorted(p for m in ("orgzly", "rules") for p in (root / "rust" / m / "src").rglob("*.rs")):
    for number, line in enumerate(path.read_text().splitlines(), 1):
        for pattern, what in RUST.items():
            if re.search(pattern, line.split("//")[0]):
                bad.append(f"{path.relative_to(root)}:{number}: uses {what}. Pass it in from the outer layer.")
print("\n".join(bad))
sys.exit(1 if bad else 0)
